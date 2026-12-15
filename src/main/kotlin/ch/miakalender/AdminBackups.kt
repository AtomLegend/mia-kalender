package ch.miakalender

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.core.io.FileSystemResource
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.time.LocalDate

@RestController
@RequestMapping("/api/admin/backups")
@ConditionalOnWebApplication
internal class AdminBackups(
    private val backups: BackupFiles,
    private val restore: BackupRestore,
    private val admin: AdminAccounts,
) {
    private val log = org.slf4j.LoggerFactory.getLogger(javaClass)

    @GetMapping
    fun list() = mapOf("dates" to backups.list(), "restoreEnabled" to restore.enabled)

    @GetMapping("/{date}")
    fun download(@PathVariable date: LocalDate): ResponseEntity<FileSystemResource> {
        val file = backups.file(date)
        if (!backups.enabled || !Files.isRegularFile(file, NOFOLLOW_LINKS)) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND)
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"mia-$date.miab\"")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(FileSystemResource(file))
    }

    @PostMapping("/import", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun importBackup(
        request: HttpServletRequest,
        auth: Authentication,
        @RequestParam file: MultipartFile,
        @RequestParam password: String,
        @RequestParam confirmed: Boolean,
    ) {
        if (!restore.enabled) throw ResponseStatusException(HttpStatus.NOT_FOUND)
        if (!confirmed || file.isEmpty) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if (file.size > MAX_BACKUP_BYTES) throw ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE)
        admin.confirmPassword(auth.name, password, request.remoteAddr)
        try {
            file.inputStream.use(restore::restore)
        } catch (error: BackupFailure) {
            val status = when (error.code) {
                "destination_has_data", "restore_busy" -> HttpStatus.CONFLICT
                "restore_too_large" -> HttpStatus.CONTENT_TOO_LARGE
                else -> HttpStatus.UNPROCESSABLE_CONTENT
            }
            throw ResponseStatusException(status, error.code)
        } catch (error: Exception) {
            val databaseError = generateSequence(error as Throwable) { it.cause }
                .filterIsInstance<java.sql.SQLException>().firstOrNull()
            log.warn("Database restore failed (type={}, SQL state={})", error.javaClass.simpleName, databaseError?.sqlState)
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Recovery database unavailable.")
        }
    }
}
