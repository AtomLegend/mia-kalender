# Calendar Hostname Specification

## Purpose and scope

Family members can use either calendar address without losing an active session established on `www.werhuetetmia.ch`. The redirect sends visitors from `werhuetetmia.ch` to `www.werhuetetmia.ch`, the documented origin for new invitations. The family and admin cookies remain scoped to the host that issued them.

## Acceptance criteria

- AC-1. Opening the bare hostname lands on the corresponding HTTPS page on the www hostname. An active www session opens the calendar without another invitation.
- AC-2. An unused invitation on either hostname reaches the invitation screen and can be redeemed once. A redirect preserves the URL path, query, and invitation fragment.
- AC-3. Existing www sessions remain usable. A session created only on the bare hostname may require one new invitation to sign in on www. Account and calendar data remain intact.
- AC-4. GitHub deployment applies the behavior through the normal release process without manual server commands or edits to production `.env`.

## Evidence, assumptions, and questions

- Evidence | [Family cookie configuration](../../src/main/kotlin/ch/miakalender/WebSecurity.kt) scopes the cookie to one host. The [deployment runbook](../../deploy/README.md) documents both HTTPS hostnames and uses www for generated invitations.
- Assumption | Both HTTPS hostnames reach the production stack. The live proxy configuration has yet to be verified for this change.
- Confirmed | The bare address may redirect to www.

## Specification approval

- Status | Approved by the requester on 2026-12-10
- Version | 1
- Evidence | "yes please do a redirect"
