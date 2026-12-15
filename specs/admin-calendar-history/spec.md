# Admin Calendar History and Session Activity

Draft v1

## Purpose and scope

Give the administrator a history of calendar changes and show which devices are signed in and when each account last used the calendar.

## Acceptance criteria

- **AC-1 Calendar history.** Record successful additions, edits, and deletions of shifts and caregiver vacations. Each record includes the authenticated family account, server timestamp, action, and enough event detail to identify it after deletion. Save history in the same transaction as the calendar change. Rejected, rolled-back, and no-op changes produce no entries.
- **AC-2 Before and after.** For an edit, show the old and new value for each changed field. Additions show the event created, and deletions show the event removed. Show the relevant time, caregiver, note, vacation title or dates, and repeat settings wherever they apply. Group edits to a recurring shift under the same action and distinguish a single occurrence from a change affecting future occurrences. Include related occurrence changes caused by the same edit.
- **AC-3 Admin access.** Provide a read-only, newest-first history in the admin console with pagination and timestamps displayed in Swiss time. Use the authenticated account as the recorded actor. A shared family account is attributed to that account regardless of which person held the device. History begins when the feature goes live. Preserve recorded history in subsequent compatible backup and restore operations.
- **AC-4 Device labels.** When the family calendar opens, the signed-in client sends an optional device label for its current session. Save a valid label if it is new or differs from the stored label. Keep the previous label when the browser supplies no valid value. Use the reported device model when available and a broader label such as iPhone or Android when the browser supplies only that much. Show an unknown state for sessions without a label. Treat all labels as untrusted display text. Do not use the label for authentication or store the raw browser identification string.
- **AC-5 Last seen.** Record a server timestamp on an authenticated calendar page load and refresh it during actual foreground use at a bounded frequency. Background polling and an idle open tab do not count as activity. Show each active session's device, last seen, and expiry together. Show the account's most recent recorded use even after its sessions expire.
- **AC-6 Migration and privacy.** Existing family sessions remain valid, with device labels and last-seen data filled when people return. Only the administrator can read the history and other accounts' activity. Calendar values and device labels stay within the application and its encrypted backups.

## Evidence and assumptions

- Shift and vacation writes already use transactions and a shared calendar revision. The shift service distinguishes one-off shifts, a single occurrence, and future occurrences. [Shift logic](../../src/main/kotlin/ch/miakalender/Schedule.kt) · [Vacation logic](../../src/main/kotlin/ch/miakalender/Vacations.kt)
- The admin console already lists active family session expiration times. Session reporting is per active family session on the same console. [Current admin session listing](../../src/main/kotlin/ch/miakalender/AdminMembers.kt)
- Exact hardware labels depend on browser support. Safari on iPhone typically provides only the device family. The initial feature uses automatic labels and does not require anyone to identify their model manually. [Browser device model support](https://developer.mozilla.org/en-US/docs/Web/API/NavigatorUAData/getHighEntropyValues)
- Proposed first version retains calendar history until a retention policy is requested. Device labels are stored with active sessions and follow their existing lifetime. Account-level last seen is kept as a single timestamp.

## Specification approval

- Status | Approved
- Approver, date, version, and evidence | Requester, 2026-12-15, draft v1, “lets do that” in response to the request to approve the specification
