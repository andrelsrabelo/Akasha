package com.app.leitor.data.reader

import android.os.ParcelFileDescriptor
import com.app.leitor.data.local.storage.ChunkedEncryptedStorage
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.SeekableInputStream
import com.artifex.mupdf.fitz.SeekableStream
import com.github.axet.djvulibre.DjvuLibre
import com.github.junrar.Archive
import com.github.junrar.exception.UnsupportedRarV5Exception
import com.github.junrar.io.SeekableReadOnlyByteChannel
import com.github.junrar.volume.Volume
import com.github.junrar.volume.VolumeManager
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

// ================================================================== Origens

/**
 * De onde vêm os bytes de uma edição. Cada motor pede o que precisa:
 * um canal com acesso aleatório (ZIP, RAR, MuPDF) ou um descritor de arquivo (DjVu).
 */
interface ReaderOrigin : Closeable {
    fun channel(): SeekableByteChannel
    fun fileDescriptor(): ParcelFileDescriptor
}

/** Arquivo comum (cache temporário do Drive ou cópia local). */
class FileOrigin(private val file: File) : ReaderOrigin {
    private val opened = mutableListOf<Closeable>()
    override fun channel(): SeekableByteChannel = RandomAccessFile(file, "r").channel.also { opened += it }
    override fun fileDescriptor(): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).also { opened += it }
    override fun close() = opened.forEach { runCatching { it.close() } }
}

/** Descritor SAF da pasta local (sem cópia). */
class PfdOrigin(private val pfd: ParcelFileDescriptor) : ReaderOrigin {
    // O canal compartilha o fd; quem fecha é o close() desta origem.
    override fun channel(): SeekableByteChannel = FileInputStream(pfd.fileDescriptor).channel
    override fun fileDescriptor(): ParcelFileDescriptor = pfd
    override fun close() { runCatching { pfd.close() } }
}

/** Download offline: partições AES-GCM descriptografadas sob demanda. */
class EncryptedOrigin(private val storage: ChunkedEncryptedStorage, private val fileId: String) : ReaderOrigin {
    private val opened = mutableListOf<Closeable>()
    override fun channel(): SeekableByteChannel = storage.openChannel(fileId).also { opened += it }
    override fun fileDescriptor(): ParcelFileDescriptor {
        val (pfd, extra) = storage.openProxyDescriptor(fileId)
        opened += pfd
        opened += extra
        return pfd
    }
    override fun close() = opened.forEach { runCatching { it.close() } }
}

// ================================================================== Fábrica

object Formats {
    val COMIC_ARCHIVES = setOf("cbz", "zip", "cbr", "rar")
    val DJVU = setOf("djvu", "djv")
    val MUPDF = setOf("pdf", "epub", "mobi", "azw", "azw3", "prc", "fb2")
    fun isReadable(format: String) = format in COMIC_ARCHIVES || format in DJVU || format in MUPDF
    /** Livros de texto refluível: abertos no leitor de livros (WebView) com tipografia, temas e anotações. */
    val REFLOW_BOOKS = setOf("epub", "mobi", "azw", "azw3", "prc", "fb2")
}

object PageSourceFactory {

    private enum class Engine { ZIP, RAR, MUPDF, DJVU }

    /** Abre [origin] com o motor certo. Em erro, fecha a origem e lança [ReaderException]. */
    fun open(origin: ReaderOrigin, format: String, layout: ReflowLayout?): PageSource {
        try {
            val fmt = format.lowercase()
            if (!Formats.isReadable(fmt)) throw ReaderException("O formato ${fmt.uppercase()} não é suportado.")
            return when {
                fmt in Formats.DJVU -> openDjvu(origin)
                fmt in Formats.MUPDF -> openMuPdf(origin.channel(), fmt, origin, layout)
                else -> {
                    // CBZ/CBR muitas vezes estão com a extensão trocada: decide pelo conteúdo.
                    val ch = origin.channel()
                    when (sniff(ch) ?: if (fmt == "cbr" || fmt == "rar") Engine.RAR else Engine.ZIP) {
                        Engine.RAR -> openRar(ch, origin)
                        Engine.MUPDF -> openMuPdf(ch, "pdf", origin, layout)
                        else -> openZip(ch, origin)
                    }
                }
            }
        } catch (e: ReaderException) {
            runCatching { origin.close() }
            throw e
        } catch (e: UnsupportedRarV5Exception) {
            runCatching { origin.close() }
            throw ReaderException("Este CBR usa o formato RAR5, que ainda não é suportado. Converta para CBZ.", e)
        } catch (e: Throwable) {
            runCatching { origin.close() }
            throw e
        }
    }

    private fun sniff(ch: SeekableByteChannel): Engine? {
        val buf = ByteBuffer.allocate(8)
        ch.position(0)
        while (buf.hasRemaining() && ch.read(buf) > 0) Unit
        ch.position(0)
        val b = buf.array()
        return when {
            b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() -> Engine.ZIP
            b[0] == 'R'.code.toByte() && b[1] == 'a'.code.toByte() && b[2] == 'r'.code.toByte() && b[3] == '!'.code.toByte() -> Engine.RAR
            b[0] == '%'.code.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'D'.code.toByte() && b[3] == 'F'.code.toByte() -> Engine.MUPDF
            else -> null
        }
    }

    private fun openZip(ch: SeekableByteChannel, origin: ReaderOrigin): PageSource =
        ZipPageSource(org.apache.commons.compress.archivers.zip.ZipFile.builder().setSeekableByteChannel(ch)
            // Só o diretório central: ler o cabeçalho local de cada página custava 1 requisição por página no Drive.
            .setIgnoreLocalFileHeader(true).get(), origin)

    private fun openRar(ch: SeekableByteChannel, origin: ReaderOrigin): PageSource {
        val archive = Archive(ChannelVolumeManager(ch), null, null)
        if (archive.isEncrypted) throw ReaderException("Este CBR é protegido por senha.")
        return RarPageSource(archive, origin)
    }

    private fun openMuPdf(ch: SeekableByteChannel, fmt: String, origin: ReaderOrigin, layout: ReflowLayout?): PageSource =
        MuPdfPageSource(openDocument(ch, fmt), origin, layout)

    /** Abre um documento MuPDF (PDF, EPUB, MOBI/AZW3, FB2) sobre o canal. Não fecha a origem. */
    fun openDocument(ch: SeekableByteChannel, fmt: String): Document {
        // MuPDF escolhe o leitor pelo "nome" do arquivo; AZW/AZW3/PRC são Mobipocket.
        val magic = when (fmt) {
            "azw", "azw3", "prc", "mobi" -> "book.mobi"
            else -> "book.$fmt"
        }
        val doc = try {
            Document.openDocument(ChannelSeekableInputStream(ch), magic)
        } catch (e: Exception) {
            throw ReaderException(
                if (fmt.startsWith("azw")) "Não foi possível abrir este AZW3. Arquivos com DRM da Amazon não podem ser lidos."
                else "Não foi possível abrir este ${fmt.uppercase()}. O arquivo pode estar corrompido.",
                e,
            )
        }
        if (doc.needsPassword()) {
            doc.destroy()
            throw ReaderException("Este documento é protegido por senha.")
        }
        return doc
    }

    private fun openDjvu(origin: ReaderOrigin): PageSource {
        val pfd = origin.fileDescriptor()
        val djvu = try {
            DjvuLibre(pfd.fileDescriptor)
        } catch (e: Throwable) {
            throw ReaderException("Não foi possível abrir este DJVU.", e)
        }
        if (djvu.pagesCount <= 0) {
            runCatching { djvu.close() }
            throw ReaderException("Nenhuma página encontrada neste DJVU.")
        }
        return DjvuPageSource(djvu, origin)
    }
}

// ================================================================== Adaptadores

/** `SeekableByteChannel` -> stream do MuPDF. */
private class ChannelSeekableInputStream(private val ch: SeekableByteChannel) : SeekableInputStream {
    override fun read(buf: ByteArray): Int = ch.read(ByteBuffer.wrap(buf))

    override fun seek(offset: Long, whence: Int): Long {
        val pos = when (whence) {
            SeekableStream.SEEK_CUR -> ch.position() + offset
            SeekableStream.SEEK_END -> ch.size() + offset
            else -> offset
        }
        ch.position(pos)
        return pos
    }

    override fun position(): Long = ch.position()
}

/** `SeekableByteChannel` -> volume único do junrar. */
private class ChannelVolumeManager(private val ch: SeekableByteChannel) : VolumeManager {
    override fun nextVolume(archive: Archive, last: Volume?): Volume? =
        if (last == null) ChannelVolume(archive, ch) else null
}

private class ChannelVolume(private val archive: Archive, private val ch: SeekableByteChannel) : Volume {
    override fun getChannel(): SeekableReadOnlyByteChannel = object : SeekableReadOnlyByteChannel {
        override fun getPosition(): Long = ch.position()
        override fun setPosition(pos: Long) { ch.position(pos) }
        override fun read(): Int {
            val one = ByteBuffer.allocate(1)
            return if (ch.read(one) <= 0) -1 else one.get(0).toInt() and 0xFF
        }
        override fun read(buffer: ByteArray, off: Int, count: Int): Int = ch.read(ByteBuffer.wrap(buffer, off, count))
        override fun readFully(buffer: ByteArray, count: Int): Int {
            var total = 0
            while (total < count) {
                val n = ch.read(ByteBuffer.wrap(buffer, total, count - total))
                if (n <= 0) break
                total += n
            }
            return total
        }
        override fun close() = Unit // o canal é da origem
    }

    override fun getLength(): Long = ch.size()
    override fun getArchive(): Archive = archive
}
