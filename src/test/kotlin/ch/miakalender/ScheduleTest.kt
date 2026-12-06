package ch.miakalender

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

internal fun date(value: String): LocalDate = LocalDate.parse(value)
internal fun time(value: String): LocalDateTime = LocalDateTime.parse(value)
internal fun details(start: String, end: String, vararg ids: String) =
    ShiftDetails(time(start), time(end), ids.toList())

class ScheduleTest {
    @Test
    fun `two-week shifts align to their start across daylight saving and include their end date`() {
        val shift = Shift(UUID.randomUUID(), details("2026-03-15T09:00", "2026-03-15T12:00", "oma"),
            true, date("2026-04-12"), intervalWeeks = 2)
        val state = ScheduleState(mapOf(shift.id to shift), emptyMap())
        val occurrences = state.between(date("2026-03-15"), date("2026-04-27"))
        assertEquals(listOf(time("2026-03-15T09:00"), time("2026-03-29T09:00"), time("2026-04-12T09:00")),
            occurrences.map { it.details.start })
        assertEquals(Duration.ofHours(335), Duration.between(
            occurrences[0].details.interval().first, occurrences[1].details.interval().first
        ))
        assertEquals(listOf(date("2026-04-12")),
            state.between(date("2026-04-07"), date("2026-04-27")).map { it.slot })
        assertFalse(shift.hasSlot(date("2026-03-22")))
    }

    @Test
    fun `weekly shifts preserve wall time through Swiss daylight saving`() {
        val shift = Shift(UUID.randomUUID(), details("2026-03-22T09:00", "2026-03-22T12:00", "oma"), true, null)
        val state = ScheduleState(mapOf(shift.id to shift), emptyMap())
        val occurrences = state.between(date("2026-03-22"), date("2026-04-01"))
        assertEquals(listOf(time("2026-03-22T09:00"), time("2026-03-29T09:00")), occurrences.map { it.details.start })
        assertEquals(Duration.ofHours(167), Duration.between(
            occurrences[0].details.interval().first, occurrences[1].details.interval().first
        ))
    }

    @Test
    fun `overnight exceptional shift is found even when original occurrence is outside the range`() {
        val shift = Shift(UUID.randomUUID(), details("2026-12-01T09:00", "2026-12-01T10:00", "oma"), true, null)
        val override = details("2026-12-12T23:00", "2026-12-13T01:00", "oma")
        val state = ScheduleState(mapOf(shift.id to shift), mapOf(OccurrenceKey(shift.id, date("2026-12-01")) to override))
        assertEquals(override, state.between(date("2026-12-13"), date("2026-12-14")).single().details)
        assertTrue(state.between(date("2026-12-01"), date("2026-12-02")).isEmpty())
    }

    @Test
    fun `overlaps require shared caregivers and do not include adjacent shifts`() {
        val original = Occurrence(UUID.randomUUID(), date("2026-12-01"),
            details("2026-12-01T09:00", "2026-12-01T12:00", "oma", "opa"), false, null)
        val differentCaregiver = original.copy(shiftId = UUID.randomUUID(),
            details = details("2026-12-01T10:00", "2026-12-01T11:00", "other-oma"))
        val overlapping = differentCaregiver.copy(shiftId = UUID.randomUUID(),
            details = details("2026-12-01T11:00", "2026-12-01T12:00", "opa"))
        val adjacent = overlapping.copy(shiftId = UUID.randomUUID(),
            details = details("2026-12-01T12:00", "2026-12-01T14:00", "opa"))
        val overlaps = findOverlaps(listOf(original, differentCaregiver, overlapping, adjacent)) { it == original }
        assertEquals(listOf("opa"), overlaps.single().caregiverIds)
        assertEquals(date("2027-02-23"), warningRange(ShiftInput(original.details, weekly = true)).second)
    }
}
