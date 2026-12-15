package ch.miakalender

import org.flywaydb.core.Flyway
import org.postgresql.PGConnection
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.sql.DriverManager
import javax.sql.DataSource

private val restoreTables = listOf("family_member", "care_shift", "shift_exception",
    "caregiver_vacation", "reminder_preference", "calendar_history")

@Component
internal class BackupRestore(
    private val postgres: BackupPostgres,
    private val files: BackupFiles,
    private val lock: BackupLock,
    private val jdbc: JdbcClient,
    private val dataSource: DataSource,
    private val tx: TransactionTemplate,
    @Value("\${MIA_RESTORE_MODE:false}") private val restoreMode: Boolean,
    @Value("\${MIA_RESTORE_PASSWORD:}") private val stagePassword: String,
    @Value("\${MIA_RESTORE_URL:jdbc:postgresql://backup-restore:5432/mia_restore}") private val stageUrl: String,
) {
    val enabled: Boolean get() = restoreMode && stagePassword.isNotBlank() && files.enabled
    private val stageUser = "mia_restore"

    fun restore(input: InputStream) {
        if (!enabled) throw BackupFailure("restore_disabled")
        lock.exclusive {
            ensureEmpty()
            val dump = files.open(input, postgres.schemaVersion())
            try {
                restoreVerified(dump)
            } finally {
                dump.fill(0)
            }
        } ?: throw BackupFailure("restore_busy")
    }

    private fun restoreVerified(dump: ByteArray) {
        Flyway.configure().dataSource(stageUrl, stageUser, stagePassword).load().migrate()
        DriverManager.getConnection(stageUrl, stageUser, stagePassword).use { stage ->
            fun clearStage() = stage.createStatement().use {
                it.execute("TRUNCATE " + restoreTables.joinToString() + " CASCADE")
            }
            clearStage()
            try {
                for (table in restoreTables) {
                    val args = listOf("pg_restore", "--data-only", "--no-owner", "--no-privileges",
                        "--no-password", "--single-transaction", "--strict-names", "--schema=public", "--table=$table")
                    postgres.postgres(args, stageUrl, stageUser, stagePassword, "restore_invalid", dump)
                }
                validateStage(stage)
                tx.executeWithoutResult {
                    jdbc.sql("SET LOCAL lock_timeout = '5s'").update()
                    jdbc.sql("SELECT revision FROM schedule_revision WHERE id = 1 FOR UPDATE").query(Long::class.java).single()
                    jdbc.sql("LOCK TABLE ${restoreTables.joinToString()} IN SHARE ROW EXCLUSIVE MODE").update()
                    ensureEmpty()
                    val destination = DataSourceUtils.getConnection(dataSource)
                    try {
                        val copyIn = destination.unwrap(PGConnection::class.java).copyAPI
                        val copyOut = stage.unwrap(PGConnection::class.java).copyAPI
                        for (table in restoreTables) {
                            val rows = BoundedRows()
                            copyOut.copyOut("COPY public.$table TO STDOUT", rows)
                            copyIn.copyIn("COPY public.$table FROM STDIN", rows.input())
                        }
                        jdbc.sql("UPDATE schedule_revision SET revision = revision + 1 WHERE id = 1").update()
                    } finally {
                        DataSourceUtils.releaseConnection(destination, dataSource)
                    }
                }
            } finally {
                // A failed cleanup must not turn an already committed recovery into a failed response.
                // Every restore also clears the scratch tables before staging.
                runCatching { clearStage() }
            }
        }
    }

    private fun ensureEmpty() {
        if (restoreTables.any { jdbc.sql("SELECT EXISTS(SELECT 1 FROM public.$it)").query(Boolean::class.java).single() }) {
            throw BackupFailure("destination_has_data")
        }
    }

    private fun validateStage(stage: java.sql.Connection) {
        val invalidCaregivers = """
            SELECT EXISTS(
                SELECT 1 FROM (
                    SELECT unnest(caregivers) AS id FROM care_shift
                    UNION ALL SELECT unnest(caregivers) FROM shift_exception
                    UNION ALL SELECT caregiver_id FROM caregiver_vacation
                ) AS assigned LEFT JOIN family_member ON family_member.id = assigned.id
                WHERE family_member.id IS NULL
            )
        """
        stage.createStatement().use { statement ->
            statement.executeQuery(invalidCaregivers).use { rows ->
                if (!rows.next() || rows.getBoolean(1)) throw BackupFailure("restore_invalid")
            }
        }
    }
}

private class BoundedRows : ByteArrayOutputStream() {
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length > MAX_BACKUP_BYTES * 3 - count) throw BackupFailure("restore_too_large")
        super.write(bytes, offset, length)
    }

    fun input() = ByteArrayInputStream(buf, 0, count)
}
