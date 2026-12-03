package com.app.leitor.data.reader

import android.content.Context
import android.net.Uri
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.storage.ChunkedEncryptedStorage
import com.app.leitor.data.local.storage.StorageCorruptedException
import com.app.leitor.data.remote.drive.DriveApi
import com.app.leitor.domain.model.LibraryAccessException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abre uma edição como [PageSource], escolhendo a origem dos bytes:
 * 1. Download offline criptografado (funciona sem internet, descriptografa sob demanda).
 * 2. Pasta local (descritor SAF direto; se o provedor não permitir acesso aleatório, copia para o cache).
 * 3. Google Drive: baixa em streaming para `cacheDir/reader` (mantém só os 3 últimos).
 * O motor (ZIP, RAR, MuPDF, DjVu) é escolhido pela [PageSourceFactory].
 */
@Singleton
class ReaderFileProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val drive: DriveApi,
    private val storage: ChunkedEncryptedStorage,
) {
    private val cacheDir = File(context.cacheDir, "reader").apply { mkdirs() }

    suspend fun open(
        edition: EditionEntity,
        layout: ReflowLayout,
        onProgress: (Float?) -> Unit,
    ): PageSource = openWith(edition, onProgress) { origin -> PageSourceFactory.open(origin, edition.format, layout) }

    /**
     * Resolve a origem dos bytes (offline criptografado, SAF ou Drive) e entrega para [build]
     * (motor de páginas ou o leitor EPUB). [build] é dono da origem: fecha-a em caso de erro.
     */
    suspend fun <T> openWith(
        edition: EditionEntity,
        onProgress: (Float?) -> Unit,
        build: (ReaderOrigin) -> T,
    ): T = withContext(Dispatchers.IO) {
        val format = edition.format.lowercase()
        if (!Formats.isReadable(format)) {
            throw ReaderException("O formato ${format.uppercase()} ainda não é suportado no leitor.")
        }
        try {
            when {
                storage.isComplete(edition.fileId) -> openEncrypted(edition, build)
                edition.sourceUri.isNotEmpty() -> openLocal(edition, build)
                else -> openDrive(edition, onProgress, build)
            }
        } catch (e: ReaderException) {
            throw e
        } catch (e: LibraryAccessException) {
            throw ReaderException(e.message ?: "Não foi possível abrir a edição.", e)
        } catch (e: java.io.IOException) {
            val noSpace = e.message?.contains("ENOSPC") == true || e.message?.contains("No space left", ignoreCase = true) == true
            throw ReaderException(
                if (noSpace) "Sem espaço livre no aparelho para abrir esta edição. Libere espaço e tente de novo."
                else "Não foi possível ler o arquivo. Verifique a conexão ou se ele está corrompido.",
                e,
            )
        } catch (e: Throwable) {
            throw ReaderException("Não foi possível abrir esta edição. O arquivo pode estar corrompido.", e)
        }
    }

    private fun <T> openEncrypted(edition: EditionEntity, build: (ReaderOrigin) -> T): T = try {
        build(EncryptedOrigin(storage, edition.fileId))
    } catch (e: StorageCorruptedException) {
        // Chave perdida/partição adulterada: descarta o download para ser refeito.
        storage.delete(edition.fileId)
        throw ReaderException("O download offline está corrompido e foi removido. Baixe novamente.", e)
    }

    private fun <T> openLocal(edition: EditionEntity, build: (ReaderOrigin) -> T): T {
        val uri = Uri.parse(edition.sourceUri)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw ReaderException("Arquivo local indisponível. Atualize a biblioteca.")
        try {
            return build(PfdOrigin(pfd))
        } catch (e: ReaderException) {
            throw e
        } catch (e: Exception) {
            // provedor sem acesso aleatório: segue para a cópia em streaming
        }
        val copy = File(cacheDir, safeName(edition))
        if (!copy.exists() || copy.length() == 0L) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                copy.outputStream().buffered().use { input.copyTo(it, 64 * 1024) }
            } ?: throw ReaderException("Arquivo local indisponível. Atualize a biblioteca.")
        }
        trimCache(keep = copy)
        return build(FileOrigin(copy))
    }

    private suspend fun <T> openDrive(edition: EditionEntity, onProgress: (Float?) -> Unit, build: (ReaderOrigin) -> T): T {
        val target = File(cacheDir, safeName(edition))
        val valid = target.exists() && target.length() > 0 &&
            (edition.sizeBytes <= 0 || target.length() == edition.sizeBytes)
        if (!valid) {
            onProgress(0f)
            val part = File(cacheDir, target.name + ".part")
            try {
                drive.download(edition.fileId, part, onProgress = { onProgress(it) })
                if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
            } finally {
                if (part.exists()) part.delete()
            }
        }
        target.setLastModified(System.currentTimeMillis())
        trimCache(keep = target)
        return build(FileOrigin(target))
    }


    private fun safeName(e: EditionEntity) =
        e.fileId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120) + "." + e.format

    private fun trimCache(keep: File) {
        cacheDir.listFiles { f -> f.isFile && f != keep && !f.name.endsWith(".part") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(2)
            ?.forEach { runCatching { it.delete() } }
    }
}
