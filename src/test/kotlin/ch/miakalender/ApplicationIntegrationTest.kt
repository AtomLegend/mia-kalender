package ch.miakalender

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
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
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.CookieManager
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.Duration
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import javax.sql.DataSource

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["mia.admin-enabled=false"])
class ApplicationIntegrationTest {
    @Autowired lateinit var jdbc: JdbcClient
    @Autowired lateinit var accounts: Accounts
    @Autowired lateinit var admins: AdminAccounts
    @Autowired lateinit var schedule: Schedule
    @Autowired lateinit var push: PushTransport
    @Autowired lateinit var reminderDelivery: ReminderDelivery
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var dataSource: DataSource
    @LocalServerPort var port: Int = 0

    @BeforeEach
    fun reset() {
        jdbc.sql("TRUNCATE family_member, spring_session, care_shift, admin_account, admin_login_limit, calendar_history CASCADE").update()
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
        val token = accounts.invite("parent").token
        assertEquals(401, client.get("/api/auth/session").statusCode())
        assertEquals(403, client.post("/api/auth/invite", mapOf("token" to token), csrf = false).statusCode())
        assertEquals(200, client.post("/api/auth/invite", mapOf("token" to token)).statusCode())
        assertEquals("parent", client.get("/api/auth/session").json()["member"]["id"].stringValue())
        assertEquals(4, client.get("/api/auth/session").json()["caregivers"].size())
        assertEquals(401, browser().post("/api/auth/invite", mapOf("token" to token)).statusCode())
        val replacement = accounts.invite("parent").token
        accounts.revoke("parent")
        assertEquals(401, client.get("/api/auth/session").statusCode())
        assertEquals(401, browser().post("/api/auth/invite", mapOf("token" to replacement)).statusCode())
    }

    @Test
    fun `expired invitations are rejected and concurrent redemption succeeds only once`() {
        val expired = accounts.invite("parent").token
        jdbc.sql("UPDATE invitation SET expires_at = NOW() - INTERVAL '1 minute'").update()
        assertNull(accounts.redeem(expired))
        val fresh = accounts.invite("parent").token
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
        val one = client.post("/api/auth/invite", mapOf("token" to accounts.invite("parent").token))
        assertEquals(200, one.statusCode())
        assertEquals(204, client.post("/api/auth/logout").statusCode())
        assertEquals(401, client.get("/api/auth/session").statusCode())
        val second = client.post("/api/auth/invite", mapOf("token" to accounts.invite("parent").token))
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
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, initial))
        val id = schedule.view(date("2026-12-01"), date("2027-01-01")).occurrences.first().shiftId
        val sameOccurrence = ShiftInput(initial.details.copy(
            start = initial.details.start.plusWeeks(1), end = initial.details.end.plusWeeks(1)))
        assertEquals(1L, schedule.change(FamilyPrincipal("parent", 0),
            ShiftChange(1, sameOccurrence, id, date("2026-12-08"))))
        assertEquals(1L, schedule.change(FamilyPrincipal("parent", 0),
            ShiftChange(1, sameOccurrence.copy(weekly = true), id, date("2026-12-08"), Scope.FUTURE)))
        assertEquals(0, jdbc.sql("SELECT count(*) FROM shift_exception").query(Int::class.javaObjectType).single())
        assertEquals(1, jdbc.sql("SELECT count(*) FROM care_shift").query(Int::class.javaObjectType).single())
        assertEquals(1, jdbc.sql("SELECT count(*) FROM calendar_history").query(Int::class.javaObjectType).single())
        val changed = ShiftInput(details("2026-12-15T11:00", "2026-12-15T12:00", "opa"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(1, changed, id, date("2026-12-15")))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(2, shiftId = id, slot = date("2026-12-22")))
        val newer = ShiftInput(details("2026-12-08T10:00", "2026-12-08T12:00", "other-oma"), true, date("2026-12-24"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(3, newer, id, date("2026-12-08"), Scope.FUTURE))
        val actual = schedule.view(date("2026-12-01"), date("2027-01-01")).occurrences
        assertEquals(listOf(date("2026-12-01"), date("2026-12-08"), date("2026-12-15")), actual.map { it.slot })
        assertEquals(listOf("oma", "other-opa"), actual[0].details.caregiverIds)
        assertEquals(listOf("other-oma"), actual[1].details.caregiverIds)
        assertEquals(listOf("opa"), actual[2].details.caregiverIds)
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(4, shiftId = actual[1].shiftId, slot = actual[1].slot, scope = Scope.FUTURE))
        assertEquals(listOf(id), schedule.view(date("2026-12-01"), date("2027-01-01")).occurrences.map { it.shiftId })
        val history = mapper.readTree(jdbc.sql("""
            SELECT changes::text FROM calendar_history WHERE scope = 'future' AND action = 'deleted'
        """).query(String::class.java).single())
        assertEquals("2026-12-15", history["related"][0]["slot"].stringValue())
        assertEquals("2026-12-15T11:00", history["related"][0]["before"]["start"].stringValue())
        assertTrue(history["related"][0]["after"].isNull)
    }

    @Test
    fun `creation warns on overlap and revision rejects stale confirmation`() {
        val shift = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, shift))
        val overlaps = assertThrows(OverlapConfirmation::class.java) { schedule.change(FamilyPrincipal("parent", 0), ShiftChange(1, shift)) }
        assertEquals(listOf("oma"), overlaps.overlaps.single().caregiverIds)
        assertEquals(1L, schedule.view(date("2026-12-01"), date("2026-12-02")).revision)
        assertThrows(ResponseStatusException::class.java) {
            schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, shift, confirmOverlap = true))
        }
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(1, shift, confirmOverlap = true))
        assertEquals(2, schedule.view(date("2026-12-01"), date("2026-12-02")).occurrences.size)
    }

    @Test
    fun `editing all future shifts replaces the selected override`() {
        val start = date("2026-12-01")
        val selected = date("2026-12-08")
        val until = date("2026-12-16")
        val original = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma"), true)
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, original))
        val id = schedule.view(start, until).occurrences.first().shiftId

        val override = ShiftInput(details("2026-12-08T12:00", "2026-12-08T14:00", "opa"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(1, override, id, selected))
        val replacement = ShiftInput(details("2026-12-08T10:00", "2026-12-08T13:00", "other-oma"), true)
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(2, replacement, id, selected, Scope.FUTURE))

        val shifts = schedule.view(start, until).occurrences
        assertEquals(listOf("oma", "other-oma", "other-oma"), shifts.map { it.details.caregiverIds.single() })
        assertEquals(replacement.details, shifts[1].details)
    }

    @Test
    fun `same account QR renewal rotates one session and leaves wrong account codes unused`() {
        val boundary = Instant.parse("2027-03-01T12:00:00Z")
        val boundaryExpiry = boundary.plus(Duration.ofDays(21))
        assertFalse(renewalWarning(boundaryExpiry, boundary.minusMillis(1)))
        assertTrue(renewalWarning(boundaryExpiry, boundary))
        val first = browser()
        val second = browser()
        val initial = first.post("/api/auth/invite", mapOf("token" to accounts.invite("oma").token))
        assertEquals(200, initial.statusCode())
        val cookie = initial.headers().firstValue("Set-Cookie").orElseThrow().substringBefore(';')
        val oldSession = first.get("/api/auth/session").json()
        assertFalse(oldSession["renewalWarning"].booleanValue())

        val agedLogin = Instant.now().minus(Duration.ofDays(70)).toEpochMilli()
        val serialized = java.io.ByteArrayOutputStream().also { buffer ->
            java.io.ObjectOutputStream(buffer).use { it.writeObject(agedLogin) }
        }.toByteArray()
        jdbc.sql("""
            UPDATE spring_session_attributes SET attribute_bytes = :bytes
            WHERE attribute_name = 'mia.login-time' AND session_primary_id IN (
                SELECT primary_id FROM spring_session WHERE principal_name = 'oma'
            )
        """).param("bytes", serialized).update()
        assertTrue(first.get("/api/auth/session").json()["renewalWarning"].booleanValue())
        assertEquals(200, second.post("/api/auth/invite", mapOf("token" to accounts.invite("oma").token)).statusCode())
        val secondExpiry = second.get("/api/auth/session").json()["expiresAt"].stringValue()
        val wrong = mapOf("token" to accounts.invite("opa").token)
        assertEquals(401, first.post("/api/auth/renew", wrong).statusCode())
        assertEquals(200, browser().post("/api/auth/invite", wrong).statusCode())
        val fresh = mapOf("token" to accounts.invite("oma").token)
        assertEquals(403, first.post("/api/auth/renew", fresh, csrf = false).statusCode())
        assertEquals(401, browser().post("/api/auth/renew", fresh).statusCode())
        val renewed = first.post("/api/auth/renew", fresh)
        assertEquals(200, renewed.statusCode())
        assertFalse(renewed.json()["renewalWarning"].booleanValue())
        val expiry = Instant.parse(renewed.json()["expiresAt"].stringValue())
        assertTrue(Duration.between(Instant.now(), expiry).toHours() >= 2159)
        assertNotEquals(cookie, renewed.headers().firstValue("Set-Cookie").orElseThrow().substringBefore(';'))
        val oldCookieRequest = HttpRequest.newBuilder(uri("/api/auth/session")).header("Cookie", cookie).GET().build()
        assertEquals(401, HttpClient.newHttpClient().send(oldCookieRequest, HttpResponse.BodyHandlers.discarding()).statusCode())
        assertEquals(secondExpiry, second.get("/api/auth/session").json()["expiresAt"].stringValue())
        assertEquals(401, first.post("/api/auth/renew", fresh).statusCode())
    }

    @Test
    fun `push preferences and subscriptions are scoped and due deliveries retry and track changes`() {
        val oma = browser()
        val opa = browser()
        assertEquals(401, browser().get("/api/reminders").statusCode())
        assertEquals(200, oma.post("/api/auth/invite", mapOf("token" to accounts.invite("oma").token)).statusCode())
        assertEquals(200, opa.post("/api/auth/invite", mapOf("token" to accounts.invite("opa").token)).statusCode())
        val publicKey = oma.get("/api/reminders").json()["publicKey"].stringValue()
        assertEquals(87, publicKey.length)
        val auth = "A".repeat(22)
        val endpoint = "https://fcm.googleapis.com/fcm/send/fixture"
        val device = mapOf("endpoint" to endpoint, "keys" to mapOf("p256dh" to publicKey, "auth" to auth))
        val setting = mapOf("enabled" to true, "daysBefore" to 1, "time" to "18:00")
        assertEquals(400, oma.post("/api/reminders/settings", setting + ("daysBefore" to 8)).statusCode())
        assertEquals(403, oma.post("/api/reminders/settings", setting, csrf = false).statusCode())
        assertEquals(204, oma.post("/api/reminders/settings", setting).statusCode())
        assertEquals(18, LocalTime.parse(oma.get("/api/reminders").json()["time"].stringValue()).hour)
        assertEquals(400, oma.post("/api/reminders/devices", device + ("endpoint" to "https://unrelated.invalid/push")).statusCode())
        assertEquals(204, oma.post("/api/reminders/devices", device).statusCode())
        assertEquals(409, opa.post("/api/reminders/devices", device).statusCode())
        val prepared = push.requestFor(PushDevice(endpoint, "oma", publicKey, auth), "test", "fixture", 120)!!
        assertEquals("fcm.googleapis.com", prepared.uri().host)
        assertEquals("aes128gcm", prepared.headers().firstValue("Content-Encoding").orElseThrow())
        assertEquals(204, opa.post("/api/reminders/devices/remove", mapOf("endpoint" to endpoint)).statusCode())

        val start = "2027-03-28T09:00"
        val shift = ShiftInput(details(start, "2027-03-28T11:00", "oma"), weekly = true, intervalWeeks = 2)
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, shift))
        val due = Instant.parse("2027-03-27T17:00:00Z")
        val calls = mutableListOf<String>()
        var response = 503
        fun tick(at: Instant) = reminderDelivery.deliverDue(at) { target, kind, _, _ ->
            assertEquals("oma", target.memberId)
            calls += kind
            response
        }
        tick(due.minusSeconds(1))
        assertTrue(calls.isEmpty())
        tick(due)
        tick(due.plusSeconds(60))
        assertEquals(listOf("reminder"), calls)
        response = 201
        tick(due.plusSeconds(181))
        tick(due.plusSeconds(240))
        assertEquals(listOf("reminder", "reminder"), calls)

        val occurrence = schedule.view(date("2027-03-28"), date("2027-03-29")).occurrences.single()
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(1, shiftId = occurrence.shiftId, slot = occurrence.slot))
        tick(due.plusSeconds(300))
        tick(due.plusSeconds(360))
        assertEquals(listOf("reminder", "reminder", "change"), calls)

        val standalone = ShiftInput(details("2027-03-28T12:00", "2027-03-28T14:00", "oma"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(2, standalone))
        tick(due.plusSeconds(420))
        val original = schedule.view(date("2027-03-28"), date("2027-03-29")).occurrences.single()
        val farAway = ShiftInput(details("2027-05-28T12:00", "2027-05-28T14:00", "oma"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(3, farAway, original.shiftId, original.slot))
        response = 400
        tick(due.plusSeconds(480))
        tick(due.plusSeconds(780))
        assertEquals(listOf("reminder", "reminder", "change", "reminder", "change"), calls)

        accounts.revoke("oma")
        assertEquals(0L, jdbc.sql("SELECT count(*) FROM push_device").query(Long::class.javaObjectType).single())
    }

    @Test
    fun `migrations preserve family data and reset legacy serialized sessions`() {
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

            jdbc.sql("INSERT INTO $schema.family_member (id, display_name, caregiver) VALUES ('oma', 'Oma', true)").update()
            jdbc.sql("INSERT INTO $schema.invitation (token_hash, member_id, expires_at) VALUES ('test-hash', 'oma', now() + interval '1 day')").update()
            jdbc.sql("""
                INSERT INTO $schema.spring_session
                    (primary_id, session_id, creation_time, last_access_time, max_inactive_interval, expiry_time, principal_name)
                VALUES ('legacy-1', 'legacy-cookie', 1, 1, 3600, 3600001, 'oma')
            """).update()
            jdbc.sql("INSERT INTO $schema.spring_session_attributes VALUES ('legacy-1', 'SPRING_SECURITY_CONTEXT', decode('abcd', 'hex'))").update()
            flyway.target("3").load().migrate()
            val retained = jdbc.sql("""
                SELECT (SELECT count(*) FROM $schema.family_member), (SELECT count(*) FROM $schema.invitation),
                       (SELECT count(*) FROM $schema.care_shift), (SELECT count(*) FROM $schema.spring_session),
                       (SELECT count(*) FROM $schema.spring_session_attributes), (SELECT count(*) FROM $schema.admin_account)
            """).query { row, _ -> (1..6).map(row::getLong) }.single()
            assertEquals(listOf(1L, 1L, 2L, 0L, 0L, 0L), retained)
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
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, initial))
        val id = schedule.view(start, until).occurrences.first().shiftId
        val override = ShiftInput(details("2026-12-15T10:00", "2026-12-15T12:00", "opa"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(1, override, id, date("2026-12-15")))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(2, shiftId = id, slot = date("2026-12-29")))
        val laterOverride = ShiftInput(details("2027-01-26T10:00", "2027-01-26T12:00", "opa"))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(3, laterOverride, id, date("2027-01-26")))

        val selected = date("2027-01-12")
        val replacement = ShiftInput(details("2027-01-12T11:00", "2027-01-12T13:00", "other-oma"),
            weekly = true, lastDate = date("2027-02-09"))
        assertThrows(ResponseStatusException::class.java) {
            schedule.change(FamilyPrincipal("parent", 0), ShiftChange(4, replacement.copy(intervalWeeks = 1), id, selected, Scope.FUTURE))
        }
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(4, replacement, id, selected, Scope.FUTURE))
        val shifts = schedule.view(start, until).occurrences
        assertEquals(listOf(start, date("2026-12-15"), selected, date("2027-01-26"), date("2027-02-09")),
            shifts.map { it.slot })
        assertEquals(listOf("oma", "opa", "other-oma", "opa", "other-oma"), shifts.map { it.details.caregiverIds.single() })
        assertTrue(shifts.all { it.intervalWeeks == 2 })

        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(5, shiftId = shifts.last().shiftId, slot = shifts.last().slot, scope = Scope.FUTURE))
        assertEquals(shifts.dropLast(1).map { it.slot }, schedule.view(start, until).occurrences.map { it.slot })
    }

    @Test
    fun `two-week overlap warnings use actual occurrences and the 12-week window`() {
        for ((index, day) in listOf("2026-12-08", "2026-12-15", "2027-02-23").withIndex()) {
            val oneOff = ShiftInput(details("${day}T10:00", "${day}T11:00", "oma"))
            schedule.change(FamilyPrincipal("parent", 0), ShiftChange(index.toLong(), oneOff))
        }
        val twoWeeks = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma"),
            weekly = true, intervalWeeks = 2)
        val warning = assertThrows(OverlapConfirmation::class.java) { schedule.change(FamilyPrincipal("parent", 0), ShiftChange(3, twoWeeks)) }
        assertEquals(time("2026-12-15T09:00"), warning.overlaps.single().startsAt)
        assertEquals(4L, schedule.change(FamilyPrincipal("parent", 0), ShiftChange(3, twoWeeks, confirmOverlap = true)))
    }

    @Test
    fun `family and admin sessions have independent permissions and coexist`() {
        admins.setPassword("operator", adminPassword)
        val admin = browser()
        val family = browser()
        val range = "/api/schedule?from=2026-12-01&until=2026-12-21"
        val login = mapOf("username" to "operator", "password" to adminPassword)

        assertEquals(200, admin.get("/api/admin/csrf").statusCode())
        assertEquals(401, browser().get("/api/admin/members").statusCode())
        assertEquals(403, admin.post("/api/admin/login", login, csrf = false).statusCode())
        assertEquals(200, family.post("/api/auth/invite", mapOf("token" to accounts.invite("parent").token)).statusCode())
        assertEquals(401, family.get("/api/admin/members").statusCode())
        assertEquals(401, family.post("/api/admin/members/parent/invitations").statusCode())
        assertEquals(200, admin.post("/api/admin/login", login).statusCode())
        assertEquals(401, admin.get(range).statusCode())
        assertEquals(403, admin.post("/api/admin/members/parent/invitations", csrf = false).statusCode())
        assertEquals(200, admin.post("/api/auth/invite", mapOf("token" to accounts.invite("parent").token)).statusCode())
        assertEquals(200, admin.get(range).statusCode())
        assertEquals(200, admin.get("/api/admin/members").statusCode())
        assertEquals(204, admin.post("/api/admin/logout").statusCode())
        assertEquals(401, admin.get("/api/admin/members").statusCode())
        assertEquals(200, admin.get(range).statusCode())
    }

    @Test
    fun `caregivers can manage only their own vacations and family can read them`() {
        val oma = browser()
        val opa = browser()
        val parent = browser()
        for ((id, client) in listOf("oma" to oma, "opa" to opa, "parent" to parent)) {
            assertEquals(200, client.post("/api/auth/invite", mapOf("token" to accounts.invite(id).token)).statusCode())
        }
        val endpoint = "/api/schedule/vacations"
        val vacation = VacationInput("  Auszeit  ", date("2027-01-10"), date("2027-01-12"))
        val change = VacationChange(revision = 0, vacation = vacation)
        assertEquals(400, oma.post(endpoint, change.copy(vacation = vacation.copy(toDate = date("2027-01-09")))).statusCode())
        assertEquals(403, oma.post(endpoint, change, csrf = false).statusCode())
        assertEquals(403, parent.post(endpoint, change).statusCode())
        assertEquals(200, oma.post(endpoint, change).statusCode())
        val range = "/api/schedule?from=2027-01-12&until=2027-01-13"
        val visible = parent.get(range).json()["vacations"][0]
        assertEquals("Auszeit", visible["title"].stringValue())
        assertEquals("oma", visible["caregiverId"].stringValue())
        assertEquals("2027-01-12", visible["toDate"].stringValue())
        assertEquals(0, parent.get("/api/schedule?from=2027-01-13&until=2027-01-14").json()["vacations"].size())

        val id = UUID.fromString(visible["id"].stringValue())
        val edit = VacationChange(1, vacation.copy(title = "Neue Auszeit"), id)
        assertEquals(403, opa.post(endpoint, edit).statusCode())
        assertEquals(403, opa.post(endpoint, VacationChange(1, id = id)).statusCode())
        assertEquals(200, oma.post(endpoint, edit).statusCode())
        assertEquals("Neue Auszeit", parent.get(range).json()["vacations"][0]["title"].stringValue())
        assertEquals(200, oma.post(endpoint, VacationChange(2, id = id)).statusCode())
        assertEquals(0, parent.get(range).json()["vacations"].size())
    }

    @Test
    fun `vacation conflicts use effective occurrences and confirmation requires the checked revision`() {
        val oma = browser()
        assertEquals(200, oma.post("/api/auth/invite", mapOf("token" to accounts.invite("oma").token)).statusCode())
        val endpoint = "/api/schedule/vacations"
        // Ending exactly at midnight does not conflict with the following day.
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, ShiftInput(details("2027-01-09T20:00", "2027-01-10T00:00", "oma"))))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(1, ShiftInput(details("2027-01-09T22:00", "2027-01-10T01:00", "oma")), confirmOverlap = true))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(2, ShiftInput(details("2026-12-27T09:00", "2026-12-27T11:00", "oma"),
            weekly = true, intervalWeeks = 2)))
        val series = schedule.view(date("2026-12-27"), date("2026-12-28")).occurrences.single()
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(3, shiftId = series.shiftId, slot = date("2027-01-10")))
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(4, ShiftInput(details("2027-01-10T14:00", "2027-01-10T16:00", "oma")),
            series.shiftId, date("2027-01-24")))

        val vacation = VacationInput("Ferien", date("2027-01-10"), date("2027-01-10"))
        val draft = VacationChange(5, vacation)
        val response = oma.post(endpoint, draft)
        assertEquals(409, response.statusCode())
        val warning = response.json()
        assertEquals("vacation-overlap", warning["code"].stringValue())
        assertEquals(listOf(time("2027-01-09T22:00"), time("2027-01-10T14:00")),
            warning["conflicts"].values().map { time(it["startsAt"].stringValue()) })
        assertTrue(schedule.view(date("2027-01-10"), date("2027-01-11")).vacations.isEmpty())

        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(5, ShiftInput(details("2027-01-10T17:00", "2027-01-10T18:00", "oma"))))
        val confirmed = draft.copy(confirmation = warning["confirmation"].stringValue())
        val stale = oma.post(endpoint, confirmed)
        assertEquals(409, stale.statusCode())
        assertEquals("vacation-calendar-changed", stale.json()["code"].stringValue())
        val checkedAgain = oma.post(endpoint, confirmed.copy(revision = 6))
        assertEquals(409, checkedAgain.statusCode())
        assertEquals(3, checkedAgain.json()["conflicts"].size())
        assertEquals(200, oma.post(endpoint, confirmed.copy(revision = 6,
            confirmation = checkedAgain.json()["confirmation"].stringValue())).statusCode())
        val wholeDay = schedule.view(date("2027-01-10"), date("2027-01-11"))
        assertEquals(3, wholeDay.occurrences.size)
        assertEquals(1, wholeDay.vacations.size)
    }

    @Test
    fun `vacation check reaches past the calendar response range`() {
        val oma = browser()
        assertEquals(200, oma.post("/api/auth/invite", mapOf("token" to accounts.invite("oma").token)).statusCode())
        schedule.change(FamilyPrincipal("parent", 0), ShiftChange(0, ShiftInput(details("2027-06-01T09:00", "2027-06-01T11:00", "oma"))))
        val vacation = VacationInput("Ferien", date("2027-01-01"), date("2027-06-01"))
        val response = oma.post("/api/schedule/vacations", VacationChange(1, vacation))
        assertEquals(409, response.statusCode())
        assertEquals(time("2027-06-01T09:00"), time(response.json()["conflicts"][0]["startsAt"].stringValue()))
    }

    @Test
    fun `admin creates QR invitations and replacement leaves existing sessions active until revoked`() {
        admins.setPassword("operator", adminPassword)
        val admin = browser()
        assertEquals(200, admin.post("/api/admin/login", mapOf("username" to "operator", "password" to adminPassword)).statusCode())
        val member = mapOf("id" to "new-carer", "displayName" to "New Carer", "caregiver" to true)
        val created = admin.post("/api/admin/members", member)
        assertEquals(201, created.statusCode())
        assertEquals("no-cache, no-store, max-age=0, must-revalidate", created.headers().firstValue("Cache-Control").orElse(""))
        val rows = created.json()["qrRows"].values().map { it.stringValue() }
        val size = rows.size * 4
        val pixels = IntArray(size * size) { index ->
            if (rows[index / size / 4][index % size / 4] == '1') 0x000000 else 0xffffff
        }
        val qr = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
        assertEquals(created.json()["url"].stringValue(), QRCodeReader().decode(qr).text)
        assertEquals(409, admin.post("/api/admin/members", member).statusCode())

        val first = browser()
        val second = browser()
        fun receive(client: Browser, issuance: JsonNode): Int {
            val value = issuance["url"].stringValue().substringAfter("#invite=")
            return client.post("/api/auth/invite", mapOf("token" to value)).statusCode()
        }
        fun replace() = admin.post("/api/admin/members/new-carer/invitations").json()
        assertEquals(200, receive(first, created.json()))
        val replaced = replace()
        val current = replace()
        assertEquals(401, receive(second, replaced))
        assertEquals(200, receive(second, current))

        val summary = admin.get("/api/admin/members").json()["members"].first { it["id"].stringValue() == "new-carer" }
        assertEquals(2, summary["expiresAt"].size())
        assertTrue(summary["caregiver"].booleanValue())
        assertFalse(summary.has("sessionId"))
        assertEquals(200, first.get("/api/auth/session").statusCode())

        val outstanding = replace()
        assertEquals(204, admin.post("/api/admin/members/new-carer/revoke").statusCode())
        assertEquals(401, receive(browser(), outstanding))
        assertEquals(401, first.get("/api/auth/session").statusCode())
        assertEquals(401, second.get("/api/auth/session").statusCode())
    }

    @Test
    fun `password reset revokes sessions and throttling is independent of username`() {
        admins.setPassword("operator", adminPassword)
        val client = browser()
        fun login(name: String, password: String = adminPassword) =
            client.post("/api/admin/login", mapOf("username" to name, "password" to password)).statusCode()

        assertEquals(200, login("operator"))
        admins.setPassword("operator", "a-different-long-password")
        assertEquals(401, client.get("/api/admin/session").statusCode())
        assertEquals(401, login("operator"))
        repeat(3) { assertEquals(401, login("unknown-$it")) }
        assertEquals(429, login("operator", "a-different-long-password"))
        jdbc.sql("UPDATE admin_login_limit SET window_ends_at = now() - interval '1 second'").update()
        assertEquals(200, login("operator", "a-different-long-password"))
    }

    @Test
    fun `admin sessions enforce both lifetimes and reject oversized login bodies`() {
        admins.setPassword("operator", adminPassword)
        val client = browser()
        val login = mapOf("username" to "operator", "password" to adminPassword)
        assertEquals(413, client.post("/api/admin/login", login + ("padding" to "x".repeat(4_096))).statusCode())
        assertEquals(200, client.post("/api/admin/login", login).statusCode())
        jdbc.sql("UPDATE admin_session SET last_seen_at = now() - interval '31 minutes'").update()
        assertEquals(401, client.get("/api/admin/session").statusCode())
        assertEquals(200, client.post("/api/admin/login", login).statusCode())
        jdbc.sql("UPDATE admin_session SET created_at = now() - interval '9 hours'").update()
        assertEquals(401, client.get("/api/admin/session").statusCode())
    }

    @Test
    fun `calendar history records authorized changes and effective before and after values`() {
        val path = "/api/admin/history"
        val family = browser()
        assertEquals(200, family.post("/api/auth/invite", mapOf("token" to accounts.invite("parent").token)).statusCode())
        assertEquals(401, browser().get(path).statusCode())
        assertEquals(401, family.get(path).statusCode())
        admins.setPassword("operator", adminPassword)
        val admin = browser()
        assertEquals(200, admin.post("/api/admin/login", mapOf("username" to "operator", "password" to adminPassword)).statusCode())
        val date = date("2026-12-01")
        val input = ShiftInput(details("2026-12-01T09:00", "2026-12-01T12:00", "oma").copy(note = "Before"))
        val commands = "/api/schedule/changes"
        assertEquals(200, family.post(commands, ShiftChange(0, input)).statusCode())
        val event = schedule.view(date, date.plusDays(1)).occurrences.single()
        assertEquals(409, family.post(commands, ShiftChange(0, input, event.shiftId, date)).statusCode())
        val unchanged = family.post(commands, ShiftChange(1, input, event.shiftId, date))
        assertEquals(200, unchanged.statusCode())
        assertEquals(1L, unchanged.json()["revision"].longValue())
        assertEquals(200, family.post(commands, ShiftChange(1,
            input.copy(details = input.details.copy(note = "<edited>")), event.shiftId, date)).statusCode())
        assertEquals(200, family.post(commands, ShiftChange(2, shiftId = event.shiftId, slot = date)).statusCode())

        val timeline = admin.get(path).json()["entries"].toList()
        assertEquals(listOf("deleted", "edited", "added"), timeline.map { it["action"].stringValue() })
        assertTrue(timeline.all { it["actorId"].stringValue() == "parent" && it["actorName"].stringValue() == "Parent" })
        val editId = timeline[1]["id"].stringValue()
        val edit = admin.get("$path/$editId").json()["event"]
        assertEquals("Before", edit["before"]["note"].stringValue())
        assertEquals("<edited>", edit["after"]["note"].stringValue())
        val deleted = admin.get("$path/${timeline.first()["id"].stringValue()}").json()["event"]
        assertEquals("<edited>", deleted["before"]["note"].stringValue())
        assertTrue(deleted["after"].isNull)
        assertEquals(401, family.get("$path/$editId").statusCode())
    }

    @Test
    fun `activity accepts optional changing labels per active session and keeps account last seen`() {
        val first = browser()
        val second = browser()
        for (client in listOf(first, second)) {
            assertEquals(200, client.post("/api/auth/invite", mapOf("token" to accounts.invite("parent").token)).statusCode())
        }
        admins.setPassword("operator", adminPassword)
        val admin = browser()
        assertEquals(200, admin.post("/api/admin/login", mapOf("username" to "operator", "password" to adminPassword)).statusCode())
        fun member() = admin.get("/api/admin/members").json()["members"].first { it["id"].stringValue() == "parent" }

        assertTrue(member()["lastSeen"].isNull)
        assertTrue(member()["sessions"].all { it["deviceLabel"].isNull && it["lastSeen"].isNull })
        val path = "/api/auth/activity"
        assertEquals(401, browser().post(path).statusCode())
        assertEquals(403, first.post(path, mapOf("deviceLabel" to "iPhone"), csrf = false).statusCode())
        assertEquals(204, first.post(path, mapOf("deviceLabel" to " iPhone ")).statusCode())
        assertEquals(204, second.post(path, mapOf("deviceLabel" to "Samsung Galaxy S25")).statusCode())
        assertEquals(204, second.post(path).statusCode())
        assertEquals(204, first.post(path, mapOf("deviceLabel" to "x".repeat(90))).statusCode())
        assertEquals(204, first.post(path, mapOf("deviceLabel" to true)).statusCode())
        val initial = member()
        assertEquals(setOf("iPhone", "Samsung Galaxy S25"), initial["sessions"]
            .mapNotNull { it["deviceLabel"]?.takeIf(JsonNode::isString)?.stringValue() }.toSet(), initial.toString())
        val firstSeen = member()["sessions"].first { it["deviceLabel"].stringValue() == "iPhone" }["lastSeen"].stringValue()
        first.get("/api/auth/session")
        assertEquals(firstSeen, member()["sessions"].first { it["deviceLabel"].stringValue() == "iPhone" }["lastSeen"].stringValue())
        assertEquals(204, first.post(path, mapOf("deviceLabel" to "iPhone 14")).statusCode())
        val updated = member()
        assertEquals(setOf("iPhone 14", "Samsung Galaxy S25"), updated["sessions"].toList()
            .map { it["deviceLabel"].stringValue() }.toSet(), updated.toString())
        val lastSeen = updated["lastSeen"].stringValue()
        accounts.revoke("parent")
        assertEquals(401, second.post(path).statusCode())
        assertEquals(0, member()["sessions"].size())
        assertEquals(lastSeen, member()["lastSeen"].stringValue())
        assertEquals(0, jdbc.sql("SELECT count(*) FROM family_session_activity").query(Int::class.javaObjectType).single())
    }

    @Test
    fun `history paginates without repeats when timestamps are the same`() {
        jdbc.sql("""
            INSERT INTO calendar_history (id, changed_at, actor_id, actor_name, event_id, event_type,
                action, scope, event_date, changes)
            SELECT gen_random_uuid(), now(), 'parent', 'Parent', gen_random_uuid(), 'shift', 'added',
                'event', current_date, '{}'::jsonb FROM generate_series(1, 28)
        """).update()
        admins.setPassword("operator", adminPassword)
        val admin = browser()
        assertEquals(200, admin.post("/api/admin/login", mapOf("username" to "operator", "password" to adminPassword)).statusCode())
        val first = admin.get("/api/admin/history").json()
        val second = admin.get("/api/admin/history?before=" + first["next"].stringValue()).json()
        assertEquals(25, first["entries"].size())
        assertEquals(3, second["entries"].size())
        assertTrue(second["next"].isNull)
        assertEquals(28, (first["entries"].toList() + second["entries"].toList()).map { it["id"].stringValue() }.toSet().size)
    }

    private val adminPassword = "test-password-long-enough"

    private fun browser(): Browser = Browser(HttpClient.newBuilder().cookieHandler(CookieManager()).build())

    private inner class Browser(private val client: HttpClient) {
        fun get(path: String): HttpResponse<String> =
            client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString())

        fun post(path: String, body: Any = emptyMap<String, String>(), csrf: Boolean = true): HttpResponse<String> {
            val builder = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            if (csrf) {
                val token = get(if (path.startsWith("/api/admin/")) "/api/admin/csrf" else "/api/auth/csrf").json()
                builder.header(token["header"].stringValue(), token["token"].stringValue())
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
