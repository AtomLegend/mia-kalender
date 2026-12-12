package ch.miakalender

import nl.martijndwars.webpush.AbstractPushService
import nl.martijndwars.webpush.Encoding
import nl.martijndwars.webpush.Notification
import nl.martijndwars.webpush.Utils
import org.bouncycastle.jce.ECNamedCurveTable
import org.bouncycastle.jce.interfaces.ECPrivateKey
import org.bouncycastle.jce.interfaces.ECPublicKey
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.Security
import java.time.Duration
import java.util.Base64

private val base64 = Base64.getUrlEncoder().withoutPadding()
private val base64Decoder = Base64.getUrlDecoder()

internal fun pushEndpoint(value: String): URI? {
    if (value.length !in 1..2048) return null
    val uri = runCatching { URI.create(value) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.port != -1 || uri.rawUserInfo != null ||
        uri.rawQuery != null || uri.rawFragment != null ||
        !Regex("/[A-Za-z0-9_:/=~.-]+").matches(uri.rawPath.orEmpty()) ||
        "//" in uri.rawPath || uri.rawPath.split('/').any { it == "." || it == ".." }
    ) return null
    return when {
        uri.host == "fcm.googleapis.com" && uri.rawPath.startsWith("/fcm/send/") &&
            uri.rawPath.length > "/fcm/send/".length -> uri
        uri.host == "web.push.apple.com" || uri.host?.endsWith(".web.push.apple.com") == true -> uri
        else -> null
    }
}

internal data class PushDevice(val endpoint: String, val memberId: String, val publicKey: String, val auth: String)

@Service
class PushTransport(private val jdbc: JdbcClient, private val links: InvitationLinks) {
    private data class Keys(val publicKey: String, val privateKey: String)
    private class RequestBuilder(keys: Keys, subject: String) :
        AbstractPushService<RequestBuilder>(keys.publicKey, keys.privateKey, subject) {
        fun build(notification: Notification) = prepareRequest(notification, Encoding.AES128GCM)
    }

    private val client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(4))
        .build()

    init {
        if (Security.getProvider("BC") == null) Security.addProvider(BouncyCastleProvider())
    }

    private val keys: Keys by lazy {
        fun read() = jdbc.sql("SELECT public_key, private_key FROM push_key_pair WHERE id = 1")
            .query { row, _ -> Keys(row.getString(1), row.getString(2)) }.optional().orElse(null)
        read() ?: run {
            val pair = KeyPairGenerator.getInstance("ECDH", "BC").apply {
                initialize(ECNamedCurveTable.getParameterSpec("prime256v1"))
            }.generateKeyPair()
            jdbc.sql("INSERT INTO push_key_pair VALUES (1, :public, :private) ON CONFLICT DO NOTHING")
                .param("public", base64.encodeToString(Utils.encode(pair.public as ECPublicKey)))
                .param("private", base64.encodeToString(Utils.encode(pair.private as ECPrivateKey)))
                .update()
            checkNotNull(read())
        }
    }

    fun publicKey(): String = keys.publicKey

    internal fun validKeys(publicKey: String, auth: String): Boolean {
        if (publicKey.length !in 87..88 || auth.length !in 22..24) return false
        return try {
            val point = base64Decoder.decode(publicKey)
            point.size == 65 && point[0] == 4.toByte() &&
                base64Decoder.decode(auth).size == 16 &&
                Utils.loadPublicKey(point) is ECPublicKey
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    internal fun send(device: PushDevice, kind: String, tag: String, ttl: Int): Int {
        val request = requestFor(device, kind, tag, ttl) ?: return 410
        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    internal fun requestFor(device: PushDevice, kind: String, tag: String, ttl: Int): HttpRequest? {
        val endpoint = pushEndpoint(device.endpoint) ?: return null
        val origin = links.origin()
        val notification = Notification.builder()
            .endpoint(endpoint.toASCIIString())
            .userPublicKey(device.publicKey)
            .userAuth(device.auth)
            .payload("""{"kind":"$kind","tag":"$tag"}""")
            .ttl(ttl)
            .topic(tag)
            .build()
        val encrypted = RequestBuilder(keys, origin.toString().trimEnd('/')).build(notification)
        val destination = URI.create(encrypted.url)
        check(destination.host == endpoint.host && destination.scheme == "https" && destination.port == -1)
        val request = HttpRequest.newBuilder(destination).timeout(Duration.ofSeconds(6))
            .POST(HttpRequest.BodyPublishers.ofByteArray(encrypted.body))
        encrypted.headers.forEach { (name, value) -> request.header(name, value) }
        return request.build()
    }
}
