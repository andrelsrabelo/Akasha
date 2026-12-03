package com.app.leitor

import com.app.leitor.data.remote.drive.DriveApi
import com.app.leitor.data.remote.drive.DriveRangeOrigin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Teste manual (rede real): lê a 1ª página de um CBZ do Drive só por HTTP Range.
 * Roda apenas com DRIVE_PROBE_ROOT definido no ambiente.
 */
class DriveCoverProbeTest {
    @Test
    fun firstPageViaRange() = runBlocking {
        val root = System.getenv("DRIVE_PROBE_ROOT")
        assumeTrue(!root.isNullOrBlank())
        val drive = DriveApi(OkHttpClient())
        val files = drive.scan(root!!, isEbook = false)
        println("arquivos escaneados: ${files.size}")
        val f = files.first { it.format in setOf("cbz", "zip") && it.sizeBytes > 0 }
        println("alvo: ${f.format} ${f.sizeBytes} bytes thumb=${f.thumbnailUrl != null}")
        val origin = DriveRangeOrigin(drive, f.fileId, f.sizeBytes)
        val ch = origin.channel()
        val zip = org.apache.commons.compress.archivers.zip.ZipFile.builder().setSeekableByteChannel(ch).get()
        val entries = zip.entries.toList().filter { !it.isDirectory }
        println("entradas: ${entries.size}; 1a: ${entries.minByOrNull { it.name }?.name}")
        val first = entries.minBy { it.name }
        val bytes = zip.getInputStream(first).use { it.readBytes() }
        println("1a pagina: ${bytes.size} bytes")
        zip.close(); origin.close()
        check(bytes.size > 1000)
    }
}
