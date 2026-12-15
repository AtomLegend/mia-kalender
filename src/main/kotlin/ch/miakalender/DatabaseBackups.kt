package ch.miakalender

import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters.previousOrSame
import java.time.temporal.TemporalAdjusters.nextOrSame
import java.util.concurrent.atomic.AtomicLong
import javax.sql.DataSource

internal val backupZone: ZoneId = ZoneId.of("Europe/Zurich")
private val archiveName = Regex("""mia-(\d{4}-\d{2}-\d{2})\.miab""")

@Component
internal class BackupFiles(
    @Value("\${MIA_BACKUP_KEY:}") private val key: String,
    @Value("\${MIA_BACKUP_DIRECTORY:/var/lib/mia-backups}") private val directory: Path,
) {
    val enabled: Boolean get() = key.isNotBlank()
    private val archive by lazy {
        try {
            BackupArchive(key)
        } catch (_: Exception) {
            throw BackupFailure("invalid_key")
        }
    }

    fun file(date: LocalDate): Path = directory.resolve("mia-$date.miab")

    fun list(): List<LocalDate> {
        if (!enabled || !Files.isDirectory(directory)) return emptyList()
        return Files.list(directory).use { entries ->
            entries.iterator().asSequence()
                .filter { Files.isRegularFile(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) }
                .mapNotNull { dateOrNull(archiveName.matchEntire(it.fileName.toString())?.groupValues?.get(1)) }
                .sortedDescending().toList()
        }
    }

    private fun dateOrNull(value: String?): LocalDate? =
        try { value?.let(LocalDate::parse) } catch (_: java.time.DateTimeException) { null }

    fun create(date: LocalDate, postgres: BackupPostgres): Boolean {
        Files.createDirectories(directory)
        if (Files.exists(file(date), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            validate(date)
            return false
        }
        val dump = Files.createTempFile("mia-dump-", ".part")
        try {
            val encrypted = Files.createTempFile(directory, ".mia-", ".part")
            try {
                postgres.dump(dump)
                archive.write(dump, encrypted, date, postgres.schemaVersion())
                java.nio.channels.FileChannel.open(encrypted, java.nio.file.StandardOpenOption.WRITE).use {
                    it.force(true)
                }
                Files.move(encrypted, file(date), ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(encrypted)
            }
        } finally {
            Files.deleteIfExists(dump)
        }
        return true
    }

    fun prune(date: LocalDate): Int =
        list().filter { it < date.minusDays(6) }.count { Files.deleteIfExists(file(it)) }

    fun open(input: InputStream, schemaVersion: Int): ByteArray = archive.read(input, schemaVersion)

    fun validate(date: LocalDate) {
        Files.newInputStream(file(date), java.nio.file.LinkOption.NOFOLLOW_LINKS).use {
            archive.read(it, expectedDate = date).fill(0)
        }
    }
}

@Component
internal class BackupLock(private val dataSource: DataSource) {
    fun <T> exclusive(action: () -> T): T? = dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            val acquired = statement.executeQuery("SELECT pg_try_advisory_lock(54492618073)").use {
                it.next() && it.getBoolean(1)
            }
            if (!acquired) return null
            try {
                action()
            } finally {
                try {
                    statement.execute("SELECT pg_advisory_unlock(54492618073)")
                } catch (error: java.sql.SQLException) {
                    runCatching { connection.abort(Runnable::run) }
                    throw error
                }
            }
        }
    }
}

@Component
@ConditionalOnWebApplication
internal class DatabaseBackups(
    private val clock: Clock,
    private val jdbc: JdbcClient,
    private val files: BackupFiles,
    private val postgres: BackupPostgres,
    private val mail: BackupMail,
    private val lock: BackupLock,
    registry: MeterRegistry,
    @Value("\${MIA_RESTORE_MODE:false}") private val restoreMode: Boolean,
    @Value("\${MIA_BACKUP_TIME:03:00}") private val startTime: LocalTime,
    @Value("\${MIA_BACKUP_EVENTS:/var/log/mia-backup}") private val events: Path,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val successEpoch = AtomicLong()
    private val expectedEpoch = AtomicLong()
    private val active = AtomicLong()
    private val backupFailure = AtomicLong()
    private val mailFailure = AtomicLong()
    private val mailExpectedEpoch = AtomicLong()
    private val mailSuccessEpoch = AtomicLong()

    init {
        registry.gauge("mia.backup.enabled", active)
        registry.gauge("mia.backup.last.success.epoch", successEpoch)
        registry.gauge("mia.backup.expected.epoch", expectedEpoch)
        registry.gauge("mia.backup.failed", backupFailure)
        registry.gauge("mia.backup.mail.failed", mailFailure)
        registry.gauge("mia.backup.mail.expected.epoch", mailExpectedEpoch)
        registry.gauge("mia.backup.mail.last.success.epoch", mailSuccessEpoch)
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 5_000)
    fun tick() {
        if (!files.enabled || restoreMode) return
        val now = clock.instant().atZone(backupZone)
        val today = now.toLocalDate()
        val due = if (now.isBefore(today.atTime(startTime).atZone(backupZone))) today.minusDays(1) else today
        active.set(1)
        try {
            lock.exclusive {
                jdbc.sql("INSERT INTO backup_activation VALUES (1, :today) ON CONFLICT DO NOTHING")
                    .param("today", today).update()
                val activation = jdbc.sql("SELECT started_on FROM backup_activation WHERE id = 1")
                    .query(LocalDate::class.java).single()
                val expected = maxOf(due, activation)
                val sunday = maxOf(due.with(previousOrSame(DayOfWeek.SUNDAY)), activation.with(nextOrSame(DayOfWeek.SUNDAY)))
                expectedEpoch.set(expected.atTime(startTime).atZone(backupZone).toEpochSecond())
                mailExpectedEpoch.set(sunday.atTime(startTime).atZone(backupZone).toEpochSecond())
                // Catch up the current Swiss date, while allowing a Sunday delivery retry on Monday morning.
                if (due == today) runJob("backup", due) {
                    val created = files.create(due, postgres)
                    if (created) event("backup", due, "archive_created", "success", 0, 1, "none")
                    try {
                        val deleted = files.prune(due)
                        event("backup", due, "pruned", "success", 0, deleted, "none")
                    } catch (_: java.io.IOException) {
                        throw BackupFailure("retention_failed")
                    }
                }
                val mailWindowEnd = sunday.atTime(startTime).atZone(backupZone).toInstant().plus(Duration.ofHours(23))
                if (sunday <= due && clock.instant() < mailWindowEnd &&
                    Files.isRegularFile(files.file(sunday), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                ) {
                    runJob("mail", sunday) {
                        files.validate(sunday)
                        mail.send(sunday, files.file(sunday))
                        event("mail", sunday, "accepted", "success", 0, 1, "none")
                    }
                }
            }
            refreshMetrics()
        } catch (_: Exception) {
            log.warn("Database backup scheduler could not read or update job state")
            backupFailure.set(1)
        }
    }

    private fun runJob(kind: String, date: LocalDate, action: () -> Unit) {
        val now = now()
        val claim = jdbc.sql("""
            INSERT INTO backup_job VALUES (:kind, :date, :now, :now, :now, 1, 'running')
            ON CONFLICT (kind, scheduled_date) DO UPDATE SET
                last_started_at = :now, attempts = backup_job.attempts + 1, status = 'running'
            WHERE backup_job.status IN ('retry', 'running') AND backup_job.next_attempt_at <= :now
            RETURNING attempts
        """).param("kind", kind).param("date", date).param("now", now)
            .query(Int::class.java).optional().orElse(null) ?: return

        val start = System.nanoTime()
        event(kind, date, "started", "running", 0, claim, "none")
        val code = try {
            action()
            null
        } catch (error: BackupFailure) {
            error.code
        } catch (_: Exception) {
            "operation_failed"
        }
        val status = when {
            code == null -> "success"
            claim >= 3 || code in setOf("mail_rejected", "mail_unconfigured", "attachment_too_large") -> "failed"
            else -> "retry"
        }
        jdbc.sql("""
            UPDATE backup_job SET status = :status, next_attempt_at = :next
            WHERE kind = :kind AND scheduled_date = :date
        """).param("status", status).param("next", now().plusMinutes(15))
            .param("kind", kind).param("date", date).update()
        val elapsed = Duration.ofNanos(System.nanoTime() - start).toMillis()
        event(kind, date, "finished", status, elapsed, 0, code ?: "none")
    }

    private fun refreshMetrics() {
        for ((kind, result) in listOf("backup" to (successEpoch to backupFailure), "mail" to (mailSuccessEpoch to mailFailure))) {
            val (success, failure) = result
            val rows = jdbc.sql("""
                SELECT status
                FROM backup_job WHERE kind = :kind ORDER BY scheduled_date DESC LIMIT 1
            """).param("kind", kind).query { row, _ -> row.getString("status") }.optional()
            failure.set(if (rows.orElse("success") in setOf("retry", "failed")) 1 else 0)
            success.set(jdbc.sql("""
                SELECT coalesce(max(EXTRACT(EPOCH FROM last_started_at)::bigint), 0)
                FROM backup_job WHERE kind = :kind AND status = 'success'
            """).param("kind", kind).query(Long::class.java).single())
        }
    }

    private fun event(kind: String, date: LocalDate, action: String, status: String, ms: Long, count: Int, code: String) {
        try {
            Files.createDirectories(events)
            val line = "time=${clock.instant()} job=$kind date=$date action=$action status=$status duration_ms=$ms count=$count code=$code\n"
            val eventFile = events.resolve("backup.log")
            if (Files.exists(eventFile) && Files.size(eventFile) > 1024 * 1024) {
                Files.move(eventFile, events.resolve("backup.previous.log"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            Files.writeString(eventFile, line, CREATE, APPEND)
        } catch (_: java.io.IOException) {
            log.warn("Database backup job could not write its monitoring event")
        }
    }

    private fun now() = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)
}
