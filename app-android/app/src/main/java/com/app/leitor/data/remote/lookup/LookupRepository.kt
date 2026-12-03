package com.app.leitor.data.remote.lookup

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.app.leitor.data.local.db.dao.ReaderAiCacheDao
import com.app.leitor.data.local.db.entity.ReaderAiCacheEntity
import com.app.leitor.data.remote.groq.GroqClient
import com.app.leitor.data.remote.groq.GroqFailure
import com.app.leitor.data.remote.groq.TermExplanation
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class Definition(val partOfSpeech: String, val gloss: String, val example: String?)

/** Sinônimos/traduções agrupados por classe gramatical (palavra isolada). */
data class DictionaryGroup(val partOfSpeech: String, val terms: List<String>)

sealed interface LookupResult {
    data class Success(
        val text: String,
        val sourceLang: String,
        val targetLang: String,
        val translation: String,
        val definitions: List<Definition>,
        val dictionary: List<DictionaryGroup>,
    ) : LookupResult
    /** Sem internet: a consulta só funciona online. */
    data object Offline : LookupResult
    /** O Google limitou as requisições (HTTP 429). */
    data object RateLimited : LookupResult
    data class Failed(val message: String) : LookupResult
}

/**
 * Significado e tradução de palavras/trechos selecionados via Google (endpoint público do
 * Google Tradutor, que também traz definições). Só online; fila serial com intervalo mínimo
 * para não estourar o limite. Em falha, a UI oferece abrir no navegador / Google Tradutor.
 */
@Singleton
class LookupRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    private val groq: GroqClient,
    private val groqQueue: com.app.leitor.data.remote.groq.GroqQueue,
    private val aiCache: ReaderAiCacheDao,
) {
    private val mutex = Mutex()
    private var lastCall = 0L
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Significado e tradução do trecho. Com contexto (parágrafo do livro) usa a Groq (cache local antes);
     * sem Groq ou se ela falhar, cai para o endpoint do Google Tradutor.
     */
    suspend fun lookup(text: String, target: String, context: String = ""): LookupResult {
        val query = text.replace(Regex("\\s+"), " ").trim().take(MAX_CHARS)
        if (query.isEmpty()) return LookupResult.Failed("Selecione um trecho para consultar.")
        val key = cacheKey(query, context, target)
        if (context.isNotBlank()) cachedAi(key, query, target)?.let { return it }
        if (!isOnline()) return LookupResult.Offline
        if (groq.isConfigured && context.isNotBlank()) {
            try {
                // P0: o lote de sinopses espera enquanto o leitor consulta.
                val e = groqQueue.interactive { groq.explainTerm(query, context.take(600), target) }
                storeAi(key, e)
                return aiResult(query, target, e)
            } catch (f: GroqFailure.RateLimited) {
                return LookupResult.RateLimited
            } catch (f: GroqFailure.Network) {
                return LookupResult.Offline
            } catch (f: GroqFailure) {
                // Chave recusada, modelo ou formato inválido: cai para o Google sem mostrar erro técnico.
            }
        }
        return lookupGoogle(query, target)
    }

    private suspend fun cachedAi(key: String, query: String, target: String): LookupResult? {
        val row = aiCache.get(key) ?: return null
        val e = runCatching { json.decodeFromString(TermExplanation.serializer(), row.payload) }.getOrNull() ?: return null
        aiCache.touch(key, System.currentTimeMillis())
        return aiResult(query, target, e)
    }

    private suspend fun storeAi(key: String, e: TermExplanation) {
        val now = System.currentTimeMillis()
        aiCache.put(ReaderAiCacheEntity(key, json.encodeToString(TermExplanation.serializer(), e), now, now))
        aiCache.trim(ReaderAiCacheEntity.MAX_ROWS)
    }

    /** Mostra a explicação no painel existente: classe gramatical + significado como definição. */
    private fun aiResult(query: String, target: String, e: TermExplanation) = LookupResult.Success(
        text = query,
        sourceLang = "",
        targetLang = target,
        translation = e.translation,
        definitions = listOf(
            Definition(partOfSpeech = e.grammaticalClass, gloss = e.meaning, example = e.note.ifBlank { null }),
        ),
        dictionary = emptyList(),
    )

    private fun cacheKey(query: String, context: String, target: String): String {
        fun norm(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim()
        val raw = "${norm(query)}|${norm(context)}|$target"
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private suspend fun lookupGoogle(query: String, target: String): LookupResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val wait = MIN_INTERVAL_MS - (System.currentTimeMillis() - lastCall)
            if (wait > 0) delay(wait)
            lastCall = System.currentTimeMillis()
            runCatching { request(query, target) }.getOrElse {
                if (isOnline()) LookupResult.Failed("O Google não respondeu. Tente de novo ou abra no navegador.")
                else LookupResult.Offline
            }
        }
    }

    private fun request(query: String, target: String): LookupResult {
        val url = "https://translate.googleapis.com/translate_a/single".toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", target)
            .addQueryParameter("hl", "pt")
            .addQueryParameter("dj", "1")
            .addQueryParameter("q", query)
            .apply { listOf("t", "bd", "md", "ex").forEach { addQueryParameter("dt", it) } }
            .build()
        http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute().use { r ->
            if (r.code == 429) return LookupResult.RateLimited
            if (!r.isSuccessful) return LookupResult.Failed("O Google recusou a consulta (HTTP ${r.code}).")
            val root = json.parseToJsonElement(r.body!!.string()).jsonObject
            val translation = root.arr("sentences").joinToString("") { it.jsonObject.str("trans") }.trim()
            val definitions = root.arr("definitions").flatMap { group ->
                val o = group.jsonObject
                val pos = o.str("pos")
                o.arr("entry").map { e ->
                    val eo = e.jsonObject
                    Definition(pos, eo.str("gloss"), eo.str("example").ifBlank { null })
                }
            }.filter { it.gloss.isNotBlank() }.take(8)
            val dictionary = root.arr("dict").map { g ->
                val o = g.jsonObject
                DictionaryGroup(o.str("pos"), o.arr("terms").map { it.jsonPrimitive.content }.take(8))
            }.filter { it.terms.isNotEmpty() }
            return LookupResult.Success(query, root.str("src"), target, translation, definitions, dictionary)
        }
    }

    private fun JsonObject.arr(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonObject.str(key: String): String = runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()

    companion object {
        private const val MAX_CHARS = 1500
        private const val MIN_INTERVAL_MS = 700L

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** Pesquisa de significado no Google (navegador). */
        fun googleSearchUrl(text: String): String {
            val t = text.trim()
            val q = if (t.contains(' ')) t else "significado $t"
            return "https://www.google.com/search?q=${enc(q)}"
        }

        fun googleTranslateUrl(text: String, target: String): String =
            "https://translate.google.com/?sl=auto&tl=${enc(target)}&text=${enc(text.trim())}&op=translate"

        val LANGUAGES = linkedMapOf(
            "pt" to "Português", "en" to "Inglês", "es" to "Espanhol", "fr" to "Francês",
            "it" to "Italiano", "de" to "Alemão", "ja" to "Japonês", "zh-CN" to "Chinês",
        )
    }
}
