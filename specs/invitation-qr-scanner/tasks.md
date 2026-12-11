# Invitation QR Scanner Tasks

## Implementation

- [x] T-1 | Add the scanner, preview, and permission handling | AC-1, AC-4
- [x] T-2 | Validate scanned invitation URLs and reuse confirmation | AC-2, AC-3

## Testing

- [x] AC-1 through AC-4 | Frontend checks, production build, and Playwright camera and sign-in flows
- [x] AC-2 through AC-4 | Validate the decoded-input boundary, decoder dependency, and absence of navigation or redemption after rejected scans
- [ ] AC-5 | Physical-device verification on iOS Safari and Android Chrome is pending.

## Independent verification

- [x] Independent Codex reviewer checked the final working-tree source and tests against AC-1 through AC-4. TypeScript and all four frontend unit tests passed in the independent run. The reviewer confirmed the QR input boundary and rechecked camera cleanup, cancellation focus, and used-code recovery after revisions.
- [ ] AC-5 | Review physical-device results when available.

## Verification evidence

- Frontend TypeScript, all four frontend unit tests, and the production frontend build passed.
- The npm package metadata and tarball integrity matched the lockfile for `jsqr@1.4.0`. OSV returned zero published advisories for that version. The build serves the decoder as a lazy-loaded same-origin chunk.
- All three scanner Playwright tests passed against the final Docker image. A simulated camera fed real admin-generated QR codes. The tests covered permission denial, cancellation before a late grant, stopping capture when the page is hidden, rejected-origin behavior with no external requests, redemption only after confirmation, and recovery with a fresh QR after a used invitation.
