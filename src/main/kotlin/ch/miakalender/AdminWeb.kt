package ch.miakalender

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.Authentication
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.context.SecurityContextHolderFilter
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.*
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.server.ResponseStatusException
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

private const val MAX_LOGIN_BODY_BYTES = 4_096

class AdminCookies(private val secure: Boolean) {
    val sessionName = if (secure) "__Host-MIA_ADMIN" else "MIA_ADMIN"
    val csrfName = if (secure) "__Host-MIA_ADMIN_CSRF" else "MIA_ADMIN_CSRF"

    fun token(request: HttpServletRequest): String? =
        request.cookies?.singleOrNull { it.name == sessionName }?.value

    fun session(value: String, expired: Boolean = false): String =
        ResponseCookie.from(sessionName, value).secure(secure).httpOnly(true).sameSite("Strict").path("/")
            .apply { if (expired) maxAge(Duration.ZERO) }.build().toString()

    fun csrf(): CookieCsrfTokenRepository = CookieCsrfTokenRepository().apply {
        setCookieName(csrfName)
        setHeaderName("X-MIA-ADMIN-CSRF")
        setCookieCustomizer { it.secure(secure).httpOnly(true).sameSite("Strict").path("/") }
    }
}

@Configuration
@ConditionalOnWebApplication
class AdminSecurity(
    @Value("\${mia.admin-enabled}") private val enabled: Boolean,
    @Value("\${mia.secure-cookie}") private val secure: Boolean
) {
    @Bean
    fun adminCookies() = AdminCookies(secure)

    @Bean
    @Order(1)
    fun adminFilterChain(
        http: HttpSecurity,
        admins: AdminAccounts,
        cookies: AdminCookies,
        links: InvitationLinks
    ): SecurityFilterChain {
        if (enabled) {
            val origin = links.origin()
            require((secure && origin.scheme == "https") ||
                (!secure && origin.scheme == "http" && origin.host in setOf("localhost", "127.0.0.1", "[::1]"))
            ) { "Admin access requires HTTPS or a loopback development origin." }
        }

        http.securityMatcher("/api/admin", "/api/admin/**")
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .requestCache { it.disable() }
            .logout { it.disable() }
            .csrf { it.csrfTokenRepository(cookies.csrf()) }
            .exceptionHandling {
                it.authenticationEntryPoint { _, response, _ -> response.sendError(HttpStatus.UNAUTHORIZED.value()) }
            }
            .headers {
                it.referrerPolicy { policy -> policy.policy(NO_REFERRER) }
                it.contentSecurityPolicy { policy -> policy.policyDirectives("default-src 'none'; frame-ancestors 'none'") }
            }
            .authorizeHttpRequests {
                if (enabled) {
                    it.requestMatchers(HttpMethod.GET, "/api/admin/csrf").permitAll()
                    it.requestMatchers(HttpMethod.POST, "/api/admin/login").permitAll()
                    it.anyRequest().hasRole("ADMIN")
                } else {
                    it.anyRequest().denyAll()
                }
            }
        if (enabled) {
            http.addFilterAfter(object : OncePerRequestFilter() {
                override fun doFilterInternal(
                    request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain
                ) {
                    val username = cookies.token(request)?.let(admins::authenticate)
                    if (username != null) {
                        val context = SecurityContextHolder.createEmptyContext()
                        context.authentication = UsernamePasswordAuthenticationToken.authenticated(
                            username, null, listOf(SimpleGrantedAuthority("ROLE_ADMIN"))
                        )
                        SecurityContextHolder.setContext(context)
                    }
                    chain.doFilter(request, response)
                }
            }, SecurityContextHolderFilter::class.java)
        }
        return http.build()
    }
}

@RestController
@RequestMapping("/api/admin")
@ConditionalOnWebApplication
@ConditionalOnProperty(name = ["mia.admin-enabled"], havingValue = "true")
class AdminController(
    private val admins: AdminAccounts,
    private val members: AdminMembers,
    private val cookies: AdminCookies,
    private val mapper: JsonMapper
) {
    private val log = LoggerFactory.getLogger(javaClass)

    data class Credentials(val username: String, val password: String)
    data class SessionInfo(val username: String)
    data class NewMember(val id: String, val displayName: String, val caregiver: Boolean = false)

    @GetMapping("/csrf")
    fun csrf(token: CsrfToken) = mapOf("header" to token.headerName, "token" to token.token)

    @PostMapping("/login", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun login(request: HttpServletRequest, response: HttpServletResponse): SessionInfo {
        if (request.contentLengthLong > MAX_LOGIN_BODY_BYTES) throw ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE)
        val body = request.inputStream.readNBytes(MAX_LOGIN_BODY_BYTES + 1)
        if (body.size > MAX_LOGIN_BODY_BYTES) throw ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE)
        val credentials = try {
            mapper.readValue(body, Credentials::class.java)
        } catch (_: JacksonException) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sign-in request.")
        } ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sign-in request.")

        return when (val result = admins.login(credentials.username, credentials.password, request.remoteAddr)) {
            is AdminLogin.Accepted -> {
                admins.signOut(cookies.token(request))
                response.addHeader(HttpHeaders.SET_COOKIE, cookies.session(result.token))
                cookies.csrf().saveToken(null, request, response)
                log.info("Admin {} signed in", result.username)
                SessionInfo(result.username)
            }
            AdminLogin.Rejected -> throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials.")
            AdminLogin.Limited -> {
                response.setHeader(HttpHeaders.RETRY_AFTER, "900")
                throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
            }
        }
    }

    @GetMapping("/session")
    fun session(authentication: Authentication) = SessionInfo(authentication.name)

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(request: HttpServletRequest, response: HttpServletResponse) {
        admins.signOut(cookies.token(request))
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.session("", expired = true))
        cookies.csrf().saveToken(null, request, response)
    }

    @GetMapping("/members")
    fun members() = members.list()

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(authentication: Authentication, @RequestBody member: NewMember) =
        members.create(authentication.name, member.id, member.displayName, member.caregiver)

    @PostMapping("/members/{id}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    fun replace(authentication: Authentication, @PathVariable id: String) = members.replace(authentication.name, id)

    @PostMapping("/members/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(authentication: Authentication, @PathVariable id: String) = members.revoke(authentication.name, id)

    @ExceptionHandler(DuplicateKeyException::class)
    fun duplicateAccount() = ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("code" to "duplicate-account"))

    @ExceptionHandler(IllegalArgumentException::class)
    fun invalidAccount() = ResponseEntity.badRequest().body(mapOf("code" to "invalid-account"))
}

@Controller
@ConditionalOnWebApplication
@ConditionalOnProperty(name = ["mia.admin-enabled"], havingValue = "true")
class AdminPage {
    @GetMapping("/admin", "/admin/")
    fun page(): String = "forward:/index.html"
}
