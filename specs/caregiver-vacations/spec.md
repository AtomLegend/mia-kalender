# Caregiver Vacations Specification

## Purpose and scope

Caregivers can mark when they are on vacation so the family can spot shifts that may need new coverage. A vacation is an all-day entry with a title, a caregiver, and inclusive start and end dates in the Swiss calendar.

## Acceptance criteria

- AC-1. A signed-in caregiver can add, edit, and remove their own vacation. The form displays their name and requires a title and both dates. Everyone with family calendar access can see the vacation and open its details. The server enforces write permissions.
- AC-2. A vacation can cover a single day or consecutive days. The end date must be on or after the start date. For example, 10–12 January includes all of 12 January.
- AC-3. Vacation entries appear in soft red in the agenda, month calendar, and detail view. A visible **Ferien** label also distinguishes them from childcare shifts. Details show the title, caregiver, and date range.
- AC-4. When adding or editing a vacation, the server checks for overlapping shifts assigned to that caregiver across the entire vacation. This includes one-off, weekly, biweekly, and overnight shifts and accounts for edits and cancellations of individual occurrences.
- AC-5. If there is a conflict, show the affected shifts and let the caregiver go back or explicitly save the vacation anyway. Saving the vacation leaves shift assignments intact. If the schedule changes before confirmation, check the conflicts again.

## Evidence and assumptions

- Evidence | [The schedule service](../../src/main/kotlin/ch/miakalender/Schedule.kt) already expands actual shift occurrences and supports a warning with explicit confirmation.
- Confirmed permission | Caregivers manage their own dates. Other family members can read them. Current childcare scheduling permissions continue to apply to shifts.
- Proposed scope | Run conflict checks when a vacation is saved or edited. This feature adds no push notifications.

## Specification approval

- Status | Approved by the requester on 2026-12-13
- Version | 1
- Evidence | "looks good"
