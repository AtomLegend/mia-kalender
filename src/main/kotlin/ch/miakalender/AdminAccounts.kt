package ch.miakalender

import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.crypto.password.DelegatingPasswordEncoder
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import java.nio.CharBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.HexFormat
import java.util.concurrent.Semaphore

private const val HASH_ID = "pbkdf2-sha256-600000"
private val adminUsername = Regex("[a-z0-9][a-z0-9_-]{2,39}")
private val sessionToken = Regex("[A-Za-z0-9_-]{43}")
private val idleLifetime = Duration.ofMinutes(30)
private val absoluteLifetime = Duration.ofHours(8)

internal sealed interface AdminLogin {
    data class Accepted(val token: String, val username: String) : AdminLogin
    data object Rejected : AdminLogin
    data object Limited : AdminLogin
}

@Service
class AdminAccounts(private val jdbc: JdbcClient, private val clock: Clock) {
    private val random = SecureRandom()
    private val hashSlots = Semaphore(2)
    private val encoder = DelegatingPasswordEncoder(HASH_ID, mapOf(
        HASH_ID to Pbkdf2PasswordEncoder("", 16, 600_000, Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256)
    ))
    private val dummyHash by lazy { encoder.encode(newToken()) }
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun setPassword(username: String, password: CharSequence) {
        require(adminUsername.matches(username)) { "Use a lowercase username with 3–40 characters." }
        require(password.length in 16..128) { "Use a password with 16–128 characters." }
        jdbc.sql("""
            INSERT INTO admin_account (id, username, password_hash) VALUES (1, :username, :hash)
            ON CONFLICT (id) DO UPDATE SET username = excluded.username,
                password_hash = excluded.password_hash, access_version = admin_account.access_version + 1
        """).param("username", username).param("hash", encoder.encode(password)).update()
        jdbc.sql("DELETE FROM admin_session").update()
        log.info("Admin credentials provisioned or reset")
    }

    internal fun login(username: String, password: String, sourceIp: String): AdminLogin {
        if (!reserveAttempt(sourceIp)) return AdminLogin.Limited
        if (!hashSlots.tryAcquire()) return AdminLogin.Limited
        try {
            val credential = jdbc.sql("SELECT username, password_hash, access_version FROM admin_account WHERE id = 1")
                .query { row, _ -> Credential(row.getString(1), row.getString(2), row.getLong(3)) }
                .optional().orElse(null)
            val matchingAccount = credential?.takeIf { it.username == username }
            if (password.length !in 16..128 ||
                !encoder.matches(password, matchingAccount?.hash ?: dummyHash) || matchingAccount == null
            ) return AdminLogin.Rejected

            val token = newToken()
            val now = now()
            jdbc.sql("DELETE FROM admin_session WHERE last_seen_at <= :idle OR created_at <= :absolute")
                .param("idle", now.minus(idleLifetime)).param("absolute", now.minus(absoluteLifetime)).update()
            val inserted = jdbc.sql("""
                INSERT INTO admin_session (token_hash, account_id, access_version, created_at, last_seen_at)
                SELECT :token, id, access_version, :now, :now FROM admin_account
                WHERE id = 1 AND access_version = :version
            """).param("token", hash(token)).param("now", now).param("version", matchingAccount.version).update()
            return if (inserted == 1) AdminLogin.Accepted(token, matchingAccount.username) else AdminLogin.Rejected
        } finally {
            hashSlots.release()
        }
    }

    fun authenticate(token: String): String? {
        if (!sessionToken.matches(token)) return null
        val now = now()
        return jdbc.sql("""
            UPDATE admin_session s SET last_seen_at = :now
            FROM admin_account a
            WHERE s.token_hash = :token AND s.account_id = a.id AND s.access_version = a.access_version
              AND s.last_seen_at > :idle AND s.created_at > :absolute
            RETURNING a.username
        """).param("token", hash(token)).param("now", now).param("idle", now.minus(idleLifetime))
            .param("absolute", now.minus(absoluteLifetime)).query(String::class.java).optional().orElse(null)
    }

    fun signOut(token: String?) {
        if (token != null && sessionToken.matches(token)) {
            jdbc.sql("DELETE FROM admin_session WHERE token_hash = :token").param("token", hash(token)).update()
        }
    }

    internal fun confirmPassword(username: String, password: String, sourceIp: String) {
        if (!reserveAttempt(sourceIp) || !hashSlots.tryAcquire()) {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
        }
        try {
            val hash = jdbc.sql("SELECT password_hash FROM admin_account WHERE id = 1 AND username = :username")
                .param("username", username).query(String::class.java).optional().orElse(null)
            if (password.length !in 16..128 || !encoder.matches(password, hash ?: dummyHash) || hash == null) {
                throw ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid administrator password.")
            }
        } finally {
            hashSlots.release()
        }
    }

    private fun reserveAttempt(sourceIp: String): Boolean {
        val now = now()
        jdbc.sql("DELETE FROM admin_login_limit WHERE window_ends_at < :cutoff")
            .param("cutoff", now.minusHours(1)).update()
        return jdbc.sql("""
            INSERT INTO admin_login_limit (source_ip, window_ends_at, attempts)
            VALUES (CAST(:ip AS inet), :windowEnd, 1)
            ON CONFLICT (source_ip) DO UPDATE
            SET window_ends_at = CASE WHEN admin_login_limit.window_ends_at <= :now
                    THEN excluded.window_ends_at ELSE admin_login_limit.window_ends_at END,
                attempts = CASE WHEN admin_login_limit.window_ends_at <= :now
                    THEN 1 ELSE admin_login_limit.attempts + 1 END
            WHERE admin_login_limit.window_ends_at <= :now OR admin_login_limit.attempts < 5
        """).param("ip", sourceIp).param("windowEnd", now.plusMinutes(15)).param("now", now).update() == 1
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock.withZone(ZoneOffset.UTC))

    private fun newToken(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    private fun hash(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

    private data class Credential(val username: String, val hash: String, val version: Long)
}

@Service
class AdminCommands(private val accounts: AdminAccounts) {
    fun run(args: List<String>) {
        require(args.size == 2 && args[0] == "set-password") { "Usage: admin set-password <username>" }
        val console = requireNotNull(System.console()) { "Run this command in an interactive terminal." }
        val password = requireNotNull(console.readPassword("Admin password: "))
        try {
            val confirmation = requireNotNull(console.readPassword("Repeat password: "))
            try {
                require(password.contentEquals(confirmation)) { "Passwords do not match." }
                accounts.setPassword(args[1], CharBuffer.wrap(password))
                println("Admin credentials saved. Previous admin sessions were revoked.")
            } finally {
                confirmation.fill('\u0000')
            }
        } finally {
            password.fill('\u0000')
        }
    }
}
