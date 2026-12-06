# Every-Two-Weeks Shifts

## Purpose and scope

Allow a family member to schedule care on alternating weeks. The shift editor offers one-off, weekly, and every-two-weeks scheduling for new shifts. The interval of an existing series is fixed.

## Acceptance criteria

- AC-1. Select **Alle zwei Wochen** to repeat a shift every 14 days from its chosen start, with an optional inclusive end date. The local time stays the same in Europe/Zurich across daylight-saving changes.
- AC-2. Edit or cancel one occurrence, or this and following occurrences, with the same rules as for weekly shifts. Future edits keep the original interval and preserve earlier occurrences.
- AC-3. The existing 12-week overlap check warns for actual overlaps with an occurrence. It ignores skipped weeks.
- AC-4. Existing one-off and weekly shifts retain their dates and behavior after upgrading. Both calendar views identify every-two-weeks shifts.

## Specification approval

Draft v1 approved in chat on 2026-12-05.
