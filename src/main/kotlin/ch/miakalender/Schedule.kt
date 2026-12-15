package ch.miakalender

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.sql.ResultSet
import java.time.*
import java.time.temporal.ChronoUnit
import java.util.UUID

internal val familyZone: ZoneId = ZoneId.of("Europe/Zurich")

data class ShiftDetails(
    val start: LocalDateTime, val end: LocalDateTime, val caregiverIds: List<String>, val note: String = ""
) {
    fun interval(): Pair<Instant, Instant> {
        val startsAt = start.atZone(familyZone).toInstant()
        val endsAt = end.atZone(familyZone).toInstant()
        return startsAt to if (endsAt > startsAt) endsAt else startsAt.plus(Duration.between(start, end))
    }
}

data class Shift(
    val id: UUID, val details: ShiftDetails, val weekly: Boolean, val lastDate: LocalDate?,
    val intervalWeeks: Int = 1
) {
    val firstDate: LocalDate get() = details.start.toLocalDate()
    val intervalDays: Long get() = 7L * intervalWeeks

    fun hasSlot(date: LocalDate) =
        if (!weekly) date == firstDate
        else date >= firstDate && (lastDate == null || date <= lastDate) &&
            ChronoUnit.DAYS.between(firstDate, date) % intervalDays == 0L

    fun detailsAt(date: LocalDate): ShiftDetails {
        val days = ChronoUnit.DAYS.between(firstDate, date)
        return details.copy(start = details.start.plusDays(days), end = details.end.plusDays(days))
    }
}

data class OccurrenceKey(val shiftId: UUID, val slot: LocalDate)
data class Occurrence(
    val shiftId: UUID, val slot: LocalDate, val details: ShiftDetails, val weekly: Boolean, val lastDate: LocalDate?,
    val intervalWeeks: Int = 1
) {
    val key get() = OccurrenceKey(shiftId, slot)
}
data class ScheduleView(val revision: Long, val occurrences: List<Occurrence>, val vacations: List<Vacation>)
enum class Scope { OCCURRENCE, FUTURE }
data class ShiftInput(
    val details: ShiftDetails, val weekly: Boolean = false, val lastDate: LocalDate? = null,
    val intervalWeeks: Int? = null
)
data class ShiftChange(
    val revision: Long, val shift: ShiftInput? = null, val shiftId: UUID? = null, val slot: LocalDate? = null,
    val scope: Scope = Scope.OCCURRENCE, val confirmOverlap: Boolean = false
)
data class Overlap(val startsAt: LocalDateTime, val otherStartsAt: LocalDateTime, val caregiverIds: List<String>)
class OverlapConfirmation(val overlaps: List<Overlap>) : RuntimeException()

internal data class ScheduleState(
    val shifts: Map<UUID, Shift>, val exceptions: Map<OccurrenceKey, ShiftDetails?>
) {
    fun occurrence(shiftId: UUID, originalSlot: LocalDate?): Occurrence? {
        val shift = shifts[shiftId] ?: return null
        val slot = originalSlot ?: shift.firstDate
        if (!shift.hasSlot(slot)) return null
        val key = OccurrenceKey(shiftId, slot)
        val details = if (key in exceptions) exceptions[key] ?: return null else shift.detailsAt(slot)
        return Occurrence(shiftId, slot, details, shift.weekly, shift.lastDate, shift.intervalWeeks)
    }

    fun between(from: LocalDate, until: LocalDate): List<Occurrence> =
        between(from, until, null, Int.MAX_VALUE)

    fun conflicts(from: LocalDate, until: LocalDate, caregiverId: String, limit: Int): List<Occurrence> =
        between(from, until, caregiverId, limit).take(limit)

    private fun between(from: LocalDate, until: LocalDate, caregiverId: String?, perSeriesLimit: Int): List<Occurrence> {
        val startsAt = from.atStartOfDay(familyZone).toInstant()
        val endsAt = until.atStartOfDay(familyZone).toInstant()
        fun matches(details: ShiftDetails): Boolean {
            if (caregiverId != null && caregiverId !in details.caregiverIds) return false
            val (start, end) = details.interval()
            return start < endsAt && end > startsAt
        }

        val result = mutableListOf<Occurrence>()
        for (shift in shifts.values) {
            if (caregiverId != null && caregiverId !in shift.details.caregiverIds) continue
            if (!shift.weekly) {
                if (matches(shift.details)) result += Occurrence(shift.id, shift.firstDate, shift.details, false, null)
                continue
            }
            val firstPossible = from.minusDays(8)
            val daysBeforeRange = ChronoUnit.DAYS.between(shift.firstDate, firstPossible).coerceAtLeast(0)
            val skippedIntervals = daysBeforeRange / shift.intervalDays
            var slot = shift.firstDate.plusDays(skippedIntervals * shift.intervalDays)
            var matchesInSeries = 0
            while (slot < until && shift.hasSlot(slot) && matchesInSeries < perSeriesLimit) {
                if (OccurrenceKey(shift.id, slot) !in exceptions) {
                    val details = shift.detailsAt(slot)
                    if (matches(details)) {
                        result += Occurrence(shift.id, slot, details, true, shift.lastDate, shift.intervalWeeks)
                        matchesInSeries++
                    }
                }
                slot = slot.plusDays(shift.intervalDays)
            }
        }
        for ((key, details) in exceptions) {
            val shift = shifts[key.shiftId]
            if (shift != null && details != null && matches(details)) {
                result += Occurrence(shift.id, key.slot, details, true, shift.lastDate, shift.intervalWeeks)
            }
        }
        return result.sortedWith(compareBy({ it.details.interval().first }, { it.shiftId }, { it.slot }))
    }
}

@Service
class Schedule(
    private val jdbc: JdbcClient,
    private val accounts: Accounts,
    private val vacations: Vacations,
    private val history: CalendarHistory,
) {
    @Transactional
    internal fun reminderSnapshot(): ScheduleState {
        revision("FOR SHARE")
        return read()
    }

    @Transactional
    fun view(from: LocalDate, until: LocalDate): ScheduleView {
        validateDate(from)
        validateDate(until)
        if (ChronoUnit.DAYS.between(from, until) !in 1..93) bad("Choose a range of up to 93 days.")
        val revision = revision("FOR SHARE")
        return ScheduleView(revision, read().between(from, until), vacations.between(from, until))
    }

    @Transactional
    fun changeVacation(principal: FamilyPrincipal, change: VacationChange): Long {
        val revision = revision("FOR UPDATE")
        if (change.revision != revision) throw VacationRevisionChanged(revision)
        val (before, after) = vacations.change(principal, change) { from, until ->
            read().conflicts(from, until, principal.id, VacationConflict.LIMIT + 1)
        }
        if (before == after) return revision
        val actor = history.actor(principal)
        val event = checkNotNull(after ?: before)
        val names = mapOf(actor.id to "${actor.name} (${actor.id})")
        history.record(actor, event.id, "vacation", "event", event.fromDate,
            CalendarChangeSet(CalendarDelta(before?.values(names), after?.values(names))))
        advanceRevision()
        return revision + 1
    }

    @Transactional
    fun change(principal: FamilyPrincipal, change: ShiftChange): Long {
        val revision = revision("FOR UPDATE")
        if (revision != change.revision) throw ResponseStatusException(HttpStatus.CONFLICT, "Schedule changed.")
        val actor = history.actor(principal)
        val before = read()
        val shifts = before.shifts.toMutableMap()
        val exceptions = before.exceptions.toMutableMap()
        val affected = mutableSetOf<UUID>()
        val onlySlots = mutableSetOf<OccurrenceKey>()
        val separated = mutableMapOf<LocalDate, UUID>()
        var replacementId: UUID? = null
        val input = change.shift
        if (input != null) validateInput(input, change.shiftId == null || change.scope == Scope.FUTURE)
        val range = when (val id = change.shiftId) {
            null -> {
                if (input == null || change.slot != null) bad("A new shift requires details.")
                val shift = newShift(input)
                replacementId = shift.id
                shifts[shift.id] = shift
                affected += shift.id
                warningRange(input)
            }
            else -> {
                val shift = shifts[id] ?: missing()
                val slot = change.slot ?: bad("Choose an occurrence.")
                if (!shift.hasSlot(slot)) missing()
                val key = OccurrenceKey(id, slot)
                if (key in exceptions && exceptions[key] == null) missing()
                when {
                    !shift.weekly -> {
                        if (input == null) shifts.remove(id)
                        else {
                            shifts[id] = Shift(id, input.details, false, null)
                            affected += id
                        }
                        input?.let { warningRange(it.copy(weekly = false)) }
                    }
                    change.scope == Scope.OCCURRENCE -> {
                        exceptions[key] = input?.details
                        onlySlots += key
                        input?.let { warningRange(it.copy(weekly = false)) }
                    }
                    else -> {
                        val replacement = input?.let {
                            if (!it.weekly || it.details.start.toLocalDate() < slot) {
                                bad("Start the replacement series on or after the selected date.")
                            }
                            if (it.intervalWeeks != null && it.intervalWeeks != shift.intervalWeeks) {
                                bad("The interval of an existing series cannot change.")
                            }
                            newShift(it.copy(intervalWeeks = shift.intervalWeeks)).also { next ->
                                replacementId = next.id
                                shifts[next.id] = next
                                affected += next.id
                            }
                        }
                        if (slot == shift.firstDate) shifts.remove(id)
                        else shifts[id] = shift.copy(lastDate = slot.minusDays(1))
                        for ((oldKey, details) in before.exceptions) {
                            if (oldKey.shiftId != id || oldKey.slot < slot) continue
                            exceptions.remove(oldKey)
                            if (replacement == null || oldKey.slot == slot) continue
                            if (replacement.hasSlot(oldKey.slot)) {
                                exceptions[OccurrenceKey(replacement.id, oldKey.slot)] = details
                            } else if (details != null) {
                                val standalone = Shift(UUID.randomUUID(), details, false, null)
                                separated[oldKey.slot] = standalone.id
                                shifts[standalone.id] = standalone
                                affected += standalone.id
                            }
                        }
                        input?.let { warningRange(it, slot) }
                    }
                }
            }
        }
        val after = ScheduleState(shifts, exceptions)
        val names = accounts.members().associate { it.id to "${it.displayName} (${it.id})" }
        if (shiftAudit(change, before, after, replacementId, separated, names).changes.unchanged) return revision
        if (range != null && !change.confirmOverlap) {
            val overlaps = findOverlaps(after.between(range.first, range.second)) {
                it.shiftId in affected || it.key in onlySlots
            }
            if (overlaps.isNotEmpty()) throw OverlapConfirmation(overlaps.take(20))
        }
        persist(before, after)
        val saved = read()
        val audit = shiftAudit(change, before, saved, replacementId, separated, names)
        history.record(actor, audit.eventId, "shift", audit.scope, audit.date, audit.changes)
        advanceRevision()
        return revision + 1
    }

    private fun advanceRevision() {
        jdbc.sql("UPDATE schedule_revision SET revision = revision + 1 WHERE id = 1").update()
    }

    private fun validateInput(input: ShiftInput, checkRecurrence: Boolean) {
        val details = input.details
        validateDate(details.start.toLocalDate())
        validateDate(details.end.toLocalDate())
        if (details.end <= details.start || Duration.between(details.start, details.end) > Duration.ofDays(7)) {
            bad("Choose an end after the start, within seven days.")
        }
        val caregivers = accounts.caregivers().map { it.id }.toSet()
        if (details.caregiverIds.isEmpty() || details.caregiverIds.distinct().size != details.caregiverIds.size ||
            details.caregiverIds.any { it !in caregivers }
        ) bad("Choose at least one valid caregiver.")
        if (details.note.length > 500) bad("The note can have up to 500 characters.")
        if (!checkRecurrence) return
        val intervalWeeks = input.intervalWeeks ?: 1
        if (intervalWeeks !in 1..2 || (!input.weekly && intervalWeeks != 1)) {
            bad("Choose a valid recurrence interval.")
        }
        if (input.lastDate != null) {
            validateDate(input.lastDate)
            if (!input.weekly || input.lastDate < details.start.toLocalDate()) bad("Choose a valid series end date.")
        }
    }

    private fun newShift(input: ShiftInput) =
        Shift(UUID.randomUUID(), input.details, input.weekly, input.lastDate, input.intervalWeeks ?: 1)

    private fun revision(lock: String) =
        jdbc.sql("SELECT revision FROM schedule_revision WHERE id = 1 $lock").query(Long::class.javaObjectType).single()

    private fun read(): ScheduleState {
        val shifts = jdbc.sql("SELECT * FROM care_shift").query { row, _ ->
            Shift(row.getObject("id", UUID::class.java), row.details(), row.getBoolean("weekly"),
                row.getObject("last_date", LocalDate::class.java), row.getInt("interval_weeks"))
        }.list().associateBy { it.id }
        val exceptions = jdbc.sql("SELECT * FROM shift_exception").query { row, _ ->
            OccurrenceKey(row.getObject("series_id", UUID::class.java), row.getObject("slot", LocalDate::class.java)) to
                if (row.getObject("starts_at") == null) null else row.details()
        }.list().toMap()
        return ScheduleState(shifts, exceptions)
    }

    private fun persist(before: ScheduleState, after: ScheduleState) {
        for (id in before.shifts.keys - after.shifts.keys) {
            jdbc.sql("DELETE FROM care_shift WHERE id = :id").param("id", id).update()
        }
        for ((id, shift) in after.shifts) {
            if (before.shifts[id] == shift) continue
            jdbc.sql("""
                INSERT INTO care_shift (id, starts_at, ends_at, caregivers, note, weekly, last_date, interval_weeks)
                VALUES (:id, :start, :end, string_to_array(:caregivers, ','), :note, :weekly, :lastDate, :intervalWeeks)
                ON CONFLICT (id) DO UPDATE SET starts_at = excluded.starts_at, ends_at = excluded.ends_at,
                    caregivers = excluded.caregivers, note = excluded.note, weekly = excluded.weekly,
                    last_date = excluded.last_date, interval_weeks = excluded.interval_weeks
            """).param("id", id).details(shift.details).param("weekly", shift.weekly)
                .param("lastDate", shift.lastDate).param("intervalWeeks", shift.intervalWeeks).update()
        }
        for (key in before.exceptions.keys - after.exceptions.keys) {
            jdbc.sql("DELETE FROM shift_exception WHERE series_id = :id AND slot = :slot")
                .param("id", key.shiftId).param("slot", key.slot).update()
        }
        for ((key, details) in after.exceptions) {
            if (before.exceptions.containsKey(key) && before.exceptions[key] == details) continue
            jdbc.sql("""
                INSERT INTO shift_exception (series_id, slot, starts_at, ends_at, caregivers, note)
                VALUES (:id, :slot, :start, :end, string_to_array(:caregivers, ','), :note)
                ON CONFLICT (series_id, slot) DO UPDATE SET starts_at = excluded.starts_at,
                    ends_at = excluded.ends_at, caregivers = excluded.caregivers, note = excluded.note
            """).param("id", key.shiftId).param("slot", key.slot).details(details).update()
        }
    }

    private fun JdbcClient.StatementSpec.details(details: ShiftDetails?) =
        param("start", details?.start).param("end", details?.end)
            .param("caregivers", details?.caregiverIds?.joinToString(",")).param("note", details?.note)

    private fun ResultSet.details(): ShiftDetails {
        val array = getArray("caregivers")
        val caregiverIds = try { (array.array as Array<*>).map { it.toString() } } finally { array.free() }
        return ShiftDetails(getObject("starts_at", LocalDateTime::class.java),
            getObject("ends_at", LocalDateTime::class.java), caregiverIds, getString("note"))
    }
}

internal fun warningRange(input: ShiftInput, anchor: LocalDate = input.details.start.toLocalDate()): Pair<LocalDate, LocalDate> =
    anchor to if (input.weekly) anchor.plusWeeks(12) else input.details.end.toLocalDate().plusDays(1)

internal fun findOverlaps(occurrences: List<Occurrence>, affected: (Occurrence) -> Boolean): List<Overlap> {
    val result = mutableListOf<Overlap>()
    for ((index, shift) in occurrences.withIndex()) {
        val (start, end) = shift.details.interval()
        for (otherIndex in index + 1 until occurrences.size) {
            val other = occurrences[otherIndex]
            val (otherStart, otherEnd) = other.details.interval()
            if (otherStart >= end) break
            if ((!affected(shift) && !affected(other)) || otherEnd <= start) continue
            val shared = shift.details.caregiverIds.intersect(other.details.caregiverIds.toSet())
            if (shared.isNotEmpty()) result += Overlap(shift.details.start, other.details.start, shared.toList())
        }
    }
    return result
}

internal fun validateDate(date: LocalDate) {
    if (date.year !in 1900..9998) bad("Choose a valid calendar date.")
}
private fun bad(message: String): Nothing = throw ResponseStatusException(HttpStatus.BAD_REQUEST, message)
private fun missing(): Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND, "Shift not found.")

@RestController
@RequestMapping("/api/schedule")
class ScheduleController(private val schedule: Schedule) {
    @GetMapping
    fun view(@RequestParam from: LocalDate, @RequestParam until: LocalDate) = schedule.view(from, until)

    @PostMapping("/changes")
    fun change(@AuthenticationPrincipal principal: FamilyPrincipal, @RequestBody change: ShiftChange) =
        mapOf("revision" to schedule.change(principal, change))

    @ExceptionHandler(OverlapConfirmation::class)
    @ResponseStatus(HttpStatus.CONFLICT)
    fun overlaps(exception: OverlapConfirmation) =
        mapOf("code" to "overlap", "overlaps" to exception.overlaps)
}
