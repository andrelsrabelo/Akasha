package com.app.leitor.data.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.app.leitor.domain.model.NaturalOrder
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import com.github.axet.djvulibre.DjvuLibre
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream

/** Fonte de páginas decodificadas sob demanda (nunca carrega o arquivo inteiro). */
interface PageSource : Closeable {
    val pageCount: Int

    /** Decodifica a página com largura ~[targetWidth] px (downsample quando possível). */
    fun loadPage(index: Int, targetWidth: Int): Bitmap?

    /** Livros de texto (EPUB/MOBI/FB2) são paginados pelo tamanho da tela e da fonte. */
    val isReflowable: Boolean get() = false

    /** Repagina (fonte/tela mudaram). Retorna o novo total de páginas. */
    fun relayout(layout: ReflowLayout): Int = pageCount
}

/** Tamanho da "página" em pontos (≈ dp) e tamanho da fonte base (em). */
data class ReflowLayout(val width: Float, val height: Float, val em: Float)

class ReaderException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

internal fun isPageImage(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in IMAGE_EXTS &&
        !name.startsWith("__MACOSX") &&
        !name.substringAfterLast('/').startsWith(".")

/** Decodifica uma imagem em 2 passos (limites + downsample por potência de 2). */
internal fun decodeSampled(open: () -> InputStream, targetWidth: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return open().use { BitmapFactory.decodeStream(it, null, opts) }
}

// ------------------------------------------------------------------ CBZ / ZIP

/**
 * CBZ/ZIP sobre `SeekableByteChannel` (arquivo, descritor SAF ou partições criptografadas).
 * commons-compress não é thread-safe sobre canais genéricos => decodificação serializada.
 */
class ZipPageSource(
    private val zip: org.apache.commons.compress.archivers.zip.ZipFile,
    private val owner: Closeable,
) : PageSource {
    private val lock = Any()
    private val entries = zip.entries.asSequence()
        .filter { !it.isDirectory && isPageImage(it.name) }
        .sortedWith(compareBy(NaturalOrder) { it.name })
        .toList()

    override val pageCount: Int get() = entries.size

    override fun loadPage(index: Int, targetWidth: Int): Bitmap? = synchronized(lock) {
        val entry = entries.getOrNull(index) ?: return null
        decodeSampled({ zip.getInputStream(entry) }, targetWidth)
    }

    override fun close() {
        runCatching { zip.close() }
        runCatching { owner.close() }
    }
}

// ------------------------------------------------------------------ CBR / RAR

/** CBR/RAR via junrar (RAR4). Cada página é extraída sozinha para um buffer do tamanho dela. */
class RarPageSource(private val archive: Archive, private val owner: Closeable) : PageSource {
    private val lock = Any()
    private val headers: List<FileHeader> = archive.fileHeaders
        .filter { !it.isDirectory && isPageImage(it.fileName.replace('\\', '/')) }
        .sortedWith(compareBy(NaturalOrder) { it.fileName })

    override val pageCount: Int get() = headers.size

    override fun loadPage(index: Int, targetWidth: Int): Bitmap? = synchronized(lock) {
        val h = headers.getOrNull(index) ?: return null
        val bytes = ByteArrayOutputStream(h.fullUnpackSize.coerceIn(0, 64L * 1024 * 1024).toInt())
            .also { archive.extractFile(h, it) }.toByteArray()
        decodeSampled({ bytes.inputStream() }, targetWidth)
    }

    override fun close() {
        runCatching { archive.close() }
        runCatching { owner.close() }
    }
}

// ------------------------------------------------------------------ MuPDF (PDF, EPUB, MOBI/AZW3, FB2)

/**
 * Documentos renderizados pelo MuPDF. EPUB/MOBI/FB2 são "reflowable": o texto é paginado pelo
 * tamanho da tela e da fonte ([ReflowLayout]) e cada página vira um bitmap como numa HQ.
 */
class MuPdfPageSource(
    private val doc: Document,
    private val owner: Closeable,
    layout: ReflowLayout?,
) : PageSource {
    private val lock = Any()
    override val isReflowable: Boolean = runCatching { doc.isReflowable }.getOrDefault(false)

    @Volatile
    override var pageCount: Int = 0
        private set

    init {
        if (isReflowable && layout != null) doc.layout(layout.width, layout.height, layout.em)
        pageCount = doc.countPages()
    }

    override fun relayout(layout: ReflowLayout): Int = synchronized(lock) {
        if (!isReflowable) return pageCount
        doc.layout(layout.width, layout.height, layout.em)
        pageCount = doc.countPages()
        pageCount
    }

    override fun loadPage(index: Int, targetWidth: Int): Bitmap? = synchronized(lock) {
        if (index !in 0 until pageCount) return null
        val page = doc.loadPage(index)
        try {
            val raw = AndroidDrawDevice.drawPageFitWidth(page, targetWidth.coerceAtLeast(320))
            // Páginas de livro podem vir transparentes: compõe sobre papel branco.
            val out = Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.ARGB_8888)
            Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(raw, 0f, 0f, null) }
            raw.recycle()
            out
        } finally {
            page.destroy()
        }
    }

    override fun close() {
        synchronized(lock) { runCatching { doc.destroy() } }
        runCatching { owner.close() }
    }
}

// ------------------------------------------------------------------ DjVu

/** DJVU via DjVuLibre (JNI), lendo do descritor de arquivo. */
class DjvuPageSource(private val djvu: DjvuLibre, private val owner: Closeable) : PageSource {
    private val lock = Any()
    override val pageCount: Int = djvu.pagesCount

    override fun loadPage(index: Int, targetWidth: Int): Bitmap? = synchronized(lock) {
        if (index !in 0 until pageCount) return null
        val info = djvu.getPageInfo(index)
        if (info.width <= 0 || info.height <= 0) return null
        val w = targetWidth.coerceIn(320, info.width.coerceAtLeast(320))
        val h = (w.toLong() * info.height / info.width).toInt().coerceIn(1, 8_000)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        djvu.renderPage(bmp, index, 0, 0, info.width, info.height, 0, 0, w, h)
        bmp
    }

    override fun close() {
        synchronized(lock) { runCatching { djvu.close() } }
        runCatching { owner.close() }
    }
}
