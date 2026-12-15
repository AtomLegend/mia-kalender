# Admin Calendar History and Session Activity Implementation Plan

Draft v1

## Approved specification

[Specification draft v1](spec.md), approved by the requester on 2026-12-15.

## Technical approach

- **Calendar history.** Add a Flyway migration for an append-only `calendar_history` table with a UUID, server timestamp, authenticated account ID and display name at the time, action, target, recurrence scope, and structured before-and-after values. Index the timestamp and UUID for deterministic newest-first pagination. Pass the authenticated `FamilyPrincipal` into the existing shift write path and use the principal already supplied for vacations. Write the record in the existing calendar transaction after validation, while holding the existing revision lock. Derive values from the persisted or computed before-and-after state.
- **Recurring shifts and no-ops.** Group the operation under the selected occurrence and scope. For a single occurrence, compare its actual effective details, including overrides. For future changes, compare the outgoing and incoming series starting at the cutover, together with affected stored exceptions. Treat a replacement UUID as a storage detail and suppress an audit entry for a user-visible no-op. Record overrides that are moved, removed, or converted to separate shifts without materializing an open-ended series.
- **Activity reports.** Add an authenticated, CSRF-protected `POST /api/auth/activity` endpoint. Resolve the current session from the request and accept an optional, bounded device label. Store activity in a small table keyed to Spring Session's stable database primary ID, with cascading deletion when the session is removed. Store the account's latest activity in a nullable timestamp on the family account. Use server time and atomic updates so older or concurrent requests cannot move last-seen backwards. Avoid repeated writes within one minute for each session unless a valid device label changes. Never accept a session ID or a target account from the client.
- **Browser behavior.** After session loading or sign-in, report activity on page open. Use browser-provided model hints when available, otherwise report a short device family label when detectable. During foreground use, send another report on the next real interaction after the throttle interval. Skip timer-only heartbeats and requests from hidden pages. Treat reporting as best effort so an unsupported browser or reporting failure can still use the calendar.
- **Admin interface.** Place the history and per-session data behind the existing administrator authentication. Provide paginated history summaries and fetch the grouped detail for a selected row. Show field labels and old and new values side by side, render event text as plain text, and show times in Europe/Zurich. Extend the existing account response and interface to show the account's latest use and each active session's device label, last seen, and remaining lifetime. Keep the existing expiry filtering for revoked and expired sessions.
- **Recovery.** Include the audit table in the existing signed backup restore allowlist for compatible archives. Keep session activity out of a fresh installation's restored active sessions. Follow the existing backup schema compatibility check.

## Implementation steps

1. Add the migration, history repository and DTOs. Update the shift and vacation write paths to record audited results inside the existing transaction. Verify rollback, no-op detection, and recurrence grouping. Covers AC-1 and AC-2.
2. Add the history API to the admin security chain and add the history panel to the React admin console. Verify permission boundaries, descending pagination, and clear before-and-after rendering. Covers AC-2 and AC-3.
3. Add the activity endpoint and database updates, wire the calendar page load and foreground interactions, then update the admin session list. Verify label migration, expiry, multiple sessions on one account, and idle behavior. Covers AC-4 through AC-6.
4. Add history to compatible backup recovery and run a fresh-install restore test. Update the admin documentation with the start-of-history boundary and device label limitations. Covers AC-3 and AC-6.
5. Run backend, frontend, and browser checks. Obtain independent verification against the accepted specification.

## Verification

- **AC-1 and AC-2** | Run `./gradlew check` against PostgreSQL. Cover creation, editing, deletion, vacation changes, recurring scope, rehomed overrides, no-ops, stale revisions, and overlap warnings followed by a successful confirmation.
- **AC-3** | Test anonymous and family-session access rejection, admin access, stable pagination with tied timestamps, and archived event identity after deletion. Run the existing Docker backup recovery drill with a history entry in the fixture. Verify the entry survives recovery and the destination admin stays signed in.
- **AC-4 through AC-6** | Test the activity endpoint with a valid CSRF token and missing credentials or CSRF. Cover old sessions, missing and changed device labels, overlong input, two active devices, renewal, revoked sessions, and monotonic timestamps. Verify account last seen survives session expiry. Run `npm --prefix frontend run check` and Playwright for device fallbacks and the admin history and session views.

## Risks and recovery

The history contains the same private details as the calendar. Keep the endpoints administrator-only and leave history and activity payloads out of Grafana. Event and actor snapshots remain readable if an account is renamed or an event is deleted. Existing backups use the documented compatible app version for restore. Current sessions continue through the migration and show unknown labels until their browsers report them.

## Plan approval

- Status | Approved
- Approver, date, version, and evidence | Requester, 2026-12-15, draft v1, “i approve” in response to the request to approve plan v1
