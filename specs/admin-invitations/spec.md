# Admin Page for Family Accounts and Invitations

## Acceptance criteria

- AC-1. A single operator account can sign in with a username and password at /admin. Admin and family authorizations are independent and can coexist. Family members continue to authenticate by invitation.
- AC-2. The admin page lists every family member, their calendar permissions, their eligibility for shift assignment, and the expiry and time remaining for each active session. Existing permissions are read-only.
- AC-3. The admin can create a member with the chosen eligibility and display the first invitation as a QR code and copyable link. Reissuing replaces an unused invitation and preserves active sessions.
- AC-4. A separate confirmed action invalidates all sessions and outstanding invitations for a family member. The administrator can reset their own credentials through the operator CLI.
- AC-5. The deployment upgrades the backend to a supported Spring Boot release. Existing family accounts, invitations, and shifts survive the upgrade. Notify users in advance of the one-time session reset.

## Approval

Specification v1 was approved in chat on 2026-12-08. The requester also chose to include the Spring Boot upgrade in this feature.
