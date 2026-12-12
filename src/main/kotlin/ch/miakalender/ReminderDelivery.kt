package ch.miakalender

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

internal fun reminderDue(occurrence: Occurrence, days: Long, time: LocalTime): Instant =
    occurrence.details.start.toLocalDate().minusDays(days).atTime(time).atZone(familyZone).toInstant()

@Service
@EnableScheduling
@ConditionalOnWebApplication
class ReminderDelivery(
    private val jdbc: JdbcClient, private val schedule: Schedule, private val push: PushTransport, private val clock: Clock
) {
    private data class Target(val device: PushDevice, val days: Long, val time: LocalTime)
    private data class Key(val shiftId: UUID, val slot: String)
    private data class Delivery(val key: Key, val sentState: String?, val startsAt: Instant)

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    fun sendDue() = deliverDue(clock.instant(), push::send)

    internal fun deliverDue(now: Instant, transmit: (PushDevice, String, String, Int) -> Int) {
        jdbc.sql("DELETE FROM push_delivery WHERE starts_at < :cutoff")
            .param("cutoff", now.minus(Duration.ofDays(8)).sqlTime()).update()
        val targets = jdbc.sql("""
            SELECT d.*, p.days_before, p.reminder_time FROM push_device d
            JOIN reminder_preference p USING (member_id)
            JOIN family_member m ON m.id = d.member_id
            WHERE p.enabled AND m.caregiver
        """).query { row, _ ->
            Target(PushDevice(row.getString("endpoint"), row.getString("member_id"),
                row.getString("public_key"), row.getString("auth_secret")),
                row.getLong("days_before"), row.getObject("reminder_time", LocalTime::class.java))
        }.list()
        if (targets.isEmpty()) return
        val today = now.atZone(familyZone).toLocalDate()
        val snapshot = schedule.reminderSnapshot()
        val occurrences = snapshot.between(today, today.plusDays(9))
            .filter { it.details.interval().first.isAfter(now) }
            .associateBy { Key(it.shiftId, if (it.weekly) it.slot.toString() else "") }
        for (target in targets) deliver(target, snapshot, occurrences, now, transmit)
    }

    private fun deliver(
        target: Target, snapshot: ScheduleState, occurrences: Map<Key, Occurrence>, now: Instant,
        transmit: (PushDevice, String, String, Int) -> Int
    ) {
        val device = target.device
        val history = jdbc.sql("SELECT * FROM push_delivery WHERE endpoint = :endpoint")
            .param("endpoint", device.endpoint).query { row, _ ->
                Delivery(Key(row.getObject("shift_id", UUID::class.java), row.getString("slot")),
                    row.getString("sent_state"), row.getObject("starts_at", OffsetDateTime::class.java).toInstant())
            }.list().associateBy { it.key }
        val assigned = occurrences.filterValues { device.memberId in it.details.caregiverIds }
        for ((key, delivery) in history) {
            if (delivery.sentState == null) continue
            val occurrence = snapshot.occurrence(key.shiftId, key.slot.takeIf { it.isNotEmpty() }?.let(LocalDate::parse))
                ?.takeIf { device.memberId in it.details.caregiverIds }
            val replacementStart = occurrence?.details?.interval()?.first
            if (delivery.startsAt < now.minusSeconds(900) && replacementStart?.isAfter(now) != true) continue
            val state = occurrence?.let(::fingerprint) ?: "removed"
            if (delivery.sentState != state) {
                send(device, key, state, replacementStart ?: delivery.startsAt, now, "change", transmit)
            }
        }
        for ((key, occurrence) in assigned) {
            val start = occurrence.details.interval().first
            val due = reminderDue(occurrence, target.days, target.time)
            if (history[key]?.sentState == null && due < start && due <= now) {
                send(device, key, fingerprint(occurrence), start, now, "reminder", transmit)
            }
        }
    }

    private fun send(
        device: PushDevice, key: Key, state: String, start: Instant, now: Instant, kind: String,
        transmit: (PushDevice, String, String, Int) -> Int
    ) {
        val claimed = jdbc.sql("""
            INSERT INTO push_delivery (endpoint, shift_id, slot, starts_at, retry_at)
            SELECT d.endpoint, :shift, :slot, :start, :retry FROM push_device d
            JOIN reminder_preference p USING (member_id)
            JOIN family_member m ON m.id = d.member_id
            WHERE d.endpoint = :endpoint AND p.enabled AND m.caregiver
            ON CONFLICT (endpoint, shift_id, slot) DO UPDATE SET retry_at = excluded.retry_at
            WHERE push_delivery.retry_at <= :now AND push_delivery.sent_state IS DISTINCT FROM :state
                AND push_delivery.blocked_state IS DISTINCT FROM :state
        """).param("endpoint", device.endpoint).param("shift", key.shiftId).param("slot", key.slot)
            .param("start", start.sqlTime()).param("retry", now.plusSeconds(180).sqlTime())
            .param("now", now.sqlTime()).param("state", state).update()
        if (claimed == 0) return
        val tag = digest(key.shiftId.toString() + "/" + key.slot).take(32)
        val remaining = Duration.between(now, start).seconds
        val ttl = (if (kind == "change" && remaining <= 0) 300 else remaining.coerceIn(1, 3600)).toInt()
        val status = runCatching { transmit(device, kind, tag, ttl) }.getOrDefault(503)
        when (status) {
            in 200..299 -> jdbc.sql("""
                UPDATE push_delivery SET sent_state = :state, blocked_state = NULL, starts_at = :start, retry_at = :now
                WHERE endpoint = :endpoint AND shift_id = :shift AND slot = :slot
            """).param("state", state).param("start", start.sqlTime()).param("now", now.sqlTime())
                .param("endpoint", device.endpoint).param("shift", key.shiftId).param("slot", key.slot).update()
            404, 410 -> jdbc.sql("DELETE FROM push_device WHERE endpoint = :endpoint")
                .param("endpoint", device.endpoint).update()
            408, 429, in 500..599 -> Unit // The recorded retry time limits transient retries.
            else -> jdbc.sql("""
                UPDATE push_delivery SET blocked_state = :state
                WHERE endpoint = :endpoint AND shift_id = :shift AND slot = :slot
            """).param("state", state).param("endpoint", device.endpoint)
                .param("shift", key.shiftId).param("slot", key.slot).update()
        }
    }

    private fun fingerprint(occurrence: Occurrence): String = occurrence.details.let {
        digest(listOf(it.start, it.end, it.caregiverIds.sorted(), it.note).toString())
    }

    private fun digest(value: String) = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(UTF_8)))

    private fun Instant.sqlTime() = OffsetDateTime.ofInstant(this, ZoneOffset.UTC)
}
