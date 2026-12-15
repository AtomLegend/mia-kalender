package ch.miakalender

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDate
import java.util.Base64

@Component
internal class BackupMail(
    private val mapper: JsonMapper,
    @Value("\${MIA_BACKUP_MAIL_TOKEN:}") private val token: String,
    @Value("\${MIA_BACKUP_MAIL_FROM:}") private val from: String,
    @Value("\${MIA_BACKUP_MAIL_TO:}") private val to: String,
    @Value("\${MIA_BACKUP_MAIL_MAX_BYTES:15728640}") private val sizeLimit: Int,
) {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NEVER).build()

    fun send(date: LocalDate, archive: Path, exchange: (HttpRequest) -> Int = ::deliver) {
        if (token.isBlank() || from.isBlank() || to.isBlank()) throw BackupFailure("mail_unconfigured")
        if (Files.size(archive) > sizeLimit.coerceIn(1, MAX_BACKUP_BYTES)) {
            throw BackupFailure("attachment_too_large")
        }
        val payload = mapOf(
            "from" to from,
            "to" to listOf(to),
            "subject" to "Mia Kalender backup $date",
            "text" to "Encrypted Mia Kalender backup for $date. Use the recovery key you stored separately.",
            "attachments" to listOf(mapOf(
                "filename" to archive.fileName.toString(),
                "content" to Base64.getEncoder().encodeToString(Files.readAllBytes(archive)),
            )),
        )
        val request = HttpRequest.newBuilder(URI.create("https://api.resend.com/emails"))
            .timeout(Duration.ofSeconds(35))
            .header("Authorization", "Bearer $token")
            .header("Idempotency-Key", "mia-kalender-backup/$date")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(payload))).build()
        val status = exchange(request)
        when {
            status in 200..299 -> return
            status == 408 || status == 409 || status == 429 || status >= 500 -> throw BackupFailure("mail_unavailable")
            else -> throw BackupFailure("mail_rejected")
        }
    }

    private fun deliver(request: HttpRequest): Int = try {
        client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
    } catch (_: java.io.IOException) {
        throw BackupFailure("mail_unavailable")
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        throw BackupFailure("mail_unavailable")
    }
}
