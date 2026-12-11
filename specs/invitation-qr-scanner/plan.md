# Invitation QR Scanner Implementation Plan

## Approved specification

[Specification v1](spec.md), approved by the requester on 2026-12-11.

## Technical approach

Add the scanner to the signed-out React page in `frontend/src/main.tsx`. Start the camera from the user's button click, request video only with a preference for the rear camera, and render a muted inline preview. Use a lazy-loaded, pinned `jsqr` dependency to decode downscaled canvas frames at a bounded rate. The decoder runs in the browser and needs no CDN, worker, or server endpoint. Verify its license and check for known advisories before adding it. [Decoder documentation](https://www.npmjs.com/package/jsqr)

Close the scanner and stop its tracks on cancel, successful scan, page exit, component unmount, or camera error. If a delayed permission grant arrives after cancellation, stop that stream as soon as it resolves. Show a clear link-based fallback when camera access fails. Restore focus to the scan button after cancellation and make scanner status available to assistive technology. [Browser camera behavior](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia)

### Security checks for scanned input

Treat decoded QR text as untrusted. Accept only the exact emitted format `<allowed-origin>/#invite=<token>` with a token of 43 ASCII letters, digits, underscores, or hyphens. On the production site, allow only the two documented HTTPS origins. In local development, allow only the current loopback origin. Bound the decoded text length before parsing. Reject credentials, non-allowlisted ports, extra path or query components, duplicate parameters, percent encoding, and control characters. [OWASP input validation guidance](https://cheatsheetseries.owasp.org/cheatsheets/Input_Validation_Cheat_Sheet.html#allowlist-vs-denylist)

Keep camera frames and decoded text in the browser. Pass only the validated token in memory to the existing confirmation screen. Use fixed UI strings for scan results. The scanner will never treat QR text as HTML, script, a URL to visit or fetch, or an instruction to run. It will never log the decoded URL or token. Preserve the existing Content Security Policy.

After confirmation, send only a JSON token to the fixed same-origin redemption endpoint. Preserve CSRF protection, the backend's independent token validation, and parameterized database queries. There is no backend QR or image parser. Pin the decoder in the lockfile, check known advisories, and review its browser bundle and loading path before release.

## Implementation and verification

1. Add the scanner and URL parser under `frontend/src/`. Cover valid invitations and rejection of oversized text, malformed tokens, unsupported URL schemes, unrelated hosts, encoded or duplicate parameters, and markup as inert input. Run `npm --prefix frontend run check`. AC-1 through AC-4.
2. Add a Playwright flow that feeds a real invitation QR image through a simulated camera, confirms that scanning alone leaves the invitation unused, and completes sign-in. Verify rejected codes cause no page navigation or redemption, and cover cancellation, browser permission denial, and recovery with a fresh invitation. Run `npm --prefix frontend run build` and `npm --prefix frontend run e2e` against the disposable Compose stack. AC-1 through AC-4.
3. Verify the camera preview, successful scan, cancellation, and permission handling on iOS Safari and Android Chrome over HTTPS. Record browser and device versions. Keep physical-device checks pending when the devices are unavailable. AC-5.
4. Have a reviewer who did not implement the scanner check the approved criteria and test evidence.

## Risks and recovery

Camera access depends on HTTPS and browser permission. The direct invitation link stays available. The change needs no database migration or deployment setting. A rollback removes the scanner and leaves existing links and sessions usable.

## Plan approval

- Status | Approved by the requester on 2026-12-11
- Version | 2
- Evidence | "i approve"
