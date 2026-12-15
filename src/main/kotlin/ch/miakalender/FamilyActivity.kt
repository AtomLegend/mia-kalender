package ch.miakalender

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.OffsetDateTime

internal data class DeviceActivity(val deviceLabel: String?, val lastSeen: OffsetDateTime)

@Repository
class FamilyActivity(private val jdbc: JdbcClient, private val clock: Clock) {
    @Transactional
    internal fun report(principal: FamilyPrincipal, sessionId: String, proposedLabel: String?) {
        val now = OffsetDateTime.now(clock)
        val label = proposedLabel?.trim()?.takeIf {
            it.isNotEmpty() && it.length <= 80 && it.none { character ->
                Character.isISOControl(character) || Character.getType(character) == Character.FORMAT.toInt()
            }
        }
        // Revocation takes the same account lock before removing its sessions.
        val account = jdbc.sql("""
            SELECT id FROM family_member WHERE id = :id AND access_version = :version FOR UPDATE
        """).param("id", principal.id).param("version", principal.version)
            .query(String::class.java).optional().orElseThrow { ResponseStatusException(HttpStatus.UNAUTHORIZED) }
        val recorded = jdbc.sql("""
            INSERT INTO family_session_activity (session_primary_id, device_label, last_seen_at)
            SELECT primary_id, :label, :time FROM spring_session
            WHERE session_id = :sessionId AND principal_name = :account AND expiry_time > :nowMillis
            ON CONFLICT (session_primary_id) DO UPDATE
            SET device_label = coalesce(excluded.device_label, family_session_activity.device_label),
                last_seen_at = greatest(excluded.last_seen_at, family_session_activity.last_seen_at)
            WHERE family_session_activity.last_seen_at <= :cutoff
               OR (excluded.last_seen_at >= family_session_activity.last_seen_at AND excluded.device_label IS NOT NULL
                    AND excluded.device_label IS DISTINCT FROM family_session_activity.device_label)
        """).param("label", label).param("time", now).param("sessionId", sessionId).param("account", account)
            .param("nowMillis", now.toInstant().toEpochMilli()).param("cutoff", now.minusMinutes(1)).update()
        if (recorded == 0) return
        jdbc.sql("""
            UPDATE family_member SET last_calendar_seen_at = :time
            WHERE id = :account AND (last_calendar_seen_at IS NULL OR last_calendar_seen_at < :time)
        """).param("account", account).param("time", now).update()
    }

    internal fun devices(): Map<String, DeviceActivity> = jdbc.sql("""
        SELECT s.session_id, a.device_label, a.last_seen_at
        FROM family_session_activity a JOIN spring_session s ON s.primary_id = a.session_primary_id
        WHERE s.expiry_time > :now
    """).param("now", clock.millis()).query { row, _ ->
        row.getString("session_id") to DeviceActivity(row.getString("device_label"),
            row.getObject("last_seen_at", OffsetDateTime::class.java))
    }.list().toMap()

    internal fun accountTimestamps(): Map<String, OffsetDateTime> = jdbc.sql("""
        SELECT id, last_calendar_seen_at FROM family_member WHERE last_calendar_seen_at IS NOT NULL
    """).query { row, _ ->
        row.getString("id") to row.getObject("last_calendar_seen_at", OffsetDateTime::class.java)
    }.list().toMap()
}

@RestController
@RequestMapping("/api/auth/activity")
@ConditionalOnWebApplication
internal class FamilyActivityController(private val activity: FamilyActivity, private val mapper: ObjectMapper) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun report(
        @AuthenticationPrincipal principal: FamilyPrincipal,
        request: HttpServletRequest,
    ) {
        val session = request.getSession(false) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        val body = request.inputStream.readNBytes(1025)
        if (body.size > 1024) throw ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE)
        val report = try {
            mapper.readTree(body)
        } catch (_: JacksonException) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        } ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if (!report.isObject) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        activity.report(principal, session.id, report.get("deviceLabel")?.takeIf { it.isString }?.stringValue())
    }
}
