package ch.miakalender

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

class BackupMailTest {
    @TempDir
    lateinit var folder: Path

    @Test
    fun `weekly retries keep the same delivery key and terminal rejections are reported`() {
        val mail = BackupMail(JsonMapper.builder().build(), "dummy", "sender@example.com", "owner@example.com", 100)
        val date = LocalDate.of(2026, 12, 20)
        val archive = Files.write(folder.resolve("mia-$date.miab"), byteArrayOf(1, 2, 3))
        val keys = mutableListOf<String>()
        val error = assertThrows(BackupFailure::class.java) {
            mail.send(date, archive) {
                keys.add(it.headers().firstValue("Idempotency-Key").orElseThrow())
                503
            }
        }
        assertEquals("mail_unavailable", error.code)
        mail.send(date, archive) {
            keys.add(it.headers().firstValue("Idempotency-Key").orElseThrow())
            200
        }
        assertEquals(listOf("mia-kalender-backup/$date", "mia-kalender-backup/$date"), keys)
        assertEquals("mail_rejected", assertThrows(BackupFailure::class.java) {
            mail.send(date, archive) { 400 }
        }.code)
    }

    @Test
    fun `an oversized backup is rejected before contacting the sender`() {
        val mail = BackupMail(JsonMapper.builder().build(), "dummy", "sender@example.com", "owner@example.com", 1)
        val archive = Files.write(folder.resolve("backup.miab"), ByteArray(2))
        val error = assertThrows(BackupFailure::class.java) {
            mail.send(LocalDate.of(2026, 12, 20), archive) { error("Unexpected mail request") }
        }
        assertEquals("attachment_too_large", error.code)
    }
}
