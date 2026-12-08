# Architecture

Spring Boot 4 serves the compiled React and TypeScript frontend and a same-origin JSON API. Vite builds the frontend. The Kotlin app uses Java 21, Spring JDBC, Spring Security, and Spring Session JDBC. PostgreSQL holds family members, invitations, browser sessions, shifts, and exceptions. Flyway owns the schema.

An invitation is a single-use random token. The URL carries it in a fragment, which the frontend removes before sending it in a CSRF-protected POST. The database stores only the hash. Revocation deletes sessions and invitations and increases the account’s access version, so a session saved by an in-flight sign-in also becomes invalid.

A separate Spring Security chain protects the admin API. The singleton admin account uses a salted PBKDF2 password hash. Its short-lived sessions have a distinct host-only cookie, and PostgreSQL stores only hashed admin session tokens. The production proxy provides the client address to the PostgreSQL-backed login limiter.

Shift times are stored as local calendar times in Europe/Zurich. Recurring occurrences are calculated from a series start and its interval in weeks, then merged with exceptions keyed by their original date. Range comparisons resolve daylight-saving gaps forward and choose the earlier offset during ambiguous times. An edit of all future shifts splits the series in a transaction. A single schedule revision prevents concurrent or stale writes.

Docker builds the frontend and packages it into the application jar. Local Compose starts the app and PostgreSQL. GitHub Actions verifies the image and publishes it on main. The production Compose configuration runs behind Caddy, with the application port bound to loopback.
