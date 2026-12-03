package com.app.leitor

import com.app.leitor.data.remote.covers.CoverQuery
import com.app.leitor.data.remote.covers.OnlineCoverSearch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Teste manual (rede real): só roda com ONLINE_COVER_PROBE=1. */
class OnlineCoverProbeTest {
    @Test
    fun findsBookCovers() = runBlocking {
        assumeTrue(System.getenv("ONLINE_COVER_PROBE") == "1")
        val search = OnlineCoverSearch(OkHttpClient())
        listOf(
            CoverQuery("O Hobbit", "J. R. R. Tolkien", true),
            CoverQuery("Duna", "Frank Herbert", true),
            CoverQuery("1984 (George Orwell) [epub]", null, true),
        ).forEach { q -> println("${q.title} -> ${search.find(q)}") }
    }
}
