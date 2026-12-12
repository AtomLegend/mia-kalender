package ch.miakalender

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.io.Serializable
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.Principal
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.HexFormat

data class FamilyMember(val id: String, val displayName: String, val caregiver: Boolean)
data class IssuedInvitation(val token: String, val expiresAt: OffsetDateTime)

data class FamilyPrincipal(val id: String, val version: Long) : Principal, Serializable {
    override fun getName(): String = id
}

@Service
class Accounts(private val jdbc: JdbcClient, private val clock: Clock) {
    private val random = SecureRandom()

    fun caregivers(): List<FamilyMember> = jdbc.sql(
        "SELECT id, display_name, caregiver FROM family_member WHERE caregiver ORDER BY display_name, id"
    ).query(::readMember).list()

    fun members(): List<FamilyMember> = jdbc.sql(
        "SELECT id, display_name, caregiver FROM family_member ORDER BY display_name, id"
    ).query(::readMember).list()

    fun member(id: String): FamilyMember? = jdbc.sql(
        "SELECT id, display_name, caregiver FROM family_member WHERE id = :id"
    ).param("id", id).query(::readMember).optional().orElse(null)

    fun accessVersion(id: String): Long? = jdbc.sql(
        "SELECT access_version FROM family_member WHERE id = :id"
    ).param("id", id).query(Long::class.javaObjectType).optional().orElse(null)

    fun create(id: String, displayName: String, caregiver: Boolean) {
        require(id.matches(Regex("[a-z0-9][a-z0-9-]{0,39}"))) { "Use a lowercase account ID of up to 40 characters." }
        require(displayName.isNotBlank() && displayName.length <= 80) { "Enter a name of up to 80 characters." }
        jdbc.sql("INSERT INTO family_member (id, display_name, caregiver) VALUES (:id, :name, :caregiver)")
            .param("id", id).param("name", displayName.trim()).param("caregiver", caregiver).update()
    }

    @Transactional
    fun invite(id: String): IssuedInvitation {
        requireNotNull(lockAccount(id)) { "Unknown account." }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val now = OffsetDateTime.now(clock.withZone(ZoneOffset.UTC))
        jdbc.sql("DELETE FROM invitation WHERE member_id = :id OR expires_at <= :now")
            .param("id", id).param("now", now).update()
        val expiresAt = now.plusHours(48)
        jdbc.sql("INSERT INTO invitation VALUES (:hash, :id, :expiry, NULL)")
            .param("hash", hash(token)).param("id", id).param("expiry", expiresAt).update()
        return IssuedInvitation(token, expiresAt)
    }

    @Transactional
    fun redeem(token: String, current: FamilyPrincipal? = null): FamilyPrincipal? {
        if (!token.matches(Regex("[A-Za-z0-9_-]{43}"))) return null
        val tokenHash = hash(token)
        val id = jdbc.sql("SELECT member_id FROM invitation WHERE token_hash = :hash")
            .param("hash", tokenHash).query(String::class.java).optional().orElse(null) ?: return null
        if (current != null && current.id != id) return null
        val version = lockAccount(id) ?: return null
        if (current != null && current.version != version) return null
        val now = OffsetDateTime.now(clock.withZone(ZoneOffset.UTC))
        val redeemed = jdbc.sql(
            """UPDATE invitation SET used_at = :now
                WHERE token_hash = :hash AND used_at IS NULL AND expires_at > :now"""
        ).param("hash", tokenHash).param("now", now).update()
        return if (redeemed == 1) FamilyPrincipal(id, version) else null
    }

    @Transactional
    fun revoke(id: String) {
        requireNotNull(lockAccount(id)) { "Unknown account." }
        jdbc.sql("UPDATE family_member SET access_version = access_version + 1 WHERE id = :id")
            .param("id", id).update()
        jdbc.sql("DELETE FROM invitation WHERE member_id = :id").param("id", id).update()
        jdbc.sql("DELETE FROM spring_session WHERE principal_name = :id").param("id", id).update()
        jdbc.sql("DELETE FROM push_device WHERE member_id = :id").param("id", id).update()
    }

    private fun lockAccount(id: String): Long? = jdbc.sql(
        "SELECT access_version FROM family_member WHERE id = :id FOR UPDATE"
    ).param("id", id).query(Long::class.javaObjectType).optional().orElse(null)

    private fun hash(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(StandardCharsets.UTF_8)))

    private fun readMember(row: java.sql.ResultSet, rowNumber: Int) =
        FamilyMember(row.getString("id"), row.getString("display_name"), row.getBoolean("caregiver"))
}

@Service
class InvitationLinks(@Value("\${mia.public-url}") private val publicUrl: String) {
    fun origin(): URI {
        val origin = URI.create(publicUrl)
        require(origin.scheme in listOf("https", "http") && origin.host != null &&
            origin.rawUserInfo == null && origin.rawQuery == null && origin.rawFragment == null &&
            origin.path in listOf("", "/")) { "PUBLIC_URL must be the website origin." }
        return origin
    }

    fun link(origin: URI, invitation: IssuedInvitation): String =
        origin.toString().trimEnd('/') + "/#invite=" + invitation.token
}

@Service
class AccountCommands(private val accounts: Accounts, private val links: InvitationLinks) {
    fun run(args: List<String>) {
        when (args.firstOrNull()) {
            "create" -> {
                require(args.size in 3..4 && (args.size == 3 || args[3] == "--caregiver")) { usage }
                accounts.create(args[1], args[2], args.size == 4)
                println("Account created.")
            }
            "invite" -> {
                require(args.size == 2) { usage }
                val origin = links.origin()
                val url = links.link(origin, accounts.invite(args[1]))
                println(url)
                if (System.getenv("MIA_LINK_ONLY") != "true") printQr(url)
            }
            "revoke" -> {
                require(args.size == 2) { usage }
                accounts.revoke(args[1])
                println("Sessions and invitations revoked.")
            }
            else -> error(usage)
        }
    }

    private fun printQr(url: String) {
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 1, 1)
        for (y in 0 until matrix.height step 2) {
            for (x in 0 until matrix.width) {
                val top = matrix[x, y]
                val bottom = y + 1 < matrix.height && matrix[x, y + 1]
                print(when {
                    top && bottom -> "\u001b[30;47m█"
                    top -> "\u001b[30;47m▀"
                    bottom -> "\u001b[30;47m▄"
                    else -> "\u001b[30;47m "
                })
            }
            println("\u001b[0m")
        }
    }

    private companion object {
        const val usage = "Usage: accounts create <id> <name> [--caregiver] | accounts invite <id> | accounts revoke <id>"
    }
}

val sessionLifetime: Duration = Duration.ofDays(90)
