# Family Childcare Calendar Specification

## Purpose and scope

Give one family a shared, private schedule for childcare. The two parents and four grandparents have individual accounts with equal scheduling permissions. Any combination of the four grandparents can be assigned to a shift. Account management happens through server commands.

## Acceptance criteria

- AC-1. An operator can issue an individual QR code and tappable passwordless invitation. A confirmed invitation works once within 48 hours. A browser can remain signed in for up to 90 days. The operator can revoke sessions and unused invitations.
- AC-2. All six users can view, add, edit and cancel shifts through a React and TypeScript interface. The phone layout opens to an agenda, offers a month view and uses German with Swiss formatting.
- AC-3. Shifts have one or more caregivers, start and end times and an optional note. Weekly shifts support optional end dates and separate single-occurrence and future edits and cancellations. Earlier occurrences survive future changes. Releases use Europe/Zurich local calendar time.
- AC-4. The app requires confirmation for overlapping assignments on the dates affected by a one-off change or in the 12 weeks starting with a weekly change.
- AC-5. Docker starts a persistent local app and PostgreSQL. GitHub CI tests the app and publishes a tested image from main. A manual workflow can deploy the image to an HTTPS server once configured.

## Specification approval

Approved in chat as draft v2, 2026-12-04. Server address, credentials and live verification remain pending.
