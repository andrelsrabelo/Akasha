package com.app.leitor.data.repository

import com.app.leitor.data.local.db.dao.EditionDao
import com.app.leitor.data.local.db.dao.MetadataDao
import com.app.leitor.data.local.db.dao.SeriesDao
import com.app.leitor.data.local.db.entity.LibraryKind
import com.app.leitor.data.local.db.entity.SeriesMetadataEntity
import com.app.leitor.data.remote.groq.GroqFailure
import com.app.leitor.data.remote.groq.GroqInput
import com.app.leitor.data.remote.groq.GroqQueue
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import javax.inject.Inject
import javax.inject.Singleton

sealed interface MetaState {
    data object Idle : MetaState
    data object Loading : MetaState
    /** Mensagem amigável (nunca JSON cru). */
    data class Unavailable(val message: String) : MetaState
}

@Serializable
private data class MetaRow(
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("clean_title") val cleanTitle: String = "",
    val authors: String = "",
    val synopsis: String = "",
    @SerialName("release_period") val releasePeriod: String = "",
    val status: String = "",
    val genres: JsonElement? = null,
)

/** Escrita: `updated_at` fica a cargo do trigger do banco. */
@Serializable
private data class MetaWrite(
    @SerialName("series_slug") val seriesSlug: String,
    @SerialName("publisher_name") val publisherName: String,
    @SerialName("clean_title") val cleanTitle: String,
    val authors: String,
    val synopsis: String,
    @SerialName("release_period") val releasePeriod: String,
    val status: String,
    val genres: JsonElement,
    @SerialName("imprint_badge") val imprintBadge: String = "",
)

/**
 * Cascata de metadados/sinopse (economia da Groq):
 * 1) Room  ->  2) Supabase  ->  3) Groq (só se não existir nos dois).
 * O resultado da Groq é salvo no Room NA HORA e enviado ao Supabase (pendências reenviadas pelo sync).
 */
@Singleton
class MetadataRepository @Inject constructor(
    private val metadataDao: MetadataDao,
    private val seriesDao: SeriesDao,
    private val editionDao: EditionDao,
    private val supabase: SupabaseClient,
    private val groq: GroqQueue,
    private val covers: com.app.leitor.data.local.storage.CoverCache,
    private val encrypted: com.app.leitor.data.local.storage.ChunkedEncryptedStorage,
    private val sagaResolver: BookSagaResolver,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _states = MutableStateFlow<Map<String, MetaState>>(emptyMap())
    val states: StateFlow<Map<String, MetaState>> = _states.asStateFlow()

    private fun setState(slug: String, s: MetaState) = _states.update { it + (slug to s) }

    /** Andamento do "Atualizar metadados" em lote (Perfil). */
    data class Batch(val running: Boolean, val done: Int, val total: Int, val failed: Int, val current: String? = null)

    private val _batch = MutableStateFlow<Batch?>(null)
    val batch: StateFlow<Batch?> = _batch.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Busca metadados das séries de um tipo que ainda não têm sinopse (Room -> Supabase -> Groq).
     * Sequencial: a [GroqQueue] já faz rate-limit/backoff, então não estoura o TPM.
     */
    fun startBatch(kind: String) {
        if (_batch.value?.running == true) return
        scope.launch {
            val todo = seriesDao.listAll().filter { it.libraryKind == kind }
                .filter { metadataDao.get(it.slug)?.synopsis.isNullOrBlank() }
            var failed = 0
            _batch.value = Batch(true, 0, todo.size, 0)
            todo.forEachIndexed { i, s ->
                _batch.value = Batch(true, i, todo.size, failed, s.title)
                ensure(s.slug)
                if (_states.value[s.slug] is MetaState.Unavailable) failed++
            }
            // Livros: confere de novo as coleções pelos metadados (inclusive os já conferidos sem série).
            if (kind == LibraryKind.BOOKS) {
                runCatching {
                    sagaResolver.resolve(force = true) { d, t -> _batch.value = Batch(true, d, t, failed, "Coleções") }
                }
            }
            _batch.value = Batch(false, todo.size, todo.size, failed)
        }
    }

    /**
     * Metadados do `ComicInfo.xml` da 1ª ou 2ª edição (CBZ/ZIP local ou baixado). Só vale com sinopse;
     * série, roteirista/desenhista, ano e gêneros vêm junto.
     */
    private suspend fun comicInfoMetadata(slug: String): SeriesMetadataEntity? {
        val series = seriesDao.get(slug) ?: return null
        if (series.libraryKind == LibraryKind.BOOKS) return null
        val editions = editionDao.observeBySeries(slug).first()
            .filter { it.format.lowercase() == "cbz" || it.format.lowercase() == "zip" }
        for (e in editions.take(2)) {
            val ci = covers.probeComicInfo(e.sourceUri, encrypted, e.fileId) ?: continue
            val summary = ci.summary ?: continue
            return SeriesMetadataEntity(
                seriesSlug = slug,
                cleanTitle = ci.series ?: series.title,
                authors = listOfNotNull(ci.writer, ci.penciller).distinct().joinToString(", "),
                synopsis = summary,
                releasePeriod = ci.year.orEmpty(),
                status = "EM ANDAMENTO",
                genresJson = JsonArray(ci.genres.map { JsonPrimitive(it) }).toString(),
                updatedAt = System.currentTimeMillis(),
                isDirty = true,
            )
        }
        return null
    }

    /** "Atualizar" da série: ignora o cache (Room/Supabase) e gera de novo pela Groq, sobrescrevendo. */
    suspend fun refresh(slug: String) = ensure(slug, force = true)

    suspend fun ensure(slug: String, force: Boolean = false) {
        if (_states.value[slug] == MetaState.Loading) return // já em andamento

        // 1) Room
        val local = metadataDao.get(slug)
        if (!force && local != null && local.synopsis.isNotBlank()) { setState(slug, MetaState.Idle); return }

        setState(slug, MetaState.Loading)

        // 2) Supabase (cache global compartilhado com o app Web e outros aparelhos)
        val remote = if (force) null else runCatching { fetchRemote(slug) }.getOrNull()
        if (remote != null) {
            metadataDao.upsert(remote)
            setState(slug, MetaState.Idle)
            return
        }

        // 3) ComicInfo.xml embutido na HQ (arquivo já no aparelho): sinopse sem gastar cota da IA.
        //    "Atualizar" (force) pula esta etapa: a pessoa pediu uma nova geração.
        if (!force) {
            val fromFile = runCatching { comicInfoMetadata(slug) }.getOrNull()
            if (fromFile != null) {
                metadataDao.upsert(fromFile)
                runCatching { push(fromFile, seriesDao.get(slug)?.publisher.orEmpty()) }
                setState(slug, MetaState.Idle)
                return
            }
        }

        // 4) Groq — só chegamos aqui se não existe em nenhum dos anteriores
        if (!groq.isConfigured) { setState(slug, MetaState.Unavailable("Sinopse automática não configurada.")); return }
        val series = seriesDao.get(slug) ?: run { setState(slug, MetaState.Idle); return }
        val samples = editionDao.observeBySeries(slug).first().take(3).map { it.title.substringBeforeLast('.') }

        groq.generate(GroqInput(series.title, series.publisher, series.libraryKind == LibraryKind.BOOKS, samples))
            .onSuccess { g ->
                val entity = SeriesMetadataEntity(
                    seriesSlug = slug,
                    cleanTitle = g.cleanTitle.ifBlank { series.title },
                    authors = g.authors,
                    synopsis = g.synopsis,
                    releasePeriod = g.releasePeriod,
                    status = g.status,
                    genresJson = JsonArray(g.genres.map { JsonPrimitive(it) }).toString(),
                    updatedAt = System.currentTimeMillis(),
                    isDirty = true,
                )
                metadataDao.upsert(entity) // Room primeiro: nunca regera
                // Saga sugerida pela IA (3ª fonte do §3.2): só livros; não sobrescreve OPF/edição manual.
                if (series.libraryKind == LibraryKind.BOOKS && g.seriesName.isNotBlank()) {
                    seriesDao.setSagaFromMetadata(slug, g.seriesName, g.seriesIndex, System.currentTimeMillis())
                }
                runCatching { push(entity, series.publisher) }
                setState(slug, MetaState.Idle)
            }
            .onFailure { e ->
                setState(slug, MetaState.Unavailable((e as? GroqFailure)?.userMessage ?: "Não foi possível gerar a sinopse agora."))
            }
    }

    private suspend fun fetchRemote(slug: String): SeriesMetadataEntity? {
        val row = supabase.from("series_metadata").select { filter { eq("series_slug", slug) } }
            .decodeSingleOrNull<MetaRow>() ?: return null
        if (row.synopsis.isBlank()) return null
        val genres = (row.genres as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        return SeriesMetadataEntity(
            seriesSlug = slug,
            cleanTitle = row.cleanTitle,
            authors = row.authors,
            synopsis = row.synopsis,
            releasePeriod = row.releasePeriod,
            status = row.status,
            genresJson = JsonArray(genres.map { JsonPrimitive(it) }).toString(),
            updatedAt = System.currentTimeMillis(),
            isDirty = false,
        )
    }

    private suspend fun push(e: SeriesMetadataEntity, publisher: String) {
        val genres: JsonElement = runCatching { json.parseToJsonElement(e.genresJson) }.getOrDefault(buildJsonArray { })
        supabase.from("series_metadata").upsert(
            MetaWrite(
                seriesSlug = e.seriesSlug,
                publisherName = publisher.ifBlank { "Desconhecida" },
                cleanTitle = e.cleanTitle,
                authors = e.authors.ifBlank { "Autor Desconhecido" },
                synopsis = e.synopsis,
                releasePeriod = e.releasePeriod,
                status = e.status.ifBlank { "EM ANDAMENTO" },
                genres = genres,
            ),
        ) { onConflict = "series_slug" }
        metadataDao.markClean(e.seriesSlug, e.updatedAt)
    }

    /**
     * Puxa em lote do Supabase os metadados/sinopses que já existem na conta (ex.: gerados no PC)
     * antes da busca de capas, sem chamar a Groq.
     */
    suspend fun pullMissing(slugs: List<String>) {
        if (slugs.isEmpty()) return
        val have = slugs.chunked(400).flatMap { metadataDao.existingSlugs(it) }.toSet()
        val missing = slugs.filter { it !in have }
        if (missing.isEmpty()) return
        val now = System.currentTimeMillis()
        for (chunk in missing.chunked(100)) {
            val rows = runCatching {
                supabase.from("series_metadata").select {
                    filter { isIn("series_slug", chunk) }
                }.decodeList<MetaRow>()
            }.getOrNull().orEmpty()
            val entities = rows.filter { it.synopsis.isNotBlank() || it.cleanTitle.isNotBlank() }.map { row ->
                val genres = (row.genres as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                SeriesMetadataEntity(
                    seriesSlug = row.seriesSlug,
                    cleanTitle = row.cleanTitle,
                    authors = row.authors,
                    synopsis = row.synopsis,
                    releasePeriod = row.releasePeriod,
                    status = row.status,
                    genresJson = JsonArray(genres.map { JsonPrimitive(it) }).toString(),
                    updatedAt = now,
                    isDirty = false,
                )
            }
            if (entities.isNotEmpty()) metadataDao.upsertAll(entities)
        }
    }

    /** Reenvia sinopses geradas offline (chamado pelo sync em background). */
    suspend fun pushDirty() {
        for (e in metadataDao.dirty()) {
            val publisher = seriesDao.get(e.seriesSlug)?.publisher.orEmpty()
            push(e, publisher)
        }
    }
}
