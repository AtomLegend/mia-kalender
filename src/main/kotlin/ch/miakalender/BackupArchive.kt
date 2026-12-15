package ch.miakalender

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.time.LocalDate
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val MAX_BACKUP_BYTES = 24 * 1024 * 1024
private const val SIGNATURE_BYTES = 64
private const val NONCE_BYTES = 12
private val FORMAT = byteArrayOf(77, 73, 65, 66, 1) // MIAB, format version 1
private val pgFormat = "PGDMP".toByteArray()

internal class BackupFailure(val code: String) : RuntimeException(code)

internal class BackupArchive(secret: String, private val random: SecureRandom = SecureRandom()) {
    private val parts = secret.split('.')
    private val decoder = Base64.getUrlDecoder()
    private val keys = KeyFactory.getInstance("Ed25519")
    private val encryptionKey = SecretKeySpec(decoder.decode(parts[0]).also { require(it.size == 32) }, "AES")
    private val signingKey = keys.generatePrivate(PKCS8EncodedKeySpec(decoder.decode(parts[1])))
    private val verifyKey = keys.generatePublic(X509EncodedKeySpec(decoder.decode(parts[2])))

    init {
        require(parts.size == 3)
        val proof = sign(FORMAT)
        require(verify(FORMAT, FORMAT.size, proof))
    }

    fun write(dump: Path, output: Path, date: LocalDate, schemaVersion: Int) {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(FORMAT.size + NONCE_BYTES + 12)
            .put(FORMAT).put(nonce).putLong(date.toEpochDay()).putInt(schemaVersion).array()
        val raw = Files.newInputStream(dump).use { it.readNBytes(MAX_BACKUP_BYTES + 1) }
        try {
            if (raw.size > MAX_BACKUP_BYTES - header.size - SIGNATURE_BYTES - 16) {
                throw BackupFailure("archive_too_large")
            }
            if (!raw.copyOf(pgFormat.size).contentEquals(pgFormat)) throw BackupFailure("dump_failed")
            val ciphertext = cipher(Cipher.ENCRYPT_MODE, nonce, header).doFinal(raw)
            val signed = header + ciphertext
            Files.newOutputStream(output).use {
                it.write(signed)
                it.write(sign(signed))
            }
        } finally {
            raw.fill(0)
        }
    }

    fun read(input: InputStream, schemaVersion: Int? = null, expectedDate: LocalDate? = null): ByteArray {
        val contents = input.readNBytes(MAX_BACKUP_BYTES + 1)
        val headerSize = FORMAT.size + NONCE_BYTES + 12
        if (contents.size > MAX_BACKUP_BYTES || contents.size <= headerSize + SIGNATURE_BYTES + 16 ||
            !contents.copyOfRange(0, FORMAT.size).contentEquals(FORMAT)
        ) throw BackupFailure("invalid_archive")
        val signedLength = contents.size - SIGNATURE_BYTES
        if (!verify(contents, signedLength, contents.copyOfRange(signedLength, contents.size))) {
            throw BackupFailure("invalid_archive")
        }
        val header = ByteBuffer.wrap(contents, FORMAT.size + NONCE_BYTES, 12)
        val archiveDate = header.long
        if (expectedDate != null && archiveDate != expectedDate.toEpochDay()) throw BackupFailure("invalid_archive")
        if (schemaVersion != null && header.int != schemaVersion) throw BackupFailure("incompatible_archive")
        val nonce = contents.copyOfRange(FORMAT.size, FORMAT.size + NONCE_BYTES)
        val dump = try {
            cipher(Cipher.DECRYPT_MODE, nonce, contents.copyOf(headerSize))
                .doFinal(contents, headerSize, signedLength - headerSize)
        } catch (_: java.security.GeneralSecurityException) {
            throw BackupFailure("invalid_archive")
        }
        if (!dump.copyOf(pgFormat.size).contentEquals(pgFormat)) {
            dump.fill(0)
            throw BackupFailure("invalid_archive")
        }
        return dump
    }

    private fun sign(data: ByteArray): ByteArray = Signature.getInstance("Ed25519").run {
        initSign(signingKey)
        update(data)
        sign()
    }

    private fun verify(data: ByteArray, length: Int, signature: ByteArray): Boolean = try {
        Signature.getInstance("Ed25519").run {
            initVerify(verifyKey)
            update(data, 0, length)
            verify(signature)
        }
    } catch (_: java.security.SignatureException) {
        false
    }

    private fun cipher(mode: Int, nonce: ByteArray, header: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, encryptionKey, GCMParameterSpec(128, nonce))
        updateAAD(header)
    }
}

internal fun generateBackupKey(): String {
    val encoder = Base64.getUrlEncoder().withoutPadding()
    val pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    val encryption = ByteArray(32).also(SecureRandom()::nextBytes)
    return listOf(encryption, pair.private.encoded, pair.public.encoded).joinToString(".", transform = encoder::encodeToString)
}

internal fun backupCommand(args: List<String>) {
    if (args == listOf("generate-key")) {
        println(generateBackupKey())
        return
    }
    require(args.size == 3 && args[0] == "extract") { "Usage: backup generate-key | backup extract ARCHIVE DUMP" }
    val key = requireNotNull(System.getenv("MIA_BACKUP_KEY")) { "Set MIA_BACKUP_KEY to the recovery key bundle." }
    val dump = Files.newInputStream(Path.of(args[1])).use { BackupArchive(key).read(it) }
    try {
        val output = Files.createFile(Path.of(args[2]), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
            java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
        ))
        Files.write(output, dump)
    } finally {
        dump.fill(0)
    }
}
