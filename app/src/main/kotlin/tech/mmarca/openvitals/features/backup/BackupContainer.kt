package tech.mmarca.openvitals.features.backup

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import tech.mmarca.openvitals.features.devicesync.protocol.SyncBatch
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem

/**
 * The backup file: one password-encrypted container, written and read as a stream.
 *
 * ```
 * "OVBK" | u8 container version | u16 header length | header (JSON, in the clear)
 * then chunks, each: u8 kind | u32 length | AES-256-GCM ciphertext
 * ```
 *
 * The header names how the key is made (PBKDF2-HMAC-SHA256, its salt and rounds) and the nonce
 * prefix. Nothing else is in the clear: what the backup holds is in the first chunk, the manifest.
 * Record chunks are the batches phone sync sends ([SyncBatch]), so a backup and a sync carry a
 * record the same way. The last chunk closes the file with its totals.
 *
 * Each chunk's nonce is the prefix, the chunk's place in the file and its kind, and every chunk
 * is bound to the header. So a chunk that was changed, moved, dropped or cut off the end does not
 * open, and a wrong password fails at the first chunk, before anything is read.
 */
object BackupFormat {
    /** The container layout above. A file with a later one is refused whole. */
    const val ContainerVersion = 1

    /** What the chunks hold. A later one may add fields; this reader skips what it does not know. */
    const val ContentVersion = 1

    const val FileExtension = "ovbk"
    const val MimeType = "application/octet-stream"

    /** OWASP's floor for PBKDF2-HMAC-SHA256. About a second on a phone. */
    const val DefaultKdfRounds = 600_000

    /** Above this a file is not asking for a key, it is asking for the battery. */
    const val MaxKdfRounds = 10_000_000

    const val MinPasswordLength = 8

    internal val Magic = byteArrayOf('O'.code.toByte(), 'V'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
    internal const val MaxHeaderBytes = 4 * 1024

    /** A batch is capped at 256 KB of payload before base64 and gzip; this leaves room. */
    internal const val MaxChunkBytes = 16 * 1024 * 1024
    internal const val SaltBytes = 16
    internal const val NoncePrefixBytes = 7
    internal const val TagBits = 128
    internal const val Kdf = "pbkdf2-hmac-sha256"
    internal const val ChunkCipher = "aes-256-gcm"

    internal const val KindManifest = 1
    internal const val KindBatch = 2
    internal const val KindEnd = 3
}

/** Why a file could not be read. The screen has one sentence for each. */
enum class BackupFailure {
    /** Not an OpenVitals backup at all. */
    NOT_A_BACKUP,

    /** Written by a later version of the app, in a layout this one does not know. */
    NEWER_VERSION,

    /** The first chunk did not open: a wrong password, or a file changed at its start. */
    WRONG_PASSWORD,

    /** The password opened it, and a later part is changed, missing or cut short. */
    DAMAGED,
}

class BackupFormatException(val failure: BackupFailure, cause: Throwable? = null) : Exception(failure.name, cause)

/** What a backup says about itself. Inside the encryption: nothing here is readable without the password. */
data class BackupManifest(
    val contentVersion: Int = BackupFormat.ContentVersion,
    val createdAtMillis: Long,
    val appVersionName: String,
    val appVersionCode: Long,
    /** The record types the user chose to put in. A type may still hold no records. */
    val recordTypes: List<String>,
) {
    internal fun toJson(): JsonObject = buildJsonObject {
        put("content", contentVersion)
        put("createdAt", createdAtMillis)
        put("appVersion", appVersionName)
        put("appVersionCode", appVersionCode)
        putJsonArray("types") { recordTypes.forEach { add(it) } }
    }

    internal companion object {
        fun fromJson(json: JsonObject) = BackupManifest(
            contentVersion = json.getValue("content").jsonPrimitive.intOrNull ?: throw IllegalArgumentException("content"),
            createdAtMillis = json.getValue("createdAt").jsonPrimitive.long,
            appVersionName = json.getValue("appVersion").jsonPrimitive.content,
            appVersionCode = json.getValue("appVersionCode").jsonPrimitive.long,
            recordTypes = json.getValue("types").jsonArray.map { it.jsonPrimitive.content },
        )
    }
}

/**
 * The key for a password. The password is put in Unicode's composed form first, so the same
 * word typed on two keyboards is the same password.
 */
internal fun deriveBackupKey(password: String, salt: ByteArray, rounds: Int): SecretKeySpec {
    val chars = Normalizer.normalize(password, Normalizer.Form.NFC).toCharArray()
    val spec = PBEKeySpec(chars, salt, rounds, 256)
    try {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(key, "AES").also { key.fill(0) }
    } finally {
        spec.clearPassword()
        chars.fill('\u0000')
    }
}

/** Seals and opens chunks in file order. One per file; not thread-safe. */
internal class BackupChunkCipher(
    private val key: SecretKeySpec,
    private val noncePrefix: ByteArray,
    /** The file's first bytes, header included: every chunk is bound to them. */
    preamble: ByteArray,
) {
    private val associated = MessageDigest.getInstance("SHA-256").digest(preamble)
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var index = 0

    fun seal(kind: Int, plain: ByteArray): ByteArray = run(Cipher.ENCRYPT_MODE, kind, plain)

    fun open(kind: Int, sealed: ByteArray): ByteArray = run(Cipher.DECRYPT_MODE, kind, sealed)

    private fun run(mode: Int, kind: Int, input: ByteArray): ByteArray {
        check(index != Int.MAX_VALUE) { "too many chunks" }
        val nonce = noncePrefix + byteArrayOf(
            (index ushr 24).toByte(),
            (index ushr 16).toByte(),
            (index ushr 8).toByte(),
            index.toByte(),
            kind.toByte(),
        )
        index += 1
        cipher.init(mode, key, GCMParameterSpec(BackupFormat.TagBits, nonce))
        cipher.updateAAD(associated)
        return cipher.doFinal(input)
    }
}

/** Writes a backup to [output]. Call [writeBatch] for the records, then [finish]; a file without [finish] does not open. */
class BackupWriter(
    private val output: OutputStream,
    password: String,
    manifest: BackupManifest,
    random: SecureRandom = SecureRandom(),
    kdfRounds: Int = BackupFormat.DefaultKdfRounds,
) {
    private val cipher: BackupChunkCipher
    private val counts = linkedMapOf<String, Int>()
    private var sequence = 0
    private var finished = false

    init {
        val salt = ByteArray(BackupFormat.SaltBytes).also(random::nextBytes)
        val noncePrefix = ByteArray(BackupFormat.NoncePrefixBytes).also(random::nextBytes)
        val header = buildJsonObject {
            put("kdf", BackupFormat.Kdf)
            put("rounds", kdfRounds)
            put("salt", Base64.getEncoder().encodeToString(salt))
            put("cipher", BackupFormat.ChunkCipher)
            put("nonce", Base64.getEncoder().encodeToString(noncePrefix))
        }.toString().toByteArray(Charsets.UTF_8)
        val preamble = BackupFormat.Magic +
            byteArrayOf(BackupFormat.ContainerVersion.toByte(), (header.size ushr 8).toByte(), header.size.toByte()) +
            header
        output.write(preamble)
        cipher = BackupChunkCipher(deriveBackupKey(password, salt, kdfRounds), noncePrefix, preamble)
        writeChunk(BackupFormat.KindManifest, manifest.toJson().toString().toByteArray(Charsets.UTF_8))
    }

    fun writeBatch(items: List<SyncItem>) {
        check(!finished) { "the backup is closed" }
        if (items.isEmpty()) return
        sequence += 1
        writeChunk(BackupFormat.KindBatch, SyncBatch(sequence, items).encode())
        for (item in items) counts[item.recordType] = (counts[item.recordType] ?: 0) + 1
    }

    /** Closes the file with what it holds, by record type, and returns that. */
    fun finish(): Map<String, Int> {
        check(!finished) { "the backup is closed" }
        finished = true
        val totals = buildJsonObject {
            put("counts", buildJsonObject { counts.forEach { (type, count) -> put(type, count) } })
        }
        writeChunk(BackupFormat.KindEnd, totals.toString().toByteArray(Charsets.UTF_8))
        output.flush()
        return counts.toMap()
    }

    private fun writeChunk(kind: Int, plain: ByteArray) {
        val sealed = cipher.seal(kind, plain)
        check(sealed.size <= BackupFormat.MaxChunkBytes) { "chunk too large" }
        val length = sealed.size
        output.write(byteArrayOf(kind.toByte(), (length ushr 24).toByte(), (length ushr 16).toByte(), (length ushr 8).toByte(), length.toByte()))
        output.write(sealed)
    }
}

/**
 * Reads a backup from [input]. [open] checks the password against the first chunk; then
 * [nextBatch] until it returns null, which it does only after the closing chunk was found, its
 * totals matched what was read, and nothing follows it.
 */
class BackupReader private constructor(
    private val input: DataInputStream,
    private val cipher: BackupChunkCipher,
    val manifest: BackupManifest,
) {
    private val counts = linkedMapOf<String, Int>()
    private var ended = false

    /** What has been read so far, by record type. The file's whole content once [nextBatch] returned null. */
    val countsByType: Map<String, Int> get() = counts.toMap()

    fun nextBatch(): List<SyncItem>? {
        if (ended) return null
        val (kind, sealed) = readChunk(input) ?: throw BackupFormatException(BackupFailure.DAMAGED)
        val plain = damagedUnless { cipher.open(kind, sealed) }
        return when (kind) {
            BackupFormat.KindBatch -> damagedUnless { SyncBatch.decode(plain).items }.also { items ->
                for (item in items) counts[item.recordType] = (counts[item.recordType] ?: 0) + 1
            }
            BackupFormat.KindEnd -> {
                val declared = damagedUnless {
                    backupJson.parseToJsonElement(plain.toString(Charsets.UTF_8)).jsonObject.getValue("counts").jsonObject
                        .mapValues { (_, count) -> (count as JsonPrimitive).intOrNull ?: -1 }
                }
                if (declared != counts.toMap() || input.read() >= 0) throw BackupFormatException(BackupFailure.DAMAGED)
                ended = true
                null
            }
            else -> throw BackupFormatException(BackupFailure.DAMAGED)
        }
    }

    companion object {
        fun open(source: InputStream, password: String): BackupReader {
            val input = DataInputStream(source.buffered())
            val start = ByteArray(BackupFormat.Magic.size + 3)
            try {
                input.readFully(start)
            } catch (e: EOFException) {
                throw BackupFormatException(BackupFailure.NOT_A_BACKUP, e)
            }
            if (!start.copyOf(BackupFormat.Magic.size).contentEquals(BackupFormat.Magic)) {
                throw BackupFormatException(BackupFailure.NOT_A_BACKUP)
            }
            if (start[4].toInt() and 0xFF > BackupFormat.ContainerVersion) throw BackupFormatException(BackupFailure.NEWER_VERSION)
            val headerLength = ((start[5].toInt() and 0xFF) shl 8) or (start[6].toInt() and 0xFF)
            if (headerLength > BackupFormat.MaxHeaderBytes) throw BackupFormatException(BackupFailure.DAMAGED)
            val headerBytes = ByteArray(headerLength)
            val salt: ByteArray
            val noncePrefix: ByteArray
            val rounds: Int
            try {
                input.readFully(headerBytes)
                val header = backupJson.parseToJsonElement(headerBytes.toString(Charsets.UTF_8)).jsonObject
                require(header.getValue("kdf").jsonPrimitive.content == BackupFormat.Kdf)
                require(header.getValue("cipher").jsonPrimitive.content == BackupFormat.ChunkCipher)
                rounds = header.getValue("rounds").jsonPrimitive.intOrNull ?: 0
                require(rounds in 1..BackupFormat.MaxKdfRounds)
                salt = Base64.getDecoder().decode(header.getValue("salt").jsonPrimitive.content)
                noncePrefix = Base64.getDecoder().decode(header.getValue("nonce").jsonPrimitive.content)
                require(salt.isNotEmpty() && noncePrefix.size == BackupFormat.NoncePrefixBytes)
            } catch (e: Exception) {
                throw BackupFormatException(BackupFailure.DAMAGED, e)
            }
            val cipher = BackupChunkCipher(deriveBackupKey(password, salt, rounds), noncePrefix, start + headerBytes)
            val first = readChunk(input) ?: throw BackupFormatException(BackupFailure.DAMAGED)
            if (first.first != BackupFormat.KindManifest) throw BackupFormatException(BackupFailure.DAMAGED)
            val manifestBytes = try {
                cipher.open(first.first, first.second)
            } catch (e: AEADBadTagException) {
                throw BackupFormatException(BackupFailure.WRONG_PASSWORD, e)
            }
            val manifest = damagedUnless {
                BackupManifest.fromJson(backupJson.parseToJsonElement(manifestBytes.toString(Charsets.UTF_8)).jsonObject)
            }
            return BackupReader(input, cipher, manifest)
        }

        /** The next chunk's kind and sealed bytes, or null at the end of the file. */
        private fun readChunk(input: DataInputStream): Pair<Int, ByteArray>? {
            val kind = input.read()
            if (kind < 0) return null
            return damagedUnless {
                val length = input.readInt()
                require(length in 0..BackupFormat.MaxChunkBytes)
                kind to ByteArray(length).also(input::readFully)
            }
        }
    }
}

private val backupJson = Json { ignoreUnknownKeys = true }

/** Anything that goes wrong reading past the password check is a damaged file. */
private inline fun <T> damagedUnless(block: () -> T): T = try {
    block()
} catch (e: BackupFormatException) {
    throw e
} catch (e: Exception) {
    throw BackupFormatException(BackupFailure.DAMAGED, e)
}
