# Calendar Hostname Implementation Plan

## Approved specification

[Specification v1](spec.md), approved by the requester on 2026-12-10.

## Technical approach

Configure the production Compose service with the exact bare hostname and the canonical www hostname. Add an early Spring Boot web filter that redirects bare-host GET and HEAD requests to the configured HTTPS destination with HTTP 307 and `Cache-Control: no-store`. Keep the scheme and destination fixed from deployment configuration. Copy the request path and query into the redirect without adding a fragment so the browser carries the invitation fragment forward.

The normal GitHub release already uploads production Compose configuration and deploys the app image. The redirect will be disabled when the hostname pair is absent, including local development. Leave the family and admin cookies and database schema as they are.

## Implementation steps

1. Add configuration and the web filter in `src/main`. Verify exact hostname matching, the fixed HTTPS destination, and path and query preservation. AC-1, AC-2.
2. Set the two hostnames in `deploy/compose.yaml` and document the behavior in the deployment runbook. Confirm that Compose enables the redirect with no additional production environment settings. AC-4.
3. Test the filter with bare, www, and unrelated hosts and check a browser flow with an active www session and an unused test invitation arriving on the bare host. Verify that the canonical page can restore the existing session and redeem the invitation once. AC-1 through AC-3.

## Verification

- AC-1 and AC-2 | Run `./gradlew check`. Assert the status and destination, including the original path and query. Use a browser with two test hostnames to verify invitation fragment handling.
- AC-3 | Use the same browser profile before and after navigating through the redirect. Verify that www session cookies stay scoped to www and the existing calendar session works.
- AC-4 | Validate the production Compose configuration with disposable values. After an authorized release, verify the public redirect and www health check. Record live checks as pending until that release runs.

## Risks and recovery

The production proxy must forward the original hostname for this filter to match. Check both public hostnames after release. The redirect uses a temporary status and prevents caching so restoring a previous image also removes the redirect behavior. A session created only on the bare hostname may need a new invitation.

## Plan approval

- Status | Pending
- Version | 1
