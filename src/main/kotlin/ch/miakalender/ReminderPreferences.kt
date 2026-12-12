package ch.miakalender

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.time.Clock
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

@RestController
@ConditionalOnWebApplication
@RequestMapping("/api/reminders")
class ReminderPreferences(private val jdbc: JdbcClient, private val push: PushTransport, private val clock: Clock) {
    data class Preference(val enabled: Boolean, val daysBefore: Int, val time: String)
    data class Settings(val enabled: Boolean, val daysBefore: Int, val time: String, val publicKey: String)
    data class Keys(val p256dh: String, val auth: String)
    data class Subscription(val endpoint: String, val keys: Keys)
    data class Endpoint(val endpoint: String)

    @GetMapping
    fun get(@AuthenticationPrincipal principal: FamilyPrincipal?): Settings {
        val user = caregiver(principal)
        val preference = jdbc.sql("SELECT * FROM reminder_preference WHERE member_id = :id").param("id", user.id)
            .query { row, _ -> Preference(row.getBoolean("enabled"), row.getInt("days_before"),
                row.getObject("reminder_time", LocalTime::class.java).toString()) }.optional()
            .orElse(Preference(false, 1, "18:00"))
        return Settings(preference.enabled, preference.daysBefore, preference.time, push.publicKey())
    }

    @PostMapping("/settings")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun save(@AuthenticationPrincipal principal: FamilyPrincipal?, @RequestBody preference: Preference) {
        val user = caregiver(principal)
        if (preference.daysBefore !in 0..7 || !Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(preference.time)) bad()
        jdbc.sql("""
            INSERT INTO reminder_preference VALUES (:id, :enabled, :days, :time)
            ON CONFLICT (member_id) DO UPDATE SET enabled = excluded.enabled, days_before = excluded.days_before,
                reminder_time = excluded.reminder_time
        """).param("id", user.id).param("enabled", preference.enabled).param("days", preference.daysBefore)
            .param("time", LocalTime.parse(preference.time)).update()
    }

    @PostMapping("/devices")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    fun subscribe(@AuthenticationPrincipal principal: FamilyPrincipal?, @RequestBody subscription: Subscription) {
        val user = caregiver(principal, lock = true)
        val endpoint = subscription.endpoint
        if (pushEndpoint(endpoint) == null || !push.validKeys(subscription.keys.p256dh, subscription.keys.auth)) bad()
        // A subscription must never be reassigned to a different family account.
        val saved = jdbc.sql("""
            INSERT INTO push_device (endpoint, member_id, public_key, auth_secret) VALUES (:endpoint, :id, :public, :auth)
            ON CONFLICT (endpoint) DO UPDATE SET public_key = excluded.public_key, auth_secret = excluded.auth_secret
            WHERE push_device.member_id = excluded.member_id
        """).param("endpoint", endpoint).param("id", user.id).param("public", subscription.keys.p256dh)
            .param("auth", subscription.keys.auth).update()
        if (saved == 0) throw ResponseStatusException(HttpStatus.CONFLICT)
    }

    @PostMapping("/devices/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(@AuthenticationPrincipal principal: FamilyPrincipal?, @RequestBody device: Endpoint) {
        val user = caregiver(principal)
        if (device.endpoint.length > 2048) bad()
        jdbc.sql("DELETE FROM push_device WHERE endpoint = :endpoint AND member_id = :id")
            .param("endpoint", device.endpoint).param("id", user.id).update()
    }

    @PostMapping("/test")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun test(@AuthenticationPrincipal principal: FamilyPrincipal?, @RequestBody device: Endpoint) {
        val user = caregiver(principal)
        if (pushEndpoint(device.endpoint) == null) bad()
        val now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
        val target = jdbc.sql("""
            UPDATE push_device SET last_test = :now
            WHERE endpoint = :endpoint AND member_id = :id AND (last_test IS NULL OR last_test <= :cutoff)
            RETURNING endpoint, member_id, public_key, auth_secret
        """).param("endpoint", device.endpoint).param("id", user.id).param("now", now)
            .param("cutoff", now.minusMinutes(1)).query { row, _ ->
                PushDevice(row.getString(1), row.getString(2), row.getString(3), row.getString(4))
            }.optional().orElseThrow { ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS) }
        val status = runCatching { push.send(target, "test", "mia-test", 120) }.getOrDefault(502)
        if (status == 404 || status == 410) {
            remove(user, device)
            throw ResponseStatusException(HttpStatus.GONE)
        }
        if (status !in 200..299) throw ResponseStatusException(HttpStatus.BAD_GATEWAY)
    }

    private fun caregiver(principal: FamilyPrincipal?, lock: Boolean = false): FamilyPrincipal {
        if (principal == null) throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        val row = jdbc.sql("SELECT caregiver, access_version FROM family_member WHERE id = :id" +
            if (lock) " FOR UPDATE" else "").param("id", principal.id)
            .query { result, _ -> result.getBoolean(1) && result.getLong(2) == principal.version }
            .optional().orElse(false)
        if (!row) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return principal
    }

    private fun bad(): Nothing = throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reminder settings.")
}
