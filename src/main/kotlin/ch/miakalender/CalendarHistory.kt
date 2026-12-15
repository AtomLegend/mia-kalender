package ch.miakalender

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

internal data class CalendarActor(val id: String, val name: String)
internal typealias EventValues = Map<String, Any?>

internal data class CalendarDelta(
    val before: EventValues?,
    val after: EventValues?,
    val slot: LocalDate? = null,
)
internal data class CalendarChangeSet(val event: CalendarDelta, val related: List<CalendarDelta> = emptyList()) {
    val unchanged: Boolean get() = event.before == event.after && related.isEmpty()
}

internal data class CalendarHistoryEntry(
    val id: UUID,
    val changedAt: OffsetDateTime,
    val actorId: String,
    val actorName: String,
    val eventId: UUID,
    val eventType: String,
    val action: String,
    val scope: String,
    val eventDate: LocalDate,
)

internal data class CalendarHistoryPage(val entries: List<CalendarHistoryEntry>, val next: UUID?)

@Repository
class CalendarHistory(private val jdbc: JdbcClient, private val mapper: ObjectMapper, private val clock: Clock) {
    internal fun actor(principal: FamilyPrincipal): CalendarActor = jdbc.sql("""
        SELECT display_name FROM family_member
        WHERE id = :id AND access_version = :version
        FOR SHARE
    """).param("id", principal.id).param("version", principal.version)
        .query(String::class.java).optional().map { CalendarActor(principal.id, it) }
        .orElseThrow { ResponseStatusException(HttpStatus.UNAUTHORIZED) }

    internal fun record(
        actor: CalendarActor, eventId: UUID, type: String, scope: String, date: LocalDate, changes: CalendarChangeSet,
    ) {
        if (changes.unchanged) return
        val action = when {
            changes.event.before == null -> "added"
            changes.event.after == null -> "deleted"
            else -> "edited"
        }
        jdbc.sql("""
            INSERT INTO calendar_history (id, changed_at, actor_id, actor_name, event_id, event_type,
                action, scope, event_date, changes)
            VALUES (:id, :time, :actor, :name, :event, :type, :action, :scope, :date, CAST(:changes AS jsonb))
        """).param("id", UUID.randomUUID()).param("time", OffsetDateTime.now(clock))
            .param("actor", actor.id).param("name", actor.name).param("event", eventId).param("type", type)
            .param("action", action).param("scope", scope).param("date", date)
            .param("changes", mapper.writeValueAsString(changes)).update()
    }

    internal fun page(before: UUID?): CalendarHistoryPage {
        val cursor = if (before == null) "" else
            "WHERE (changed_at, id) < (SELECT changed_at, id FROM calendar_history WHERE id = :before)"
        var query = jdbc.sql("""
            SELECT id, changed_at, actor_id, actor_name, event_id, event_type, action, scope, event_date
            FROM calendar_history $cursor ORDER BY changed_at DESC, id DESC LIMIT 26
        """)
        if (before != null) query = query.param("before", before)
        val rows = query.query { row, _ -> row.entry() }.list()
        val page = rows.take(25)
        return CalendarHistoryPage(page, if (rows.size > 25) page.last().id else null)
    }

    internal fun details(id: UUID): JsonNode = jdbc.sql("SELECT changes::text FROM calendar_history WHERE id = :id")
        .param("id", id).query(String::class.java).optional().map(mapper::readTree)
        .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND) }

    private fun ResultSet.entry() = CalendarHistoryEntry(
        getObject("id", UUID::class.java), getObject("changed_at", OffsetDateTime::class.java),
        getString("actor_id"), getString("actor_name"), getObject("event_id", UUID::class.java),
        getString("event_type"), getString("action"), getString("scope"), getObject("event_date", LocalDate::class.java),
    )
}

@RestController
@RequestMapping("/api/admin/history")
@ConditionalOnWebApplication
internal class AdminHistoryController(private val history: CalendarHistory) {
    @GetMapping
    fun page(@RequestParam(required = false) before: UUID?) = history.page(before)

    @GetMapping("/{id}")
    fun details(@PathVariable id: UUID) = history.details(id)
}
