# To do later

- [ ] Support invitations at `https://www.werhuetetmia.ch`. Configure Caddy to serve a valid certificate for the `www` hostname and verify that a fresh invitation opens and can be accepted.
- [ ] Improve how invitations are created and accepted. Use the production Compose project mix-up as a starting point. The server accepted account and invitation commands for the `deploy` project even though the live calendar uses `mia-kalender`. Clarify the desired operator workflow and how to explain an invalid link before implementing changes.
