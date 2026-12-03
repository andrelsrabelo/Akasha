package com.app.leitor.data.reader

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Cache LRU (por bytes) de páginas decodificadas + decodificação deduplicada + pré-carregamento.
 * Prefetch: páginas n+1, n+2 e n-1 em relação à página atual.
 */
class PageLoader(
    private val source: PageSource,
    private val targetWidth: () -> Int,
    private val scope: CoroutineScope,
) {
    private val cache = object : LruCache<Int, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 6).toInt().coerceAtLeast(24 * 1024 * 1024),
    ) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }
    private val inflight = ConcurrentHashMap<Int, Deferred<Bitmap?>>()
    private val gate = Semaphore(2)
    private var prefetchJob: Job? = null

    val pageCount: Int get() = source.pageCount

    fun peek(index: Int): Bitmap? = cache.get(index)

    suspend fun load(index: Int): Bitmap? {
        if (index !in 0 until source.pageCount) return null
        cache.get(index)?.let { return it }
        val job = inflight.getOrPut(index) {
            scope.async(Dispatchers.IO) {
                try {
                    gate.withPermit {
                        cache.get(index) ?: runCatching { source.loadPage(index, targetWidth()) }.getOrNull()
                            ?.also { cache.put(index, it) }
                    }
                } finally {
                    inflight.remove(index)
                }
            }
        }
        return job.await()
    }

    /**
     * Página em resolução maior ([widthPx], ex.: 2x a tela) para zoom alto em páginas duplas.
     * Fora do cache LRU: quem pede segura só enquanto o zoom durar e descarta ao sair da página.
     */
    suspend fun loadHiRes(index: Int, widthPx: Int): Bitmap? {
        if (index !in 0 until source.pageCount) return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            gate.withPermit { runCatching { source.loadPage(index, widthPx) }.getOrNull() }
        }
    }

    fun prefetch(center: Int) {
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            for (i in intArrayOf(center + 1, center + 2, center - 1)) {
                if (i in 0 until source.pageCount && cache.get(i) == null) load(i)
            }
        }
    }

    /** Libera os bitmaps em cache (segundo plano / pouca memória); recarregam sob demanda. */
    fun trim() {
        prefetchJob?.cancel()
        cache.evictAll()
    }

    fun close() {
        prefetchJob?.cancel()
        cache.evictAll()
        source.close()
    }
}
