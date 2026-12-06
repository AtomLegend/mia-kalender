# Every-Two-Weeks Shifts Implementation Plan

## Approvals

Specification draft v1 was approved in chat on 2026-12-05. The request “Implement the plan” approved the technical plan in the same conversation.

## Implementation

1. Add the defaulted interval column and preserve the existing schedule API fields. Cover AC-1 and AC-4.
2. Generate dates from the start of each series and its interval. Keep the original interval for future edits and use the expanded dates to check overlaps. Cover AC-1 through AC-3.
3. Add the German recurrence selector and label, and update the documentation. Cover AC-1 and AC-4.

## Verification

Run `./gradlew check`, `npm --prefix frontend run check`, and `npm --prefix frontend run build`. Verify migration from V1 against test data. Use Playwright to exercise the existing weekly workflow and create and view an every-two-weeks shift. Record independent verification in tasks.md.
