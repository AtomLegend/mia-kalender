package ch.miakalender

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.SecurityContextHolderFilter
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER
import org.springframework.session.web.http.DefaultCookieSerializer
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.server.ResponseStatusException
import java.time.Clock
import java.time.Instant
import java.time.Duration

@Configuration
@ConditionalOnWebApplication
class WebSecurity {
    @Bean
    fun contexts() = HttpSessionSecurityContextRepository()

    @Bean
    fun csrfTokens() = HttpSessionCsrfTokenRepository()

    @Bean
    fun sessionCookie(@Value("\${mia.secure-cookie}") secure: Boolean) = DefaultCookieSerializer().apply {
        setCookieName("MIA_SESSION")
        setCookieMaxAge(sessionLifetime.seconds.toInt())
        setUseSecureCookie(secure)
        setUseHttpOnlyCookie(true)
        setSameSite("Lax")
        setCookiePath("/")
    }

    @Bean
    fun security(
        http: HttpSecurity,
        accounts: Accounts,
        clock: Clock,
        contexts: HttpSessionSecurityContextRepository,
        csrfTokens: HttpSessionCsrfTokenRepository
    ): SecurityFilterChain = http
        .securityContext { it.securityContextRepository(contexts) }
        .csrf { it.csrfTokenRepository(csrfTokens) }
        .authorizeHttpRequests {
            it.requestMatchers("/", "/index.html", "/admin", "/admin/", "/assets/**", "/actuator/health", "/error",
                "/reminders-sw.js", "/manifest.webmanifest", "/calendar-icon.png", "/calendar-icon-192.png").permitAll()
            it.requestMatchers("/api/auth/csrf", "/api/auth/invite").permitAll()
            it.anyRequest().authenticated()
        }
        .requestCache { it.disable() }
        .logout { it.logoutUrl("/api/auth/logout").logoutSuccessHandler { _, response, _ -> response.status = 204 } }
        .exceptionHandling { it.authenticationEntryPoint { _, response, _ -> response.sendError(401) } }
        .headers {
            it.referrerPolicy { policy -> policy.policy(NO_REFERRER) }
            it.contentSecurityPolicy { policy ->
                policy.policyDirectives("default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'")
            }
        }
        .addFilterAfter(object : OncePerRequestFilter() {
            override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
                val context = SecurityContextHolder.getContext()
                val principal = context.authentication?.principal as? FamilyPrincipal
                if (principal != null) {
                    val session = request.getSession(false)
                    val created = session?.getAttribute("mia.login-time") as? Long
                    if (created == null || clock.millis() - created >= sessionLifetime.toMillis() ||
                        accounts.accessVersion(principal.id) != principal.version
                    ) {
                        session?.invalidate()
                        SecurityContextHolder.clearContext()
                    }
                }
                chain.doFilter(request, response)
            }
        }, SecurityContextHolderFilter::class.java)
        .build()
}

@RestController
@RequestMapping("/api/auth")
@ConditionalOnWebApplication
class AuthController(
    private val accounts: Accounts,
    private val clock: Clock,
    private val contexts: HttpSessionSecurityContextRepository,
    private val csrfTokens: HttpSessionCsrfTokenRepository
) {
    data class InvitationRequest(val token: String)
    data class SignedIn(
        val member: FamilyMember, val caregivers: List<FamilyMember>, val expiresAt: Instant, val renewalWarning: Boolean
    )

    @GetMapping("/csrf")
    fun csrf(token: CsrfToken) = mapOf("header" to token.headerName, "token" to token.token)

    @GetMapping("/session")
    fun session(@AuthenticationPrincipal principal: FamilyPrincipal, request: HttpServletRequest): SignedIn {
        val loginTime = request.getSession(false)?.getAttribute("mia.login-time") as? Long
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        val expiry = Instant.ofEpochMilli(loginTime).plus(sessionLifetime)
        return SignedIn(
            accounts.member(principal.id) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED),
            accounts.caregivers(), expiry, renewalWarning(expiry, clock.instant())
        )
    }

    @PostMapping("/invite")
    fun invite(
        @RequestBody invitation: InvitationRequest,
        @AuthenticationPrincipal current: FamilyPrincipal?,
        request: HttpServletRequest,
        response: HttpServletResponse
    ): SignedIn {
        if (current != null) throw ResponseStatusException(HttpStatus.CONFLICT, "Sign out first.")
        return redeem(invitation, null, request, response)
    }

    @PostMapping("/renew")
    fun renew(
        @RequestBody invitation: InvitationRequest,
        @AuthenticationPrincipal current: FamilyPrincipal?,
        request: HttpServletRequest,
        response: HttpServletResponse
    ): SignedIn {
        if (current == null) throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        return redeem(invitation, current, request, response)
    }

    private fun redeem(
        invitation: InvitationRequest, current: FamilyPrincipal?,
        request: HttpServletRequest, response: HttpServletResponse
    ): SignedIn {
        val principal = accounts.redeem(invitation.token, current)
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired invitation.")
        request.getSession(true)
        request.changeSessionId()
        request.session.maxInactiveInterval = sessionLifetime.seconds.toInt()
        request.session.setAttribute("mia.login-time", clock.millis())
        csrfTokens.saveToken(null, request, response)
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, emptyList())
        SecurityContextHolder.setContext(context)
        contexts.saveContext(context, request, response)
        return session(principal, request)
    }
}

internal fun renewalWarning(expiry: Instant, now: Instant): Boolean =
    now >= expiry.minus(Duration.ofDays(21))
