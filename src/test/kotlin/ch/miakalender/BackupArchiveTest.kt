package ch.miakalender

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

class BackupArchiveTest {
    @TempDir
    lateinit var folder: Path

    @Test
    fun `encrypts and authenticates the dump and binds the schema version`() {
        val key = generateBackupKey()
        val archive = BackupArchive(key)
        val date = LocalDate.of(2026, 12, 15)
        val dump = "PGDMP disposable test fixture".toByteArray()
        val original = Files.write(folder.resolve("dump"), dump)
        val encrypted = folder.resolve("backup.miab")
        archive.write(original, encrypted, date, 6)
        val contents = Files.readAllBytes(encrypted)
        assertFalse(contents.toString(Charsets.UTF_8).contains("disposable test fixture"))
        assertArrayEquals(dump, BackupArchive(key).read(contents.inputStream(), 6))
        assertEquals("incompatible_archive", assertThrows(BackupFailure::class.java) {
            archive.read(contents.inputStream(), 5)
        }.code)
        assertEquals("invalid_archive", assertThrows(BackupFailure::class.java) {
            BackupArchive(generateBackupKey()).read(contents.inputStream(), 6)
        }.code)
        contents[35] = (contents[35].toInt() xor 1).toByte()
        assertEquals("invalid_archive", assertThrows(BackupFailure::class.java) {
            archive.read(contents.inputStream(), 6)
        }.code)
    }

    @Test
    fun `retention keeps seven Swiss calendar dates and deletes only daily archives`() {
        val files = BackupFiles(generateBackupKey(), folder)
        val date = LocalDate.of(2026, 12, 15)
        (0L..9L).forEach { Files.createFile(files.file(date.minusDays(it))) }
        val deploymentSnapshot = Files.createFile(folder.resolve("deploy.dump"))
        val corruptName = Files.createFile(folder.resolve("mia-2026-02-31.miab"))
        assertEquals(3, files.prune(date))
        assertEquals((0L..6L).map(date::minusDays), files.list())
        assertTrue(Files.isRegularFile(deploymentSnapshot))
        assertTrue(Files.isRegularFile(corruptName))
    }
}
