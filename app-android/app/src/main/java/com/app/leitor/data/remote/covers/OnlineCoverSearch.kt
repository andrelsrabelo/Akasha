package com.app.leitor.data.remote.covers

import android.util.Log
import com.app.leitor.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton

/** Consulta para a busca de capa: vem da análise de metadados (Groq/Supabase), do EPUB ou do nome da pasta. */
data class CoverQuery(val title: String, val author: String?, val isBook: Boolean, val isbn: String? = null)

/** Capa candidata mostrada no seletor. [thumbUrl] para a grade; [url] é a imagem grande que será salva. */
data class CoverCandidate(
    val title: String,
    val author: String,
    val source: String,
    val thumbUrl: String,
    val url: String,
    val language: String = "",
    /** ISBN-13/10 normalizado (só dígitos e X), quando a fonte informa; usado no ranqueamento. */
    val isbn: String? = null,
)

/** Resultado da busca livre: candidatas + avisos de fontes que falharam (ex.: cota do Google). */
data class CoverSearchResult(val candidates: List<CoverCandidate>, val problems: List<String>)

/** Dicas extraídas de nomes de arquivos reais (ex.: Z-Library, Calibre, "Autor - Título", "Série 2 Subtítulo"). */
data class ParsedBookHint(
    val primaryTitle: String,
    val titleVariants: List<String>,
    val author: String?,
    val isbn: String?,
)

private class HttpStatusException(val code: Int) : IllegalStateException("HTTP $code")

/**
 * Procura capas na internet com foco prioritário em edições brasileiras (PT-BR):
 * 1) Apple Books Brasil (`country=br`, `lang=pt_br`, `entity=ebook`, sem cota);
 * 2) Google Books restrito ao português (`langRestrict=pt`) + resgate de ISBN brasileiro na BrasilAPI (CBL / Mercado Editorial);
 * 3) Open Library priorizando `language:por`;
 * 4) Reserva internacional apenas quando houver casamento forte de título/autor.
 */
@Singleton
class OnlineCoverSearch @Inject constructor(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Busca automática (melhor resultado único, priorizando capas em PT-BR). */
    suspend fun find(q: CoverQuery): String? = withContext(Dispatchers.IO) {
        val hint = parseBookHint(q.title, q.author)
        val mainTitle = hint.primaryTitle
        if (mainTitle.length < 2) return@withContext null
        val author = hint.author
        val isbn = q.isbn?.filter { it.isDigit() || it == 'X' || it == 'x' }?.takeIf { it.length == 10 || it.length == 13 } ?: hint.isbn

        // 0) Se já temos ISBN explícito (ex.: metadado do EPUB ou nome do arquivo), tenta BrasilAPI (CBL/Mercado Editorial) e Google Books direto.
        if (isbn != null) {
            runCatching { brasilApiIsbn(isbn) }.getOrNull()?.let { return@withContext it.url }
            runCatching { googleBooks("isbn:$isbn", 5, langRestrict = null) }.getOrNull()
                ?.firstOrNull()?.let { return@withContext it.url }
        }

        val variants = hint.titleVariants.ifEmpty { listOf(mainTitle) }

        // 1) Apple Books Brasil (sem cota, capas 900x900 de editoras brasileiras)
        val appleTerms = LinkedHashSet<String>().apply {
            for (v in variants.take(3)) {
                if (author != null) add("$v $author")
                add(v)
            }
        }
        for (term in appleTerms.take(4)) {
            val list = runCatching { appleBooks(term, 12) }
                .onFailure { Log.w(TAG, "Apple Books: ${it.message}") }
                .getOrNull().orEmpty()
            pickBest(list, variants, author, requirePtOrNeutral = q.isBook)?.let { return@withContext it.url }
        }

        // 2) Google Books em Português (langRestrict=pt) + resgate de ISBN brasileiro (97885/97865) via BrasilAPI
        val missingCoverIsbns = LinkedHashSet<String>()
        val googleQueries = LinkedHashSet<String>().apply {
            for (v in variants.take(2)) {
                if (author != null) add("$v $author")
                add(v)
            }
        }
        for (gq in googleQueries.take(3)) {
            val (list, isbnsWithoutCover) = runCatching { googleBooksWithIsbns(gq, 10, langRestrict = if (q.isBook) "pt" else null) }
                .onFailure { Log.w(TAG, "Google Books PT: ${it.message}") }
                .getOrNull() ?: (emptyList<CoverCandidate>() to emptyList())
            missingCoverIsbns += isbnsWithoutCover
            pickBest(list, variants, author, requirePtOrNeutral = false)?.let { return@withContext it.url }
        }

        // 2b) Muitos livros nacionais têm ficha e ISBN (97885/97865) no Google Books, mas sem miniatura liberada:
        // busca a capa na CBL / Mercado Editorial pela BrasilAPI.
        for (brIsbn in missingCoverIsbns.take(2)) {
            runCatching { brasilApiIsbn(brIsbn) }.getOrNull()?.let { cand ->
                if (variants.any { matchesBook(it, cand.title, author, cand.author) } || cand.title.isBlank()) {
                    return@withContext cand.url
                }
            }
        }

        // 3) Open Library priorizando português (language:por)
        if (q.isBook) {
            for (v in variants.take(2)) {
                val ptQuery = buildString {
                    append(v)
                    if (author != null) append(' ').append(author)
                    append(" language:por")
                }
                val olPt = runCatching { openLibrary(null, null, 8, free = ptQuery) }
                    .onFailure { Log.w(TAG, "Open Library PT: ${it.message}") }
                    .getOrNull().orEmpty()
                pickBest(olPt, variants, author, requirePtOrNeutral = false)?.let { return@withContext it.url }
            }
        }

        // 4) Reserva sem restrição de idioma (útil para livros em inglês ou HQs importadas)
        for (v in variants.take(2)) {
            val gq = if (author != null) "$v $author" else v
            val gGlobal = runCatching { googleBooks(gq, 8, langRestrict = null) }.getOrNull().orEmpty()
            pickBest(gGlobal, variants, author, requirePtOrNeutral = false)?.let { return@withContext it.url }

            val olGlobal = runCatching { openLibrary(v, author, 8) }.getOrNull().orEmpty()
            pickBest(olGlobal, variants, author, requirePtOrNeutral = false)?.let { return@withContext it.url }
        }
        null
    }

    /** Busca livre para o seletor de capas: todas as fontes em paralelo, ordenando PT-BR primeiro. */
    suspend fun search(query: String): CoverSearchResult = withContext(Dispatchers.IO) {
        val q = query.replace(Regex("\\s+"), " ").trim()
        if (q.length < 2) return@withContext CoverSearchResult(emptyList(), emptyList())
        val hint = parseBookHint(q, null)
        val altClean = listOfNotNull(hint.primaryTitle.takeIf { it.isNotBlank() }, hint.author)
            .joinToString(" ").trim()
            .takeIf { it.length >= 2 && norm(it) != norm(q) }

        val directIsbn = Regex("\\b(97[89]\\d{10}|\\d{9}[\\dXx])\\b").find(q.replace("-", ""))?.groupValues?.get(1)

        coroutineScope {
            val apple = async {
                runCatching {
                    val first = appleBooks(q, 25)
                    if (first.size >= 3 || altClean == null) first
                    else (first + appleBooks(altClean, 20)).distinctBy { it.url }
                }
            }
            val googlePt = async {
                runCatching {
                    val (first, isbns) = googleBooksWithIsbns(q, 20, langRestrict = "pt")
                    val extra = if (first.size < 3 && altClean != null) {
                        googleBooksWithIsbns(altClean, 15, langRestrict = "pt")
                    } else (emptyList<CoverCandidate>() to emptyList())
                    val rescued = (isbns + extra.second).distinct().take(3).mapNotNull { id ->
                        runCatching { brasilApiIsbn(id) }.getOrNull()
                    }
                    (first + extra.first + rescued).distinctBy { it.url }
                }
            }
            val googleAny = async { runCatching { googleBooks(altClean ?: q, 15, langRestrict = null) } }
            val olPt = async { runCatching { openLibrary(null, null, 12, free = "${altClean ?: q} language:por") } }
            val olAny = async { runCatching { openLibrary(null, null, 15, free = altClean ?: q) } }
            val isbnJob = async {
                if (directIsbn != null) runCatching { listOfNotNull(brasilApiIsbn(directIsbn)) } else Result.success(emptyList())
            }

            val problems = ArrayList<String>()
            val ptPreferred = ArrayList<CoverCandidate>()
            val fallback = ArrayList<CoverCandidate>()

            isbnJob.await().onSuccess { ptPreferred += it }

            val appleRes = apple.await()
            appleRes.onSuccess { list ->
                val (pt, other) = list.partition { !looksForeignForPtQuery(q, it.title, it.language) }
                ptPreferred += pt
                fallback += other
            }.onFailure { recordProblem("Apple Books", it, problems) }

            val gPtRes = googlePt.await()
            val gAnyRes = googleAny.await()
            if (gPtRes.isSuccess || gAnyRes.isSuccess) {
                ptPreferred += gPtRes.getOrDefault(emptyList())
                val anyList = gAnyRes.getOrDefault(emptyList())
                val (pt, other) = anyList.partition { it.language.startsWith("pt", ignoreCase = true) }
                ptPreferred += pt
                fallback += other
            } else {
                gPtRes.exceptionOrNull()?.let { recordProblem("Google Books", it, problems) }
            }

            val olPtRes = olPt.await()
            val olAnyRes = olAny.await()
            if (olPtRes.isSuccess || olAnyRes.isSuccess) {
                ptPreferred += olPtRes.getOrDefault(emptyList())
                fallback += olAnyRes.getOrDefault(emptyList())
            } else {
                olAnyRes.exceptionOrNull()?.let { recordProblem("Open Library", it, problems) }
            }

            val rankedPt = ptPreferred.sortedByDescending { relevanceScore(hint, it) }
            val rankedOther = fallback.sortedByDescending { relevanceScore(hint, it) }
            val combined = (rankedPt + rankedOther).distinctBy { it.url }
            CoverSearchResult(combined, problems.distinct())
        }
    }

    private fun recordProblem(name: String, e: Throwable, out: MutableList<String>) {
        out += when ((e as? HttpStatusException)?.code) {
            429 -> "$name: limite de consultas atingido"
            null -> "$name: sem resposta"
            else -> "$name: erro ${(e as HttpStatusException).code}"
        }
    }

    // ------------------------------------------------------------------ Fontes

    private fun appleBooks(term: String, limit: Int): List<CoverCandidate> {
        val cleanTerm = sanitizeQuery(term)
        if (cleanTerm.length < 2) return emptyList()
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", cleanTerm)
            .addQueryParameter("media", "ebook")
            .addQueryParameter("entity", "ebook")
            .addQueryParameter("country", "br")
            .addQueryParameter("lang", "pt_br")
            .addQueryParameter("limit", limit.toString())
            .build()
        val results = getJson(url)["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { r ->
            val o = r.jsonObject
            val art = o.str("artworkUrl100") ?: o.str("artworkUrl60") ?: return@mapNotNull null
            CoverCandidate(
                title = o.str("trackName").orEmpty(),
                author = o.str("artistName").orEmpty(),
                source = "Apple Books · BR",
                thumbUrl = art.replace(Regex("\\d+x\\d+bb"), "300x300bb"),
                url = art.replace(Regex("\\d+x\\d+bb"), "900x900bb"),
                language = "pt-BR",
            )
        }
    }

    private fun googleBooks(q: String, max: Int, langRestrict: String?): List<CoverCandidate> =
        googleBooksWithIsbns(q, max, langRestrict).first

    private fun googleBooksWithIsbns(q: String, max: Int, langRestrict: String?): Pair<List<CoverCandidate>, List<String>> {
        val sanitized = sanitizeQuery(q)
        if (sanitized.length < 2) return emptyList<CoverCandidate>() to emptyList()
        fun build(key: String?): HttpUrl = "https://www.googleapis.com/books/v1/volumes".toHttpUrl().newBuilder()
            .addQueryParameter("q", sanitized)
            .addQueryParameter("maxResults", max.coerceIn(1, 40).toString())
            .addQueryParameter("printType", "books")
            .apply {
                if (!langRestrict.isNullOrBlank()) addQueryParameter("langRestrict", langRestrict)
                if (!key.isNullOrBlank()) addQueryParameter("key", key)
            }
            .build()
        val key = BuildConfig.GOOGLE_BOOKS_API_KEY.ifBlank { BuildConfig.GDRIVE_API_KEY }
        val root = try {
            getJson(build(key))
        } catch (e: HttpStatusException) {
            // Chave sem a Books API ativada (400/403): tenta sem chave.
            if (key.isNotBlank() && (e.code == 400 || e.code == 403)) getJson(build(null)) else throw e
        }
        val items = root["items"] as? JsonArray ?: return emptyList<CoverCandidate>() to emptyList()
        val candidates = ArrayList<CoverCandidate>()
        val isbnsWithoutCover = ArrayList<String>()
        for (item in items) {
            val v = item.jsonObject["volumeInfo"]?.jsonObject ?: continue
            val title = listOfNotNull(v.str("title"), v.str("subtitle")?.takeIf { it.isNotBlank() }).joinToString(": ")
            val author = (v["authors"] as? JsonArray)?.joinToString(", ") { it.jsonPrimitive.content }.orEmpty()
            val lang = v.str("language").orEmpty()
            val links = v["imageLinks"]?.jsonObject
            val raw = links?.let {
                listOf("extraLarge", "large", "medium", "small", "thumbnail", "smallThumbnail")
                    .firstNotNullOfOrNull { k -> it[k]?.jsonPrimitive?.contentOrNull }
            }
            if (raw == null) {
                extractBrazilianIsbn(v)?.let { isbnsWithoutCover += it }
                continue
            }
            val clean = raw.replace("http://", "https://").replace("&edge=curl", "")
            val hiRes = if ("/books/publisher/content" in clean) {
                clean.replace(Regex("zoom=\\d"), "zoom=1") + "&fife=w800"
            } else {
                clean.replace(Regex("zoom=\\d"), "zoom=1")
            }
            val isPt = lang.startsWith("pt", ignoreCase = true)
            candidates += CoverCandidate(
                title = title,
                author = author,
                source = if (isPt) "Google Books · PT-BR" else "Google Books",
                thumbUrl = clean,
                url = hiRes,
                language = lang,
                isbn = isbnOf(v),
            )
        }
        return candidates to isbnsWithoutCover
    }

    /** Primeiro ISBN-13 (preferido) ou ISBN-10 do volume, normalizado. */
    private fun isbnOf(volumeInfo: JsonObject): String? {
        val values = (volumeInfo["industryIdentifiers"] as? JsonArray).orEmpty()
            .mapNotNull { it.jsonObject.str("identifier")?.filter { ch -> ch.isDigit() || ch == 'X' || ch == 'x' } }
        return values.firstOrNull { it.length == 13 } ?: values.firstOrNull { it.length == 10 }
    }

    private fun extractBrazilianIsbn(volumeInfo: JsonObject): String? {
        val ids = volumeInfo["industryIdentifiers"] as? JsonArray ?: return null
        val values = ids.mapNotNull { it.jsonObject.str("identifier")?.filter { ch -> ch.isDigit() || ch == 'X' || ch == 'x' } }
        // 97885 e 97865 são os prefixos oficiais do ISBN no Brasil (CBL).
        return values.firstOrNull { it.startsWith("97885") || it.startsWith("97865") }
            ?: values.firstOrNull { it.length == 13 || it.length == 10 }
    }

    /** BrasilAPI ISBN v1: consulta CBL, Mercado Editorial e Open Library para edições brasileiras. */
    private fun brasilApiIsbn(isbn: String): CoverCandidate? {
        val clean = isbn.filter { it.isDigit() || it == 'X' || it == 'x' }
        if (clean.length != 10 && clean.length != 13) return null
        val url = "https://brasilapi.com.br/api/isbn/v1/$clean".toHttpUrl()
        val o = getJson(url)
        val cover = o.str("cover_url")?.takeIf { it.startsWith("http") }?.replace("http://", "https://") ?: return null
        val title = listOfNotNull(o.str("title"), o.str("subtitle")?.takeIf { it.isNotBlank() }).joinToString(": ")
        val authors = (o["authors"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }?.joinToString(", ").orEmpty()
        return CoverCandidate(
            title = title,
            author = authors,
            source = "Catálogo ISBN · BR",
            thumbUrl = cover,
            url = cover,
            language = "pt-BR",
            isbn = clean,
        )
    }

    private fun openLibrary(title: String?, author: String?, limit: Int, free: String? = null): List<CoverCandidate> {
        val url = "https://openlibrary.org/search.json".toHttpUrl().newBuilder()
            .apply {
                if (free != null) addQueryParameter("q", sanitizeQuery(free))
                if (title != null) addQueryParameter("title", sanitizeQuery(title))
                if (author != null) addQueryParameter("author", sanitizeQuery(author))
            }
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("fields", "title,cover_i,author_name,language")
            .build()
        val docs = getJson(url)["docs"] as? JsonArray ?: return emptyList()
        return docs.mapNotNull { d ->
            val o = d.jsonObject
            val id = o["cover_i"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: return@mapNotNull null
            val langs = (o["language"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val isPt = langs.any { it.equals("por", true) || it.startsWith("pt", true) }
            CoverCandidate(
                title = o.str("title").orEmpty(),
                author = (o["author_name"] as? JsonArray)?.joinToString(", ") { it.jsonPrimitive.content }.orEmpty(),
                source = if (isPt) "Open Library · PT" else "Open Library",
                thumbUrl = "https://covers.openlibrary.org/b/id/$id-M.jpg",
                url = "https://covers.openlibrary.org/b/id/$id-L.jpg?default=false",
                language = if (isPt) "pt" else langs.firstOrNull().orEmpty(),
            )
        }
    }

    private fun JsonObject.str(key: String): String? = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun getJson(url: HttpUrl): JsonObject {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.4")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpStatusException(resp.code)
            return json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
        }
    }

    /** Escolhe a melhor candidata da lista pelo ranqueamento (limiar mínimo; null = usar capa embutida). */
    private fun pickBest(
        list: List<CoverCandidate>,
        wantedVariants: List<String>,
        expectedAuthor: String?,
        requirePtOrNeutral: Boolean,
    ): CoverCandidate? {
        val primary = wantedVariants.firstOrNull().orEmpty()
        val ctx = RankContext(wantedVariants, expectedAuthor, isbn = null)
        val eligible = list.filter { cand ->
            !requirePtOrNeutral || !looksForeignForPtQuery(primary, cand.title, cand.language)
        }
        return CoverRanking.best(eligible, ctx)
    }

    private fun relevanceScore(hint: ParsedBookHint, c: CoverCandidate): Int =
        CoverRanking.score(c, RankContext(hint.titleVariants.ifEmpty { listOf(hint.primaryTitle) }, hint.author, hint.isbn))

    companion object {
        private const val TAG = "OnlineCover"
        const val USER_AGENT = "AkashaReader/1.1 (Android; leitor pessoal)"

        private val FILE_EXT_RE = Regex("\\.(epub|pdf|mobi|azw3?|prc|fb2|cbz|cbr|zip|rar|djvu?|txt)$", RegexOption.IGNORE_CASE)
        private val PAREN_GROUP_RE = Regex("\\(([^)]*)\\)|\\[([^]]*)]")
        private val VOLUME_SUFFIX_RE = Regex(
            "(?:\\s*[-–—:,]\\s*|\\s+)\\b(?:vol(?:ume)?\\.?|livro|tomo|parte|ed(?:i[cç][aã]o)?\\.?|book)\\s*(?:livro\\s*)?(?:#?\\d+|[ivxlcdm]+)(?:\\s*de\\s*\\d+)?\\b",
            RegexOption.IGNORE_CASE,
        )
        private val SERIES_MID_NUM_RE = Regex("^(.{3,}?)\\s+#?(\\d{1,2})\\s+([A-ZÀ-Ú0-9].{2,})$")
        private val LEADING_NUM_RE = Regex("^(?:#?\\d{1,3}\\s*[-–—.)]\\s*)+")
        private val ISBN_RE = Regex("\\b(97[89]\\d{10}|\\d{9}[\\dXx])\\b")

        private val NOISE_PAREN_WORDS = setOf(
            "z-library", "zlib", "z-lib", "1lib", "annas-archive", "libgen", "lelivros", "elivros",
            "dlivros", "doceru", "pdfdrive", "epub", "mobi", "azw3", "pdf", "cbr", "cbz",
            "retail", "digital", "scan", "ocr", "pt-br", "ptbr", "portugues", "traducao",
            "ilustrado", "revista", "atualizada", "ampliada", "bolso", "capa", "brochura",
            "volume", "vol", "livro", "tomo", "parte", "edicao", "colecao", "serie", "saga", "trilogia",
            "editora",
        )

        private val TITLE_STOPWORDS = setOf(
            "o", "a", "os", "as", "um", "uma", "uns", "umas", "de", "da", "do", "das", "dos",
            "e", "em", "no", "na", "nos", "nas", "por", "para", "com", "sem", "sob", "sobre",
            "the", "of", "and", "in", "to", "for", "on", "an",
            "vol", "volume", "livro", "tomo", "parte", "edicao", "ed", "cap", "capitulo", "book",
        )

        private val AUTHOR_TITLE_PREFIXES = setOf(
            "dr", "dra", "prof", "pe", "padre", "frei", "dom", "sir", "st", "sao",
            "babalorixa", "ialorixa", "pai", "mae", "mestre", "pastor", "bispo", "rabino",
        )

        private val ENGLISH_INDICATORS = setOf("the", "and", "of", "with", "edition", "novel", "tales", "chronicles")
        private val PT_INDICATORS = setOf("dos", "das", "uma", "para", "pelo", "pela", "seu", "seus", "sua", "suas", "misterios", "memorias", "cronicas")

        private fun stripAccents(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

        internal fun norm(s: String): String =
            stripAccents(s).lowercase().replace(Regex("[^a-z0-9]+"), " ").replace(Regex("\\s+"), " ").trim()

        /** Remove hífens soltos que o Google Books interpreta como operador booleano NOT (`-palavra`). */
        internal fun sanitizeQuery(q: String): String = q
            .replace(Regex("\\s+[-–—]+\\s+"), " ")
            .replace(Regex("(?<=^|\\s)[-–—]+(?=\\S)"), " ")
            .replace(Regex("[\\[\\]()\"“”]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        private fun significantTokens(s: String): List<String> =
            norm(s).split(' ').filter { w -> w.length >= 2 && w !in TITLE_STOPWORDS && !w.all { it.isDigit() } }

        /** O título encontrado contém (ou está contido em) o procurado, ou compartilha os tokens principais. */
        fun matches(wanted: String, found: String?): Boolean = matchesBook(wanted, found, null, null)

        /**
         * Compara título e autor tolerando pontuação, subtítulos e números de volume no meio do nome
         * (ex.: `"O Senhor dos Anéis 2 As Duas Torres"` casa com `"O Senhor dos Anéis: As Duas Torres"`).
         */
        fun matchesBook(wantedTitle: String, foundTitle: String?, expectedAuthor: String?, foundAuthor: String?): Boolean {
            if (foundTitle.isNullOrBlank()) return false
            val a = norm(wantedTitle)
            val b = norm(foundTitle)
            if (a.isEmpty() || b.isEmpty()) return false

            val titleOk = if (b.contains(a) || a.contains(b)) {
                true
            } else {
                val wa = significantTokens(wantedTitle)
                val fb = significantTokens(foundTitle)
                if (wa.isEmpty() || fb.isEmpty()) false
                else {
                    val fbSet = fb.toSet()
                    val overlap = wa.count { it in fbSet }
                    val ratioWanted = overlap.toFloat() / wa.size
                    val minRatio = if (wa.size <= 2) 1f else 0.65f
                    // Também aceita quando a obra encontrada é o subtítulo exato (2+ palavras significativas) contido no arquivo.
                    val subtitleExact = fb.size >= 2 && fb.all { it in wa.toSet() }
                    ratioWanted >= minRatio || subtitleExact
                }
            }
            if (!titleOk) return false

            if (!expectedAuthor.isNullOrBlank() && !foundAuthor.isNullOrBlank()) {
                if (!authorMatches(expectedAuthor, foundAuthor)) return false
            }
            return true
        }

        internal fun authorMatches(expected: String, found: String): Boolean {
            val expTokens = norm(expected).split(' ')
                .filter { it.length >= 3 && it !in TITLE_STOPWORDS && it !in AUTHOR_TITLE_PREFIXES }
            val fndTokens = norm(found).split(' ')
                .filter { it.length >= 3 && it !in TITLE_STOPWORDS && it !in AUTHOR_TITLE_PREFIXES }
                .toSet()
            if (expTokens.isEmpty() || fndTokens.isEmpty()) return true
            return expTokens.any { it in fndTokens }
        }

        private fun looksForeignForPtQuery(query: String, candidateTitle: String, candidateLang: String): Boolean {
            val lang = candidateLang.lowercase()
            if (lang.isNotEmpty() && !lang.startsWith("pt") && lang != "por" && lang != "und") {
                // Só bloqueia se a busca parece estar em português (acentos ou palavras PT).
                val qWords = norm(query).split(' ').toSet()
                val hasPtHint = query.any { it.code > 127 } || qWords.any { it in PT_INDICATORS || it in setOf("do", "da", "dos", "das", "no", "na") }
                if (hasPtHint) return true
            }
            val qWords = norm(query).split(' ').toSet()
            val cWords = norm(candidateTitle).split(' ').toSet()
            val queryLooksEnglish = qWords.any { it in ENGLISH_INDICATORS }
            if (!queryLooksEnglish && cWords.count { it in ENGLISH_INDICATORS } >= 2) return true
            return false
        }

        /**
         * Extrai título limpo, variantes de busca, autor (inclusive quando vem entre parênteses no padrão
         * Z-Library/Calibre, ex.: `Título (Autor, Tradutor) (Z-Library)`) e ISBN.
         */
        fun parseBookHint(rawTitle: String, rawAuthor: String?): ParsedBookHint {
            val withoutExt = rawTitle.replace(FILE_EXT_RE, "").replace('_', ' ').trim()
            val isbn = ISBN_RE.find(withoutExt.replace("-", ""))?.groupValues?.get(1)

            var detectedAuthor: String? = rawAuthor
                ?.split(',', '&', ';', '/')
                ?.firstOrNull()?.trim()
                ?.takeIf { it.isNotBlank() && !it.contains("desconhecid", true) && !it.contains("equipe criativa", true) }

            for (m in PAREN_GROUP_RE.findAll(withoutExt)) {
                val inside = (m.groupValues[1].ifEmpty { m.groupValues[2] }).trim()
                if (inside.isBlank()) continue
                if (detectedAuthor == null && looksLikeAuthorGroup(inside)) {
                    detectedAuthor = inside.split(',', ';', '/').first().trim()
                        .replace(Regex("\\s+"), " ")
                }
            }

            var base = withoutExt
                .replace(PAREN_GROUP_RE, " ")
                .replace(LEADING_NUM_RE, "")
                .replace(VOLUME_SUFFIX_RE, " ")
                .replace(Regex("\\s+"), " ")
                .trim(' ', '-', '–', '—', ':', ',', '.')

            // Se o arquivo está em formato "Autor - Título" ou "Título - Autor", separa segmentos de ruído.
            val dashParts = base.split(Regex("\\s+[-–—]\\s+"))
                .map { it.replace(VOLUME_SUFFIX_RE, "").trim() }
                .filter { it.length >= 2 && !it.matches(Regex("^(?:editora\\b.*|#?\\d+)$", RegexOption.IGNORE_CASE)) }
            if (dashParts.size >= 2) {
                base = dashParts.joinToString(" ")
            }

            val variants = LinkedHashSet<String>()
            val midMatch = SERIES_MID_NUM_RE.matchEntire(base)
            if (midMatch != null) {
                val seriesPart = midMatch.groupValues[1].trim(' ', '-', '–', '—', ':')
                val subPart = midMatch.groupValues[3].trim(' ', '-', '–', '—', ':')
                // Ex.: "O Senhor dos Anéis 2 As Duas Torres" -> "O Senhor dos Anéis As Duas Torres" primeiro!
                variants += "$seriesPart $subPart"
                if (subPart.split(' ').size >= 2) variants += subPart
                variants += base
                if (seriesPart.split(' ').size >= 2) variants += seriesPart
            } else {
                if (base.isNotBlank()) variants += base
                if (dashParts.size == 2) {
                    if (detectedAuthor == null && looksLikeAuthorGroup(dashParts[0])) {
                        detectedAuthor = dashParts[0]
                        variants.clear()
                        variants += dashParts[1]
                        variants += base
                    } else if (detectedAuthor == null && looksLikeAuthorGroup(dashParts[1])) {
                        detectedAuthor = dashParts[1]
                        variants.clear()
                        variants += dashParts[0]
                        variants += base
                    } else {
                        variants += dashParts[0]
                        variants += dashParts[1]
                    }
                }
                val beforeColon = base.substringBefore(':').trim()
                if (beforeColon.length >= 4 && beforeColon != base) variants += beforeColon
            }

            val cleanAuthor = detectedAuthor?.let { cleanAuthorForSearch(it) }
            val primary = variants.firstOrNull()?.takeIf { it.isNotBlank() } ?: cleanTitle(rawTitle)
            return ParsedBookHint(
                primaryTitle = primary,
                titleVariants = variants.filter { it.length >= 2 }.toList(),
                author = cleanAuthor,
                isbn = isbn,
            )
        }

        private fun cleanAuthorForSearch(author: String): String? {
            val words = author.trim().split(Regex("\\s+"))
                .filter { w -> stripAccents(w).lowercase().trim('.') !in AUTHOR_TITLE_PREFIXES }
            val cleaned = (if (words.size >= 2) words.joinToString(" ") else author.trim())
            return cleaned.takeIf { it.length >= 3 }
        }

        private fun looksLikeAuthorGroup(s: String): Boolean {
            val lower = stripAccents(s).lowercase()
            if (lower.contains(".sk") || lower.contains(".org") || lower.contains(".com") || lower.contains(".br") || lower.contains("http")) return false
            if (s.any { it.isDigit() }) return false
            val tokens = lower.replace(Regex("[^a-z\\s,.;-]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.isEmpty() || tokens.size > 8) return false
            if (tokens.any { it in NOISE_PAREN_WORDS }) return false
            // Primeiro nome (antes de vírgula) precisa ter ao menos 2 palavras ou iniciais ("J.R.R. Tolkien", "George Orwell").
            val firstPerson = s.split(',', ';', '/').first().trim()
            val parts = firstPerson.split(Regex("[\\s.]+")).filter { it.isNotBlank() }
            return parts.size in 2..6 && firstPerson.any { it.isUpperCase() }
        }

        /** Tira ruído de nome de arquivo: extensão, tags de download, parênteses, volumes e numeração inicial. */
        fun cleanTitle(raw: String): String = parseBookHint(raw, null).primaryTitle.ifBlank {
            raw.replace(FILE_EXT_RE, "")
                .replace(PAREN_GROUP_RE, " ")
                .replace('_', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}
