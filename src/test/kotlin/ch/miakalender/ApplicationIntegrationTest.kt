package ch.miakalender

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.web.server.ResponseStatusException
import org.testcontainers.containers.PostgreSQLContainer
import java.net.CookieManager
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import javax.sql.DataSource

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApplicationIntegrationTest {
    @Autowired lateinit var jdbc: JdbcClient
    @Autowired lateinit var accounts: Accounts
    @Autowired lateinit var schedule: Schedule
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var dataSource: DataSource
    @LocalServerPort var port: Int = 0

    @BeforeEach
    fun reset() {
        jdbc.sql("TRUNCATE family_member, spring_session, care_shift CASCADE").update()
        jdbc.sql("UPDATE schedule_revision SET revision = 0").update()
        accounts.create("parent", "Parent", false)
        accounts.create("oma", "Oma", true)
        accounts.create("opa", "Opa", true)
        accounts.create("other-oma", "Other Oma", true)
        accounts.create("other-opa", "Other Opa", true)
    }

    @Test
    fun `login needs CSRF and a fresh invitation and revocation invalidates sessions`() {
        val client = browser()
        val token = accounts.invite("parent")
        assertEquals(401, client.get("/api/auth/session").statusCode())
        assertEquals(403, client.post("/api/auth/invite", mapOf("token" to token), csrf = false).statusCode())
        assertEquals(200, client.post("/api/auth/invite", mapOf("token" to token)).statusCode())
        assertEquals("parent", client.get("/api/auth/session").json()["member"]["id"].asText())
        assertEquals(4, client.get("/api/auth/session").json()["caregivers"].size())
        assertEquals(401, browser().post("/api/auth/invite", mapOf("token" to token)).statusCode())
        val replacement = accounts.invite("parent")
        accounts.revoke("parent")
        assertEquals(401, client.get("/api/auth/session").statusCode())
        assertEquals(401, browser().post("/api/auth/invite", mapOf("token" to replacement)).statusCode())
    }

    @Test
    fun `expired invitations are rejected and concurrent redemption succeeds only once`() {
        val expired = accounts.invite("parent")
        jdbc.sql("UPDATE invitation SET expires_at = NOW() - INTERVAL '1 minute'").update()
        assertNull(accounts.redeem(expired))
        val fresh = accounts.invite("parent")
        Executors.newFixedThreadPool(2).use { threads ->
            val start = CountDownLatch(1)
            val results = (1..2).map { threads.submit<FamilyPrincipal?> { start.await(); accounts.redeem(fresh) } }
            start.countDown()
            assertEquals(1, results.count { it.get() != null })
        }
    }

    @Test
    fun `revoked browser can sign in anew and sessions expire after their absolute lifetime`() {
        val client = browser()
        val one = client.post("/api/auth/invite", mapOf("token" to accounts.invite("parent")))
        assertEquals(200, one.statusCode())
        assertEquals(204, client.post("/api/auth/logout").statusCode())
        assertEquals(401, client.get("/api/auth/session").statusCode())
        val second = client.post("/api/auth/invite", mapOf("token" to accounts.invite("parent")))
        assertEquals(200, second.statusCode())

        val sessionId = jdbc.sql("SELECT primary_id FROM spring_session WHERE principal_name = 'parent'")
            .query(String::class.java).single()
        val bytes = java.io.ByteArrayOutputStream().also {
            java.io.ObjectOutputStream(it).use { stream -> stream.writeObject(0L) }
        }.toByteArray()
        jdbc.sql("""
            UPDATE spring_session_attributes SET attribute_bytes = :value
            WHERE session_primary_id = :id AND attribute_name = 'mia.login-time'
        """).param("id", sessionId).param("value", bytes).update()
        assertEquals(401, client.get("/api/auth/session").statusCode())
    }

    @Test
    fun `future edits split the series and preserve earlier and retained exceptions`() {
        val initial = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma", "other-opa"), true)
        schedule.change(ShiftChange(0, initial))
        val id = schedule.view(date("2026-12-01"), date("2027-01-01")).occurrences.first().shiftId
        val changed = ShiftInput(details("2026-12-15T11:00", "2026-12-15T12:00", "opa"))
        schedule.change(ShiftChange(1, changed, id, date("2026-12-15")))
        schedule.change(ShiftChange(2, shiftId = id, slot = date("2026-12-22")))
        val newer = ShiftInput(details("2026-12-08T10:00", "2026-12-08T12:00", "other-oma"), true, date("2026-12-24"))
        schedule.change(ShiftChange(3, newer, id, date("2026-12-08"), Scope.FUTURE))
        val actual = schedule.view(date("2026-12-01"), date("2027-01-01")).occurrences
        assertEquals(listOf(date("2026-12-01"), date("2026-12-08"), date("2026-12-15")), actual.map { it.slot })
        assertEquals(listOf("oma", "other-opa"), actual[0].details.caregiverIds)
        assertEquals(listOf("other-oma"), actual[1].details.caregiverIds)
        assertEquals(listOf("opa"), actual[2].details.caregiverIds)
        schedule.change(ShiftChange(4, shiftId = actual[1].shiftId, slot = actual[1].slot, scope = Scope.FUTURE))
        assertEquals(listOf(id), schedule.view(date("2026-12-01"), date("2027-01-01")).occurrences.map { it.shiftId })
    }

    @Test
    fun `creation warns on overlap and revision rejects stale confirmation`() {
        val shift = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma"))
        schedule.change(ShiftChange(0, shift))
        val overlaps = assertThrows(OverlapConfirmation::class.java) { schedule.change(ShiftChange(1, shift)) }
        assertEquals(listOf("oma"), overlaps.overlaps.single().caregiverIds)
        assertEquals(1L, schedule.view(date("2026-12-01"), date("2026-12-02")).revision)
        assertThrows(ResponseStatusException::class.java) {
            schedule.change(ShiftChange(0, shift, confirmOverlap = true))
        }
        schedule.change(ShiftChange(1, shift, confirmOverlap = true))
        assertEquals(2, schedule.view(date("2026-12-01"), date("2026-12-02")).occurrences.size)
    }

    @Test
    fun `editing all future shifts replaces the selected override`() {
        val start = date("2026-12-01")
        val selected = date("2026-12-08")
        val until = date("2026-12-16")
        val original = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma"), true)
        schedule.change(ShiftChange(0, original))
        val id = schedule.view(start, until).occurrences.first().shiftId

        val override = ShiftInput(details("2026-12-08T12:00", "2026-12-08T14:00", "opa"))
        schedule.change(ShiftChange(1, override, id, selected))
        val replacement = ShiftInput(details("2026-12-08T10:00", "2026-12-08T13:00", "other-oma"), true)
        schedule.change(ShiftChange(2, replacement, id, selected, Scope.FUTURE))

        val shifts = schedule.view(start, until).occurrences
        assertEquals(listOf("oma", "other-oma", "other-oma"), shifts.map { it.details.caregiverIds.single() })
        assertEquals(replacement.details, shifts[1].details)
    }

    @Test
    fun `migration preserves the interval of one-off and weekly shifts`() {
        val schema = "interval_test_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
        try {
            flyway.target("1").load().migrate()
            jdbc.sql("""
                INSERT INTO $schema.care_shift (id, starts_at, ends_at, caregivers, note, weekly)
                VALUES (gen_random_uuid(), '2026-12-01 09:00', '2026-12-01 12:00', ARRAY['oma'], 'one-off', false),
                       (gen_random_uuid(), '2026-12-02 09:00', '2026-12-02 12:00', ARRAY['oma'], 'weekly', true)
            """).update()
            flyway.target("2").load().migrate()

            val migrated = jdbc.sql("SELECT weekly, interval_weeks FROM $schema.care_shift ORDER BY starts_at")
                .query { row, _ -> row.getBoolean("weekly") to row.getInt("interval_weeks") }.list()
            assertEquals(listOf(false to 1, true to 1), migrated)
        } finally {
            jdbc.sql("DROP SCHEMA IF EXISTS $schema CASCADE").update()
        }
    }

    @Test
    fun `two-week series keeps its interval and exceptions when shifted or canceled`() {
        val start = date("2026-12-01")
        val until = date("2027-03-01")
        val initial = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma"),
            weekly = true, intervalWeeks = 2)
        schedule.change(ShiftChange(0, initial))
        val id = schedule.view(start, until).occurrences.first().shiftId
        val override = ShiftInput(details("2026-12-15T10:00", "2026-12-15T12:00", "opa"))
        schedule.change(ShiftChange(1, override, id, date("2026-12-15")))
        schedule.change(ShiftChange(2, shiftId = id, slot = date("2026-12-29")))
        val laterOverride = ShiftInput(details("2027-01-26T10:00", "2027-01-26T12:00", "opa"))
        schedule.change(ShiftChange(3, laterOverride, id, date("2027-01-26")))

        val selected = date("2027-01-12")
        val replacement = ShiftInput(details("2027-01-12T11:00", "2027-01-12T13:00", "other-oma"),
            weekly = true, lastDate = date("2027-02-09"))
        assertThrows(ResponseStatusException::class.java) {
            schedule.change(ShiftChange(4, replacement.copy(intervalWeeks = 1), id, selected, Scope.FUTURE))
        }
        schedule.change(ShiftChange(4, replacement, id, selected, Scope.FUTURE))
        val shifts = schedule.view(start, until).occurrences
        assertEquals(listOf(start, date("2026-12-15"), selected, date("2027-01-26"), date("2027-02-09")),
            shifts.map { it.slot })
        assertEquals(listOf("oma", "opa", "other-oma", "opa", "other-oma"), shifts.map { it.details.caregiverIds.single() })
        assertTrue(shifts.all { it.intervalWeeks == 2 })

        schedule.change(ShiftChange(5, shiftId = shifts.last().shiftId, slot = shifts.last().slot, scope = Scope.FUTURE))
        assertEquals(shifts.dropLast(1).map { it.slot }, schedule.view(start, until).occurrences.map { it.slot })
    }

    @Test
    fun `two-week overlap warnings use actual occurrences and the 12-week window`() {
        for ((index, day) in listOf("2026-12-08", "2026-12-15", "2027-02-23").withIndex()) {
            val oneOff = ShiftInput(details("${day}T10:00", "${day}T11:00", "oma"))
            schedule.change(ShiftChange(index.toLong(), oneOff))
        }
        val twoWeeks = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma"),
            weekly = true, intervalWeeks = 2)
        val warning = assertThrows(OverlapConfirmation::class.java) { schedule.change(ShiftChange(3, twoWeeks)) }
        assertEquals(time("2026-12-15T09:00"), warning.overlaps.single().startsAt)
        assertEquals(4L, schedule.change(ShiftChange(3, twoWeeks, confirmOverlap = true)))
    }

    private fun browser(): Browser = Browser(HttpClient.newBuilder().cookieHandler(CookieManager()).build())

    private inner class Browser(private val client: HttpClient) {
        fun get(path: String): HttpResponse<String> =
            client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString())

        fun post(path: String, body: Any = emptyMap<String, String>(), csrf: Boolean = true): HttpResponse<String> {
            val builder = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            if (csrf) {
                val token = get("/api/auth/csrf").json()
                builder.header(token["header"].asText(), token["token"].asText())
            }
            return client.send(builder.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString())
        }
    }

    private fun uri(path: String) = URI.create("http://localhost:$port$path")
    private fun HttpResponse<String>.json(): JsonNode = mapper.readTree(body())

    companion object {
        private val database by lazy { PostgreSQLContainer("postgres:17").apply { start() } }

        @JvmStatic
        @DynamicPropertySource
        fun datasource(properties: DynamicPropertyRegistry) {
            properties.add("spring.datasource.url") { System.getenv("MIA_TEST_DATABASE_URL") ?: database.jdbcUrl }
            properties.add("spring.datasource.username") { System.getenv("MIA_TEST_DATABASE_USER") ?: database.username }
            properties.add("spring.datasource.password") {
                if (System.getenv("MIA_TEST_DATABASE_URL") != null) System.getenv("MIA_TEST_DATABASE_PASSWORD") ?: ""
                else database.password
            }
        }
    }
}
