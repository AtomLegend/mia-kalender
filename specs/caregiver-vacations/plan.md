# Caregiver Vacations Implementation Plan

## Approved specification

[Specification v1](spec.md), approved on 2026-12-13.

## Implementation

1. **Store and authorize vacations.** Add a Flyway migration for vacations with an ID, caregiver account, title, and inclusive date range. Return vacations intersecting the requested range alongside shifts in the existing calendar response. Add authenticated create, edit, and delete operations. The server takes the caregiver ID from the signed-in account, verifies that the account is a caregiver, and verifies ownership on edits and deletes. Use the existing schedule revision to reject stale writes. AC-1, AC-2.
2. **Check conflicts against real shift occurrences.** Convert the vacation range into a Swiss local interval from midnight on the start date to midnight after the end date. Reuse the schedule expander and compare actual shift start and end times, including overnight shifts and recurring exceptions. Check the full vacation range even when it extends beyond one calendar response. Return a structured warning containing affected shifts and require an explicit confirmation tied to the checked schedule revision. If that revision has changed, refresh and run the check again. AC-4, AC-5.
3. **Add the calendar experience.** Add **Ferien eintragen** for caregivers. Use the same red styling and visible **Ferien** label in agenda entries, month indicators and the selected-day list, and vacation details. Show the title, caregiver, and dates. Offer edit and delete controls to the owner. Highlight conflicts in the form and offer **Zurück** and **Trotzdem speichern**. AC-1, AC-3, AC-5.

## Verification

- Run `./gradlew check` against disposable PostgreSQL. Test own-account writes, rejection of cross-account writes, inclusive dates, no overlap at an exact midnight boundary, overnight overlap, moved and cancelled occurrences, vacations longer than one calendar response, and conflict confirmation after a concurrent change.
- Run `npm --prefix frontend run check` and the Playwright suite. Verify creating a vacation, seeing and confirming a conflict, red and text indicators in both views, and opening its details on a phone-sized viewport.
- Obtain independent review against AC-1 through AC-5. Verify production after an authorized deployment.

## Rollout

The additive migration creates an empty vacation table. Existing shift data and notification scheduling carry over. The normal GitHub release applies the migration.

## Plan approval

- Status | Approved by the requester on 2026-12-13
- Version | 1
- Evidence | "i approve"
