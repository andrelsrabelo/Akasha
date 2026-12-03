package com.app.leitor

import com.app.leitor.data.remote.drive.DriveRangeOrigin
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random

/**
 * Custo (nº de HTTP Range) de tirar a capa de um CBZ grande do Drive, simulado com arquivo local.
 * Garante que abrir o CBZ lê só o diretório central, não o cabeçalho de cada página.
 */
class RangeCoverCostOfflineTest {
    private fun makeCbz(pages: Int, pageBytes: Int): Pair<File, ByteArray> {
        val f = File.createTempFile("probe", ".cbz").apply { deleteOnExit() }
        val rnd = Random(42)
        var first = ByteArray(0)
        ZipArchiveOutputStream(f).use { out ->
            out.setMethod(ZipArchiveOutputStream.STORED)
            for (i in 1..pages) {
                val data = rnd.nextBytes(pageBytes)
                if (i == 1) first = data
                val e = ZipArchiveEntry("Edicao/pagina_%03d.jpg".format(i))
                e.size = data.size.toLong()
                e.crc = java.util.zip.CRC32().apply { update(data) }.value
                out.putArchiveEntry(e)
                out.write(data)
                out.closeArchiveEntry()
            }
        }
        return f to first
    }

    private fun cost(file: File, ignoreLocalHeaders: Boolean): Pair<Int, ByteArray> {
        val raf = RandomAccessFile(file, "r")
        val origin = DriveRangeOrigin({ start, len ->
            ByteArray(len).also { raf.seek(start); raf.readFully(it) }
        }, file.length(), maxBytes = 400L * 1024 * 1024)
        val zip = ZipFile.builder().setSeekableByteChannel(origin.channel()).setIgnoreLocalFileHeader(ignoreLocalHeaders).get()
        val first = zip.entries.toList().filter { !it.isDirectory }.minBy { it.name }
        val bytes = zip.getInputStream(first).use { it.readBytes() }
        zip.close()
        origin.close()
        raf.close()
        println("ignoreLocalHeaders=$ignoreLocalHeaders -> requisições=${origin.requests} bytes=${origin.fetched / 1024}KB")
        return origin.requests to bytes
    }

    @Test
    fun bigCbzCoverIsCheap() {
        val (file, firstPage) = makeCbz(pages = 244, pageBytes = 120_000)
        val (before, _) = cost(file, ignoreLocalHeaders = false)
        val (after, bytes) = cost(file, ignoreLocalHeaders = true)
        assertArrayEquals(firstPage, bytes)
        assertTrue("antes=$before depois=$after", after <= 6)
    }
}
