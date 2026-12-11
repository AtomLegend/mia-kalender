# Invitation QR Scanner Specification

## Purpose and scope

Family members can scan a fresh invitation QR code from the signed-out calendar page. This covers a first sign-in and returning after a session expires. The scanner uses the device camera to read a code displayed on another screen or printed on paper. The existing invitation link remains available for a code received on the same device.

## Acceptance criteria

- AC-1. The signed-out landing page has an accessible, German-language **QR-Code scannen** button. The camera is requested only after the user selects the button. The camera view is usable on a phone and has a clear cancel action.
- AC-2. Scanning a valid Mia Kalender invitation shows the existing invitation confirmation. The backend redeems the invitation only after confirmation. Opening a standard invitation link still works.
- AC-3. Unrelated QR codes produce a helpful message. Scanning a code never opens an external address. Used or expired invitations show the existing message and allow the user to try a fresh invitation.
- AC-4. When camera access is unavailable or denied, users get German instructions to open their invitation link. Scanning uses no microphone. The app decodes images on the device and stops using the camera when the user cancels, leaves the scanner, or successfully scans an invitation.
- AC-5. Verify the live scanner flow on iOS Safari and Android Chrome, including permission handling and an existing invitation QR code.

## Evidence and assumptions

- Evidence | The [family landing page](../../frontend/src/main.tsx) already confirms invitations. [The backend](../../src/main/kotlin/ch/miakalender/Accounts.kt) issues single-use invitations valid for 48 hours and defines a 90-day session lifetime. Those lifetimes apply to scanner sign-ins too.
- Assumption | For the live scan, the user can show the code on another screen or on paper. The scanner runs in a browser that provides access to the camera over a secure connection.

## Specification approval

- Status | Approved by the requester on 2026-12-11
- Version | 1
- Evidence | "i approve"
