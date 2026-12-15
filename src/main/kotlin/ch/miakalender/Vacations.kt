package ch.miakalender

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Repository
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class Vacation(val id: UUID, val caregiverId: String, val title: String, val fromDate: LocalDate, val toDate: LocalDate)
data class VacationInput(val title: String, val fromDate: LocalDate, val toDate: LocalDate)
data class VacationChange(
    val revision: Long, val vacation: VacationInput? = null, val id: UUID? = null, val confirmation: String? = null
)
data class VacationConflictShift(val startsAt: LocalDateTime, val endsAt: LocalDateTime)
class VacationConflict(val confirmation: String, val conflicts: List<VacationConflictShift>, val hasMore: Boolean) :
    RuntimeException() {
    companion object {
        const val LIMIT = 20
    }
}
class VacationRevisionChanged(val revision: Long) : RuntimeException()

@Repository
class Vacations(private val jdbc: JdbcClient) {
    private val confirmationKey = SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "HmacSHA256")

    fun between(from: LocalDate, until: LocalDate): List<Vacation> = jdbc.sql("""
        SELECT * FROM caregiver_vacation WHERE from_date < :until AND to_date >= :from
        ORDER BY from_date, to_date, caregiver_id, id
    """).param("from", from).param("until", until).query(::read).list()

    internal fun change(
        principal: FamilyPrincipal, change: VacationChange, conflicts: (LocalDate, LocalDate) -> List<Occurrence>
    ): Pair<Vacation?, Vacation?> {
        val allowed = jdbc.sql("""
            SELECT caregiver AND access_version = :version FROM family_member WHERE id = :id FOR UPDATE
        """).param("id", principal.id).param("version", principal.version)
            .query(Boolean::class.javaObjectType).optional().orElse(false)
        if (!allowed) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val before = change.id?.let { requireOwner(it, principal.id) }

        val input = change.vacation
        if (input == null) {
            val id = change.id ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Vacation required.")
            jdbc.sql("DELETE FROM caregiver_vacation WHERE id = :id").param("id", id).update()
            return before to null
        }
        validateDate(input.fromDate)
        validateDate(input.toDate)
        val title = input.title.trim()
        if (input.toDate < input.fromDate || title.isEmpty() || title.codePointCount(0, title.length) > 120) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid vacation title or dates.")
        }
        val id = change.id ?: UUID.randomUUID()
        val after = Vacation(id, principal.id, title, input.fromDate, input.toDate)
        if (before == after) return before to after

        val overlapping = conflicts(input.fromDate, input.toDate.plusDays(1))
        if (overlapping.isNotEmpty()) {
            val expected = confirmation(principal, change, title)
            val submitted = change.confirmation
            if (submitted == null || submitted.length != expected.length ||
                !MessageDigest.isEqual(expected.toByteArray(UTF_8), submitted.toByteArray(UTF_8))) {
                throw VacationConflict(expected, overlapping.take(VacationConflict.LIMIT).map {
                    VacationConflictShift(it.details.start, it.details.end)
                }, overlapping.size > VacationConflict.LIMIT)
            }
        }

        if (change.id == null) {
            jdbc.sql("INSERT INTO caregiver_vacation VALUES (:id, :caregiver, :title, :from, :to)")
                .param("id", id).param("caregiver", principal.id).withDetails(input, title).update()
        } else {
            jdbc.sql("UPDATE caregiver_vacation SET title = :title, from_date = :from, to_date = :to WHERE id = :id")
                .param("id", id).withDetails(input, title).update()
        }
        return before to after
    }

    private fun requireOwner(id: UUID, caregiver: String): Vacation {
        val vacation = jdbc.sql("SELECT * FROM caregiver_vacation WHERE id = :id")
            .param("id", id).query(::read).optional().orElseThrow {
                ResponseStatusException(HttpStatus.NOT_FOUND, "Vacation not found.")
            }
        if (vacation.caregiverId != caregiver) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return vacation
    }

    private fun StatementSpec.withDetails(input: VacationInput, title: String): StatementSpec =
        param("title", title).param("from", input.fromDate).param("to", input.toDate)

    private fun confirmation(principal: FamilyPrincipal, change: VacationChange, title: String): String {
        val input = checkNotNull(change.vacation)
        val text = listOf(principal.id, principal.version, change.revision, change.id, input.fromDate, input.toDate, title)
            .joinToString("\n")
        val mac = Mac.getInstance("HmacSHA256").apply { init(confirmationKey) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(text.toByteArray(UTF_8)))
    }

    private fun read(row: ResultSet, unused: Int) = Vacation(
        row.getObject("id", UUID::class.java), row.getString("caregiver_id"), row.getString("title"),
        row.getObject("from_date", LocalDate::class.java), row.getObject("to_date", LocalDate::class.java)
    )
}

@RestController
@RequestMapping("/api/schedule/vacations")
class VacationController(private val schedule: Schedule) {
    @PostMapping
    fun change(@AuthenticationPrincipal principal: FamilyPrincipal, @RequestBody change: VacationChange) =
        mapOf("revision" to schedule.changeVacation(principal, change))

    @ExceptionHandler(VacationConflict::class)
    @ResponseStatus(HttpStatus.CONFLICT)
    fun conflict(exception: VacationConflict) = mapOf(
        "code" to "vacation-overlap", "confirmation" to exception.confirmation,
        "conflicts" to exception.conflicts, "hasMore" to exception.hasMore
    )

    @ExceptionHandler(VacationRevisionChanged::class)
    @ResponseStatus(HttpStatus.CONFLICT)
    fun stale(exception: VacationRevisionChanged) =
        mapOf("code" to "vacation-calendar-changed", "revision" to exception.revision)
}
