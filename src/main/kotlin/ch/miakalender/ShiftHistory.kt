package ch.miakalender

import java.time.LocalDate
import java.util.UUID

internal data class ShiftAudit(
    val eventId: UUID, val scope: String, val date: LocalDate, val changes: CalendarChangeSet,
)

internal fun shiftAudit(
    request: ShiftChange,
    before: ScheduleState,
    after: ScheduleState,
    replacementId: UUID?,
    separated: Map<LocalDate, UUID>,
    names: Map<String, String>,
): ShiftAudit {
    val original = request.shiftId?.let(before.shifts::get)
    val replacement = replacementId?.let(after.shifts::get)
    val eventId = original?.id ?: checkNotNull(replacement).id
    val slot = request.slot ?: checkNotNull(replacement).firstDate
    val scope = when {
        original?.weekly != true -> "event"
        request.scope == Scope.FUTURE -> "future"
        else -> "occurrence"
    }
    val changes = when (scope) {
        "future" -> {
            val previousSeries = checkNotNull(original)
            val related = before.exceptions.keys.asSequence()
                .filter { it.shiftId == eventId && it.slot >= slot }
                .sortedBy { it.slot }
                .mapNotNull { key ->
                    val previous = before.occurrence(eventId, key.slot)?.overrideValues(names, "override")
                    val separateId = separated[key.slot]
                    val next = when {
                        separateId != null -> after.occurrence(separateId, null)
                        replacement != null -> after.occurrence(replacement.id, key.slot)
                        else -> null
                    }?.overrideValues(names, when {
                        separateId != null -> "standalone"
                        OccurrenceKey(checkNotNull(replacement).id, key.slot) in after.exceptions -> "override"
                        else -> "series"
                    })
                    if (previous == next) null else CalendarDelta(previous, next, key.slot)
                }.toList()
            CalendarChangeSet(
                CalendarDelta(previousSeries.values(slot, names), replacement?.values(replacement.firstDate, names)),
                related,
            )
        }
        else -> {
            val nextId = replacement?.id ?: eventId
            CalendarChangeSet(CalendarDelta(
                before.occurrence(eventId, slot)?.values(names),
                after.occurrence(nextId, if (scope == "occurrence") slot else null)?.values(names),
            ))
        }
    }
    return ShiftAudit(eventId, scope, slot, changes)
}

private fun Occurrence.values(names: Map<String, String>): EventValues =
    details.values(names, if (weekly) intervalWeeks else null, lastDate)

private fun Occurrence.overrideValues(names: Map<String, String>, form: String): EventValues =
    details.values(names, null, null).filterKeys { it != "interval" && it != "lastDate" } + ("form" to form)

private fun Shift.values(slot: LocalDate, names: Map<String, String>): EventValues =
    detailsAt(slot).values(names, if (weekly) intervalWeeks else null, lastDate)

private fun ShiftDetails.values(names: Map<String, String>, interval: Int?, lastDate: LocalDate?): EventValues = mapOf(
    "start" to start.toString(),
    "end" to end.toString(),
    "caregivers" to caregiverIds.sorted().map { names[it] ?: it },
    "note" to note,
    "interval" to (interval ?: 0).toString(),
    "lastDate" to lastDate?.toString(),
)

internal fun Vacation.values(names: Map<String, String>): EventValues = mapOf(
    "title" to title,
    "caregiver" to (names[caregiverId] ?: caregiverId),
    "fromDate" to fromDate.toString(),
    "toDate" to toDate.toString(),
)
