package ch.miakalender

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.session.FindByIndexNameSessionRepository
import org.springframework.session.Session
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime

data class AdminFamilySession(val expiresAt: Instant, val deviceLabel: String?, val lastSeen: OffsetDateTime?)
data class AdminMember(
    val id: String, val displayName: String, val caregiver: Boolean,
    val sessions: List<AdminFamilySession>, val lastSeen: OffsetDateTime?,
) {
    val expiresAt: List<Instant> get() = sessions.map { it.expiresAt }
}
data class AdminMemberList(val serverNow: Instant, val members: List<AdminMember>)
data class AdminInvitation(val accountId: String, val url: String, val expiresAt: OffsetDateTime, val qrRows: List<String>)

@Service
@ConditionalOnWebApplication
class AdminMembers(
    private val accounts: Accounts,
    private val sessions: FindByIndexNameSessionRepository<out Session>,
    private val links: InvitationLinks,
    private val activity: FamilyActivity,
    private val clock: Clock
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun list(): AdminMemberList {
        val now = clock.instant()
        val devices = activity.devices()
        val lastSeen = activity.accountTimestamps()
        return AdminMemberList(now, accounts.members().map { member ->
            val accessVersion = accounts.accessVersion(member.id)
            val active = sessions.findByPrincipalName(member.id).values.mapNotNull { session ->
                val context = session.getAttribute<SecurityContext>(
                    HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY
                )
                val principal = context?.authentication?.principal as? FamilyPrincipal ?: return@mapNotNull null
                val loginTime = session.getAttribute<Long>("mia.login-time") ?: return@mapNotNull null
                if (principal.id != member.id || principal.version != accessVersion) return@mapNotNull null
                val absolute = Instant.ofEpochMilli(loginTime).plus(sessionLifetime)
                val idle = session.lastAccessedTime.plus(session.maxInactiveInterval)
                val expiration = minOf(absolute, idle)
                if (!expiration.isAfter(now)) return@mapNotNull null
                val device = devices[session.id]
                AdminFamilySession(expiration, device?.deviceLabel, device?.lastSeen)
            }.sortedBy { it.expiresAt }
            AdminMember(member.id, member.displayName, member.caregiver, active, lastSeen[member.id])
        })
    }

    @Transactional
    fun create(actor: String, id: String, displayName: String, caregiver: Boolean): AdminInvitation {
        accounts.create(id, displayName, caregiver)
        val invitation = issue(id)
        log.info("Admin {} created family account {} and issued its first invitation", actor, id)
        return invitation
    }

    @Transactional
    fun replace(actor: String, id: String): AdminInvitation {
        requireMember(id)
        val invitation = issue(id)
        log.info("Admin {} replaced invitation for family account {}", actor, id)
        return invitation
    }

    @Transactional
    fun revoke(actor: String, id: String) {
        requireMember(id)
        accounts.revoke(id)
        log.info("Admin {} revoked access for family account {}", actor, id)
    }

    private fun issue(id: String): AdminInvitation {
        val origin = links.origin()
        val invitation = accounts.invite(id)
        val url = links.link(origin, invitation)
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 1, 1)
        val rows = List(matrix.height) { row ->
            buildString(matrix.width) {
                for (column in 0 until matrix.width) append(if (matrix[column, row]) '1' else '0')
            }
        }
        return AdminInvitation(id, url, invitation.expiresAt, rows)
    }

    private fun requireMember(id: String) {
        if (accounts.member(id) == null) throw ResponseStatusException(HttpStatus.NOT_FOUND)
    }
}
