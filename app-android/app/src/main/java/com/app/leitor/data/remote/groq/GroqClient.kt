package com.app.leitor.data.remote.groq

import android.util.Log
import com.app.leitor.BuildConfig
import com.app.leitor.domain.model.BookSeriesHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Explicação contextual de uma palavra/expressão selecionada no leitor de livros. */
@kotlinx.serialization.Serializable
data class TermExplanation(
    val term: String,
    val grammaticalClass: String,
    val meaning: String,
    val translation: String,
    val note: String,
)

data class GroqInput(
    val title: String,
    val publisher: String,
    val isBook: Boolean,
    val sampleFiles: List<String>,
)

data class GroqMetadata(
    val cleanTitle: String,
    val authors: String,
    val synopsis: String,
    val releasePeriod: String,
    val status: String,
    val genres: List<String>,
    /** Só para livros: saga/série e número de ordem ("" / null quando não é de série). */
    val seriesName: String = "",
    val seriesIndex: Float? = null,
)

/** Livro enviado à IA para descobrir a série: título limpo + autores (se já conhecidos). */
data class SeriesQuery(val title: String, val authors: String = "")

/** Falhas tratadas — a UI só recebe mensagens amigáveis, nunca o corpo cru da API. */
sealed class GroqFailure(val userMessage: String) : Exception(userMessage) {
    class NotConfigured : GroqFailure("Sinopse automática não configurada.")
    class RateLimited(val retryAfterMs: Long?) : GroqFailure("Muitas solicitações à IA. Tente novamente em alguns minutos.")
    class Network : GroqFailure("Sem conexão para gerar a sinopse.")
    class Invalid : GroqFailure("Não foi possível gerar a sinopse agora.")
}

/**
 * Chamada única à Groq (sem retry de 429 — isso é da [GroqQueue]). Prompt enxuto.
 * Os modelos da Groq são aposentados com frequência (os Llama 3.x saíram): tenta uma lista em ordem
 * e, se um modelo não existir mais, passa para o próximo e lembra qual funcionou.
 */
@Singleton
class GroqClient @Inject constructor(private val http: OkHttpClient) {

    companion object {
        /** Leve e rápido primeiro (~400 tokens por sinopse); os demais só como reserva. */
        val MODELS = listOf("openai/gpt-oss-20b", "qwen/qwen3.8-27b", "openai/gpt-oss-120b")
        private const val URL = "https://api.groq.com/openai/v1/chat/completions"
        private const val TAG = "Groq"
        private val ALLOWED_STATUS = setOf("EM ANDAMENTO", "COMPLETO", "BLACK LABEL", "CLÁSSICO")
        private val TERM_SYSTEM =
            "Você explica palavras e trechos de livros no contexto em que aparecem. Responda SOMENTE um JSON com as chaves: " +
                "termo (string), classe_gramatical (substantivo, verbo, expressão…), significado (definição clara em português, " +
                "aplicada ao contexto do trecho), traducao (tradução natural para o idioma alvo, respeitando o tom), " +
                "observacao (nota breve sobre gíria, termo técnico ou nuance; string vazia se não houver). Nunca invente."
        private const val SYSTEM =
            "Você cataloga quadrinhos, mangás e livros. Responda SOMENTE um JSON com as chaves: " +
                "clean_title, authors (string), synopsis (PT-BR, até 400 caracteres, sem spoilers), release_period, " +
                "status (EM ANDAMENTO|COMPLETO|BLACK LABEL|CLÁSSICO), genres (até 4 strings), " +
                "series_name (nome da série/saga só se a obra for um volume de série; senão string vazia), " +
                "series_index (número de ordem como texto, ex. \"2\" ou \"2.5\"; senão string vazia). " +
                "Se não souber algo, use string vazia. Nunca invente."
        private const val SERIES_SYSTEM =
            "Você identifica se livros pertencem a uma série/saga literária publicada. Responda SOMENTE um JSON " +
                "{\"items\":[{\"i\":1,\"series_name\":\"\",\"series_index\":\"\"}]} com um item por livro numerado. " +
                "series_name = nome oficial da série como publicado em português do Brasil (ex.: \"O Senhor dos Anéis\", " +
                "\"Harry Potter\"), idêntico em todos os volumes da mesma série; series_index = número do volume na ordem " +
                "de leitura (\"1\", \"2.5\"). Livro avulso ou dúvida: strings vazias. Nunca invente."
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    val isConfigured: Boolean get() = BuildConfig.GROQ_API_KEY.isNotBlank()

    @Volatile private var modelIndex = 0

    private class ModelUnavailable : Exception()

    suspend fun generate(input: GroqInput): GroqMetadata = withContext(Dispatchers.IO) {
        if (!isConfigured) throw GroqFailure.NotConfigured()
        val user = buildString {
            append("Obra: ").append(input.title).append('\n')
            if (input.publisher.isNotBlank()) append("Editora: ").append(input.publisher).append('\n')
            append("Tipo: ").append(if (input.isBook) "Livro" else "HQ/Mangá").append('\n')
            if (input.sampleFiles.isNotEmpty()) append("Arquivos: ").append(input.sampleFiles.take(3).joinToString("; "))
        }
        parse(chatWithFallback(SYSTEM, user, maxTokens = 700))
    }

    /**
     * Série/saga de vários livros numa chamada só (economiza TPM e a IA vê os volumes juntos, então
     * dá o mesmo nome a todos). [known] = sagas já usadas na biblioteca, para reaproveitar o nome exato.
     * Devolve índice do item (1..n) -> pista; itens avulsos ou desconhecidos ficam de fora.
     */
    suspend fun detectSeries(books: List<SeriesQuery>, known: List<String>): Map<Int, BookSeriesHint> = withContext(Dispatchers.IO) {
        if (!isConfigured) throw GroqFailure.NotConfigured()
        val user = buildString {
            if (known.isNotEmpty()) append("Séries já usadas (reaproveite o nome exato): ").append(known.take(40).joinToString("; ")).append('\n')
            books.forEachIndexed { i, b ->
                append(i + 1).append(". ").append(b.title)
                if (b.authors.isNotBlank()) append(" — ").append(b.authors)
                append('\n')
            }
        }
        parseSeries(chatWithFallback(SERIES_SYSTEM, user, maxTokens = 400 + books.size * 60), books.size)
    }

    private fun parseSeries(raw: String, n: Int): Map<Int, BookSeriesHint> {
        try {
            val items = contentOf(raw)["items"] as? JsonArray ?: throw GroqFailure.Invalid()
            val out = HashMap<Int, BookSeriesHint>()
            for (el in items) {
                val o = el as? JsonObject ?: continue
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val i = s("i").toIntOrNull()?.takeIf { it in 1..n } ?: continue
                val name = s("series_name").take(120)
                if (name.isBlank()) continue
                out[i] = BookSeriesHint(name, s("series_index").replace(',', '.').toFloatOrNull())
            }
            return out
        } catch (e: GroqFailure) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Resposta de séries fora do formato esperado.")
            throw GroqFailure.Invalid()
        }
    }

    /**
     * Significado (no contexto do trecho) e tradução de uma palavra/expressão selecionada no leitor.
     * Uma única chamada traz os dois; leve (prompt curto, resposta curta) para responder rápido.
     */
    suspend fun explainTerm(term: String, context: String, targetLang: String): TermExplanation = withContext(Dispatchers.IO) {
        if (!isConfigured) throw GroqFailure.NotConfigured()
        val user = "Trecho selecionado: «$term»\nContexto: «$context»\nIdioma alvo: $targetLang"
        parseTerm(chatWithFallback(TERM_SYSTEM, user, maxTokens = 250), term)
    }

    /** Tenta os modelos em ordem; troca automaticamente quando a Groq aposenta um deles. */
    private fun chatWithFallback(system: String, user: String, maxTokens: Int): String {
        var i = modelIndex
        while (i < MODELS.size) {
            try {
                val raw = call(MODELS[i], system, user, maxTokens)
                modelIndex = i
                return raw
            } catch (e: ModelUnavailable) {
                Log.w(TAG, "Modelo ${MODELS[i]} indisponível na Groq; tentando o próximo.")
                i++
            }
        }
        throw GroqFailure.Invalid()
    }

    /** Resposta bruta da API (JSON completo); quem chama interpreta o conteúdo. */
    private fun call(model: String, system: String, user: String, maxTokens: Int): String {
        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0.2)
            // Modelos com raciocínio gastam tokens antes da resposta: folga + esforço baixo.
            put("max_completion_tokens", maxTokens)
            if (model.startsWith("openai/gpt-oss")) put("reasoning_effort", "low")
            put("response_format", buildJsonObject { put("type", "json_object") })
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            })
        }.toString().toRequestBody("application/json".toMediaType())

        val req = Request.Builder().url(URL)
            .header("Authorization", "Bearer ${BuildConfig.GROQ_API_KEY}")
            .post(body).build()

        val text = try {
            http.newCall(req).execute().use { resp ->
                val payload = resp.body?.string().orEmpty()
                when {
                    resp.code == 429 -> throw GroqFailure.RateLimited(
                        resp.header("retry-after")?.toDoubleOrNull()?.let { (it * 1000).toLong() },
                    )
                    resp.code == 404 || (resp.code == 400 && "model" in payload.lowercase() &&
                        ("decommission" in payload || "not found" in payload || "does not exist" in payload)) ->
                        throw ModelUnavailable()
                    resp.code == 401 || resp.code == 403 -> {
                        Log.w(TAG, "Chave da Groq recusada (HTTP ${resp.code}).")
                        throw GroqFailure.Invalid()
                    }
                    !resp.isSuccessful -> {
                        // Só no logcat (código + início da mensagem); a UI recebe texto amigável.
                        Log.w(TAG, "Groq HTTP ${resp.code}: ${payload.take(300)}")
                        throw GroqFailure.Invalid()
                    }
                    else -> payload
                }
            }
        } catch (e: IOException) {
            throw GroqFailure.Network()
        }
        return text
    }

    /** Conteúdo JSON devolvido pelo modelo, dentro do envelope da API. */
    private fun contentOf(raw: String): JsonObject {
        val content = json.parseToJsonElement(raw).jsonObject["choices"]!!.jsonArray[0]
            .jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        return json.parseToJsonElement(content.trim().removePrefix("```json").removeSuffix("```")).jsonObject
    }

    private fun parseTerm(raw: String, term: String): TermExplanation {
        try {
            val o = contentOf(raw)
            fun s(k: String): String = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val meaning = s("significado")
            val translation = s("traducao")
            if (meaning.isBlank() && translation.isBlank()) throw GroqFailure.Invalid()
            return TermExplanation(
                term = s("termo").ifBlank { term },
                grammaticalClass = s("classe_gramatical"),
                meaning = meaning.take(400),
                translation = translation.take(300),
                note = s("observacao").take(200),
            )
        } catch (e: GroqFailure) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Resposta de explicação fora do formato esperado.")
            throw GroqFailure.Invalid()
        }
    }

    private fun parse(raw: String): GroqMetadata {
        try {
            val content = json.parseToJsonElement(raw).jsonObject["choices"]!!.jsonArray[0]
                .jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
            val o: JsonObject = json.parseToJsonElement(content.trim().removePrefix("```json").removeSuffix("```")).jsonObject
            // Aceita string ou lista (alguns modelos devolvem autores/gêneros como array).
            fun s(k: String): String = when (val v = o[k]) {
                is JsonPrimitive -> v.contentOrNull?.trim().orEmpty()
                is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
                else -> ""
            }
            val synopsis = s("synopsis")
            if (synopsis.isBlank()) throw GroqFailure.Invalid()
            val status = s("status").uppercase().let { if (it in ALLOWED_STATUS) it else "EM ANDAMENTO" }
            val genres = when (val g = o["genres"]) {
                is JsonArray -> g.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                is JsonPrimitive -> g.contentOrNull.orEmpty().split(',').map { it.trim() }
                else -> emptyList()
            }.filter { it.isNotEmpty() }.take(4)
            val seriesIndex = s("series_index").replace(',', '.').toFloatOrNull()
            return GroqMetadata(
                s("clean_title"), s("authors"), synopsis.take(600), s("release_period"), status, genres,
                seriesName = s("series_name").take(120), seriesIndex = seriesIndex,
            )
        } catch (e: GroqFailure) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Resposta da Groq fora do formato esperado.")
            throw GroqFailure.Invalid()
        }
    }
}

/**
 * Fila SEQUENCIAL da Groq: um pedido por vez (Mutex FIFO), intervalo mínimo entre chamadas
 * (rate-limit) e exponential backoff em HTTP 429 (respeitando `retry-after`).
 */
@Singleton
class GroqQueue @Inject constructor(private val client: GroqClient) {
    private val lock = Mutex()
    private var lastCallAt = 0L

    val isConfigured: Boolean get() = client.isConfigured

    suspend fun generate(input: GroqInput): Result<GroqMetadata> = lock.withLock { run { client.generate(input) } }

    /** Série de vários livros numa chamada (fila de fundo, mesmo rate-limit/backoff das sinopses). */
    suspend fun detectSeries(books: List<SeriesQuery>, known: List<String>): Result<Map<Int, BookSeriesHint>> =
        lock.withLock { run { client.detectSeries(books, known) } }

    /** Consultas do leitor em andamento: enquanto > 0, a fila de fundo (sinopses) espera. */
    private val interactive = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * P0 (Plano §7.2): pedido interativo do leitor fura a fila — não pega o lock e faz a
     * geração em lote esperar até terminar.
     */
    suspend fun <T> interactive(block: suspend () -> T): T {
        interactive.incrementAndGet()
        try {
            return block()
        } finally {
            interactive.decrementAndGet()
            lastCallAt = System.currentTimeMillis()
        }
    }

    private suspend fun <T> run(call: suspend () -> T): Result<T> {
        var backoff = 2_000L
        var attempt = 0
        while (true) {
            // Leitor consultando a IA: o lote espera para não disputar a cota.
            while (interactive.get() > 0) delay(300)
            val wait = MIN_INTERVAL_MS - (System.currentTimeMillis() - lastCallAt)
            if (wait > 0) delay(wait)
            try {
                val r = call()
                lastCallAt = System.currentTimeMillis()
                return Result.success(r)
            } catch (e: GroqFailure.RateLimited) {
                lastCallAt = System.currentTimeMillis()
                if (++attempt > MAX_RETRIES) return Result.failure(e)
                delay(maxOf(e.retryAfterMs ?: 0L, backoff))
                backoff = minOf(backoff * 2, 60_000L)
            } catch (e: GroqFailure.Invalid) {
                lastCallAt = System.currentTimeMillis()
                if (++attempt > 1) return Result.failure(e) // 1 nova tentativa para JSON inválido
            } catch (e: GroqFailure) {
                return Result.failure(e)
            }
        }
    }

    private companion object {
        const val MIN_INTERVAL_MS = 2_500L // ~24 req/min, abaixo do limite do plano gratuito
        const val MAX_RETRIES = 5
    }
}
