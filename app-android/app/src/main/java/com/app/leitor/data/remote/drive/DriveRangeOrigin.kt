package com.app.leitor.data.remote.drive

import android.os.ParcelFileDescriptor
import com.app.leitor.data.reader.ReaderOrigin
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.util.TreeMap

/**
 * Origem remota "preguiçosa" para extrair capas de arquivos do Drive sem baixá-los inteiros:
 * cada leitura vira um HTTP Range. Serve a ZIP/CBZ/EPUB (diretório central no fim do arquivo),
 * PDF (xref no fim) e RAR. Nunca guarda o arquivo na RAM: cache limitado a [cacheLimit] bytes.
 */
class DriveRangeOrigin(
    /** Lê [length] bytes a partir de [start] (um HTTP Range). */
    private val readRange: (start: Long, length: Int) -> ByteArray,
    private val size: Long,
    /** Teto de bytes baixados por capa; acima disso desiste (sem capa, sem travar o sync). */
    private val maxBytes: Long = 24L * 1024 * 1024,
) : ReaderOrigin {
    constructor(drive: DriveApi, fileId: String, size: Long, maxBytes: Long = 24L * 1024 * 1024) :
        this({ start, length -> drive.readRange(fileId, start, length) }, size, maxBytes)

    private val channels = mutableListOf<SeekableByteChannel>()

    override fun channel(): SeekableByteChannel = RangeChannel().also { channels += it }

    override fun fileDescriptor(): ParcelFileDescriptor =
        throw UnsupportedOperationException("Capa remota não suporta descritor de arquivo")

    override fun close() = channels.forEach { runCatching { it.close() } }

    /** Bytes e requisições HTTP feitas (diagnóstico). */
    var fetched = 0L
        private set
    var requests = 0
        private set

    private inner class RangeChannel : SeekableByteChannel {
        private var pos = 0L
        private var open = true
        // início -> bytes; LRU simples por ordem de inserção.
        private val cache = TreeMap<Long, ByteArray>()
        private val order = ArrayDeque<Long>()
        private var cachedBytes = 0L
        private val cacheLimit = 8L * 1024 * 1024
        private var lastFetchEnd = -1L
        private var readAhead = MIN_FETCH

        override fun read(dst: ByteBuffer): Int {
            if (!open) throw ClosedChannelException()
            if (pos >= size) return -1
            val (start, data) = blockAt(pos)
            val off = (pos - start).toInt()
            val n = minOf(dst.remaining(), data.size - off)
            dst.put(data, off, n)
            pos += n
            return n
        }

        private fun blockAt(p: Long): Pair<Long, ByteArray> {
            cache.floorEntry(p)?.let { (s, d) -> if (p < s + d.size) return s to d }
            // Leitura sequencial (ex.: imagem da 1ª página) cresce o read-ahead; salto volta ao mínimo.
            val sequential = p == lastFetchEnd
            readAhead = if (sequential) (readAhead * 2).coerceAtMost(MAX_FETCH) else MIN_FETCH
            // Saltos começam em múltiplos do bloco: leituras para trás/vizinhas caem no cache.
            var start = if (sequential) p else p - (p % MIN_FETCH)
            var len = minOf(readAhead.toLong(), size - start).toInt()
            // Perto do fim (diretório central do ZIP, xref do PDF): busca o "rabo" inteiro de uma vez.
            if (!sequential && size - p <= TAIL_FETCH) {
                start = maxOf(0L, size - TAIL_FETCH)
                len = (size - start).toInt()
            }
            fetched += len
            requests++
            if (fetched > maxBytes) throw IOException("Limite de leitura para capa excedido")
            val data = readRange(start, len)
            if (data.isEmpty()) throw IOException("Resposta vazia do Drive")
            if (p >= start + data.size) throw IOException("Resposta curta do Drive")
            lastFetchEnd = start + data.size
            cache[start] = data
            order.addLast(start)
            cachedBytes += data.size
            while (cachedBytes > cacheLimit && order.size > 1) {
                val old = order.removeFirst()
                cache.remove(old)?.let { cachedBytes -= it.size }
            }
            return start to data
        }

        override fun position(): Long = pos
        override fun position(newPosition: Long): SeekableByteChannel = apply { pos = newPosition }
        override fun size(): Long = size
        override fun write(src: ByteBuffer): Int = throw NonWritableChannelException()
        override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
        override fun isOpen(): Boolean = open
        override fun close() { open = false; cache.clear(); order.clear() }
    }

    private companion object {
        const val MIN_FETCH = 64 * 1024
        const val MAX_FETCH = 2 * 1024 * 1024
        /** Fim do arquivo lido numa tacada (diretório central de CBZs com centenas de páginas cabe nisso). */
        const val TAIL_FETCH = 256L * 1024
    }
}
