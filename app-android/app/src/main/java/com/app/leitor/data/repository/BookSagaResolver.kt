package com.app.leitor.data.repository

import android.util.Log
import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.MetadataDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.EditionEntity
import com.app.leitor.data.local.db.entity.LibraryKind
import com.app.leitor.data.local.storage.ChunkedEncryptedStorage
import com.app.leitor.data.local.storage.CoverCache
import com.app.leitor.data.reader.ReaderOrigin
import com.app.leitor.data.remote.drive.DriveApi
import com.app.leitor.data.remote.drive.DriveBlockedException
import com.app.leitor.data.remote.drive.DriveRangeOrigin
import com.app.leitor.data.remote.groq.GroqQueue
import com.app.leitor.data.remote.groq.SeriesQuery
import com.app.leitor.domain.model.EbookFileMeta
import com.app.leitor.domain.model.EbookMeta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coleção (saga) dos livros SÓ pelos metadados — nem nome do arquivo nem pasta:
 * 1) metadados de dentro do arquivo, em qualquer formato de ebook (ver [EbookMeta]): EPUB (OPF),
 *    FB2 (`sequence`), PDF (XMP do calibre) trazem a série; MOBI/AZW/AZW3/PRC trazem título/autor reais;
 * 2) IA (Groq) em lote para o que o arquivo não diz, usando título/autor lidos do arquivo.
 * Arquivo no aparelho é lido direto; arquivo só no Drive, por HTTP Range (só o cabeçalho/fim).
 * Resultado vira `sagaSource = 1` (o scan não mexe; o sync envia aos outros aparelhos).
 */
@Singleton
class BookSagaResolver @Inject constructor(
    private val seriesDao: SeriesDao,
    private val editionDao: EditionDao,
    private val metadataDao: MetadataDao,
    private val covers: CoverCache,
    private val encrypted: ChunkedEncryptedStorage,
    private val drive: DriveApi,
    private val groq: GroqQueue,
) {
    private val mutex = Mutex()

    /** [force] = consultar de novo livros já conferidos sem resultado ("Atualizar metadados"). */
    suspend fun resolve(force: Boolean = false, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) = mutex.withLock {
        if (force) seriesDao.resetSagaChecked(LibraryKind.BOOKS)
        val todo = seriesDao.sagaUnchecked(LibraryKind.BOOKS)
        if (todo.isEmpty()) return@withLock
        var done = 0
        onProgress(0, todo.size)

        // 1) Metadados do próprio arquivo
        var driveBlocked = false
        val pending = ArrayList<Pair<String, SeriesQuery>>()
        for (s in todo) {
            val e = editionDao.listBySeries(s.slug).firstOrNull()
            var fileMeta: EbookFileMeta? = null
            if (e != null) {
                val local = covers.deviceOrigin(e.sourceUri, encrypted, e.fileId)
                val origin: ReaderOrigin? = local
                    ?: if (!driveBlocked && e.sizeBytes > 0 && e.sourceUri.isEmpty() && e.format.lowercase() in READABLE)
                        DriveRangeOrigin(drive, e.fileId, e.sizeBytes, maxBytes = 4L * 1024 * 1024) else null
                if (origin != null) {
                    try {
                        fileMeta = readFileMeta(e, origin)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (b: DriveBlockedException) {
                        Log.w(TAG, "Drive limitou a leitura dos metadados; o resto vai pela IA.")
                        driveBlocked = true
                    } catch (t: Throwable) {
                        Log.w(TAG, "Metadados ilegíveis: ${e.title}", t)
                    }
                    if (local == null) delay(DRIVE_PAUSE_MS)
                }
            }
            val series = fileMeta?.seriesName?.trim()?.takeIf { it.isNotEmpty() }
            if (series != null) {
                val now = System.currentTimeMillis()
                seriesDao.setSagaFromMetadata(s.slug, series, fileMeta?.seriesIndex, now)
                seriesDao.markSagaChecked(listOf(s.slug), now)
                onProgress(++done, todo.size)
            } else {
                // Para a IA: título/autor do arquivo > metadados já salvos (sinopse) > nome do arquivo.
                val saved = metadataDao.get(s.slug)
                val title = fileMeta?.title ?: saved?.cleanTitle?.takeIf { it.isNotBlank() } ?: promptTitle(e?.title ?: s.title)
                val authors = fileMeta?.authors
                    ?: saved?.authors?.takeUnless { it.isBlank() || it.contains("desconhecid", true) }.orEmpty()
                pending += s.slug to SeriesQuery(title, authors)
            }
        }

        // 2) IA em lote (ordem alfabética: volumes da mesma série tendem a cair no mesmo lote)
        if (pending.isEmpty() || !groq.isConfigured) return@withLock
        for (chunk in pending.chunked(BATCH)) {
            val known = seriesDao.knownSagaNames(LibraryKind.BOOKS)
            val hints = groq.detectSeries(chunk.map { it.second }, known).getOrElse {
                Log.w(TAG, "IA não respondeu as séries agora; tenta de novo no próximo Atualizar.")
                return@withLock
            }
            val now = System.currentTimeMillis()
            chunk.forEachIndexed { i, (slug, _) ->
                hints[i + 1]?.let { h -> seriesDao.setSagaFromMetadata(slug, h.seriesName.trim(), h.index, now) }
            }
            // Conferido mesmo sem série: livro avulso não é perguntado de novo (até "Atualizar metadados").
            seriesDao.markSagaChecked(chunk.map { it.first }, now)
            done += chunk.size
            onProgress(done, todo.size)
        }
    }

    /** Lê só o necessário de cada formato. Fecha a origem. */
    private suspend fun readFileMeta(e: EditionEntity, origin: ReaderOrigin): EbookFileMeta? = withContext(Dispatchers.IO) {
        when (val fmt = e.format.lowercase()) {
            "epub" -> covers.probeEpubOpf(origin)?.let(EbookFileMeta::of)
            else -> origin.use { o ->
                val ch = o.channel()
                val size = ch.size()
                when (fmt) {
                    in MOBI -> EbookMeta.parseMobi(ch.readAt(0, minOf(size, EbookMeta.MOBI_HEAD.toLong()).toInt()))
                    "fb2" -> EbookMeta.parseFb2(ch.readAt(0, minOf(size, EbookMeta.FB2_HEAD.toLong()).toInt()))
                    "pdf" -> {
                        val n = EbookMeta.PDF_CHUNK.toLong()
                        val chunks = if (size <= 2 * n) listOf(ch.readAt(0, size.toInt()))
                        else listOf(ch.readAt(0, n.toInt()), ch.readAt(size - n, n.toInt()))
                        EbookMeta.parsePdf(chunks)
                    }
                    else -> null // DJVU: sem metadados de série; vai para a IA
                }
            }
        }
    }

    private fun SeekableByteChannel.readAt(pos: Long, len: Int): ByteArray {
        if (len <= 0) return ByteArray(0)
        position(pos)
        val buf = ByteBuffer.allocate(len)
        while (buf.hasRemaining()) if (read(buf) < 0) break
        return buf.array().copyOf(buf.position())
    }

    companion object {
        private const val TAG = "BookSaga"
        private const val BATCH = 15
        private const val DRIVE_PAUSE_MS = 1_500L
        private val MOBI = setOf("mobi", "azw", "azw3", "prc")
        /** Formatos cujos metadados valem uma leitura no Drive. */
        private val READABLE = MOBI + setOf("epub", "fb2", "pdf")
        private val SITE_TAG = Regex("""\s*\([^()]*(?:z-lib|1lib|lib\.sk|libgen|anna'?s)[^()]*\)""", RegexOption.IGNORE_CASE)
        private val EXT = Regex("""\.(epub|mobi|azw3?|prc|fb2|pdf|txt|djvu?)$""", RegexOption.IGNORE_CASE)

        /** Último recurso para a IA: nome do arquivo sem extensão nem marca de site. */
        fun promptTitle(fileName: String): String =
            fileName.replace(EXT, "").replace(SITE_TAG, "").replace('_', ' ').replace(Regex("\\s+"), " ").trim()
    }
}
