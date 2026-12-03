package com.app.leitor.data.local.storage

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.ErrnoException
import android.system.OsConstants
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.nio.ByteOrder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class DownloadManifest(
    val fileId: String,
    val format: String,
    val totalChunks: Int,
    val chunkSize: Int,
    val originalSize: Long,
)

class StorageCorruptedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Armazenamento privado particionado e criptografado (AES-256-GCM, chave no Android Keystore):
 *
 * ```
 * filesDir/downloads/{file_id}/manifest.json
 *                            /part_000.enc   = [IV 12B][ciphertext + tag GCM]
 *                            /part_001.enc ...
 * ```
 * Cada partição tem IV aleatório próprio e autentica `file_id + índice` (AAD), então partes
 * trocadas/adulteradas falham. Nunca há o arquivo inteiro em RAM nem em claro no disco.
 */
@Singleton
class ChunkedEncryptedStorage @Inject constructor(@ApplicationContext private val context: Context) {

    companion object {
        const val CHUNK_SIZE = 2 * 1024 * 1024
        private const val KEY_ALIAS = "alexandria_download_key"
        private const val IV_SIZE = 12
        private const val TAG_BITS = 128
    }

    private val root = File(context.filesDir, "downloads").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    // ---------------- Chave (Android Keystore) ----------------

    private val key: SecretKey by lazy {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
            }.generateKey()
    }

    // ---------------- Layout ----------------

    fun dirFor(fileId: String) = File(root, fileId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120))
    private fun partFile(fileId: String, index: Int) = File(dirFor(fileId), "part_%03d.enc".format(index))
    private fun manifestFile(fileId: String) = File(dirFor(fileId), "manifest.json")

    fun manifest(fileId: String): DownloadManifest? = runCatching {
        json.decodeFromString<DownloadManifest>(manifestFile(fileId).readText())
    }.getOrNull()

    /** Baixado = manifest presente (é escrito por último, de forma atômica). */
    fun isComplete(fileId: String): Boolean = manifest(fileId) != null

    /** Partições íntegras já gravadas (cada uma é renomeada atomicamente) — base para retomar. */
    fun completedChunks(fileId: String): Int {
        var n = 0
        while (partFile(fileId, n).let { it.exists() && it.length() > IV_SIZE }) n++
        return n
    }

    fun sizeOnDisk(fileId: String): Long = dirFor(fileId).listFiles()?.sumOf { it.length() } ?: 0L

    fun delete(fileId: String) {
        dirFor(fileId).deleteRecursively()
    }

    /** Remove partições além de [keepChunks] (descarta a última parte duvidosa antes de retomar). */
    fun trimTo(fileId: String, keepChunks: Int) {
        var i = keepChunks
        while (partFile(fileId, i).exists()) { partFile(fileId, i).delete(); i++ }
        File(dirFor(fileId), "manifest.json").delete()
    }

    // ---------------- Escrita ----------------

    /** Criptografa [len] bytes de [plain] em `part_{index}.enc` (tmp + rename atômico). */
    fun writePart(fileId: String, index: Int, plain: ByteArray, len: Int) {
        dirFor(fileId).mkdirs()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key) // IV aleatório gerado pelo Keystore
        cipher.updateAAD(aad(fileId, index))
        val encrypted = cipher.doFinal(plain, 0, len)
        val target = partFile(fileId, index)
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use {
            it.write(cipher.iv)
            it.write(encrypted)
        }
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
    }

    fun writeManifest(m: DownloadManifest) {
        val target = manifestFile(m.fileId)
        val tmp = File(target.parentFile, "manifest.json.tmp")
        tmp.writeText(json.encodeToString(m))
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
    }

    // ---------------- Leitura ----------------

    private fun decryptPart(fileId: String, index: Int): ByteArray {
        val bytes = partFile(fileId, index).readBytes()
        if (bytes.size <= IV_SIZE) throw StorageCorruptedException("Partição $index inválida.")
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_SIZE))
            cipher.updateAAD(aad(fileId, index))
            return cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE)
        } catch (e: Exception) {
            throw StorageCorruptedException("Falha ao descriptografar a partição $index.", e)
        }
    }

    private fun aad(fileId: String, index: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(index).array() + fileId.toByteArray()

    /** Canal somente-leitura com descriptografia sob demanda (cache LRU de 3 partições ≈ 6 MB). */
    fun openChannel(fileId: String): EncryptedChunkChannel {
        val m = manifest(fileId) ?: throw StorageCorruptedException("Download incompleto.")
        return EncryptedChunkChannel(m) { index -> decryptPart(fileId, index) }
    }

    /**
     * Descritor de arquivo "virtual" seekable (ProxyFileDescriptor) para o `PdfRenderer`,
     * servido pelo mesmo canal criptografado.
     */
    fun openProxyDescriptor(fileId: String): Pair<ParcelFileDescriptor, Closeable> {
        val channel = openChannel(fileId)
        val thread = HandlerThread("enc-fd-$fileId").apply { start() }
        val sm = context.getSystemService(StorageManager::class.java)
        val callback = object : ProxyFileDescriptorCallback() {
            override fun onGetSize(): Long = channel.size()

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                try {
                    channel.position(offset)
                    val buf = ByteBuffer.wrap(data, 0, size)
                    var total = 0
                    while (buf.hasRemaining()) {
                        val n = channel.read(buf)
                        if (n <= 0) break
                        total += n
                    }
                    return total
                } catch (e: Exception) {
                    throw ErrnoException("onRead", OsConstants.EIO)
                }
            }

            override fun onRelease() { channel.close() }
        }
        val pfd = sm.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(thread.looper))
        return pfd to Closeable { thread.quitSafely() }
    }
}

/** `SeekableByteChannel` somente-leitura sobre as partições; decifra só o(s) bloco(s) necessário(s). */
class EncryptedChunkChannel(
    private val manifest: DownloadManifest,
    private val loadChunk: (Int) -> ByteArray,
) : SeekableByteChannel {

    private var pos = 0L
    private var open = true
    private val cache = object : LinkedHashMap<Int, ByteArray>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>?) = size > 3
    }

    @Synchronized
    override fun read(dst: ByteBuffer): Int {
        check(open) { "Canal fechado" }
        if (pos >= manifest.originalSize) return -1
        var total = 0
        while (dst.hasRemaining() && pos < manifest.originalSize) {
            val index = (pos / manifest.chunkSize).toInt()
            val inChunk = (pos % manifest.chunkSize).toInt()
            val chunk = cache.getOrPut(index) { loadChunk(index) }
            val n = minOf(dst.remaining(), chunk.size - inChunk)
            if (n <= 0) break
            dst.put(chunk, inChunk, n)
            pos += n
            total += n
        }
        return if (total == 0) -1 else total
    }

    @Synchronized override fun position(): Long = pos
    @Synchronized override fun position(newPosition: Long): SeekableByteChannel { pos = newPosition; return this }
    override fun size(): Long = manifest.originalSize
    override fun isOpen(): Boolean = open
    override fun close() { open = false; cache.clear() }
    override fun write(src: ByteBuffer): Int = throw NonWritableChannelException()
    override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
}
