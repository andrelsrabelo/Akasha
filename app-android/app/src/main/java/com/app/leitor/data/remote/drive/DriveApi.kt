package com.app.leitor.data.remote.drive

import com.app.leitor.BuildConfig
import com.app.leitor.domain.model.LibraryAccessException
import com.app.leitor.domain.model.ScannedFile
import com.app.leitor.domain.model.TreeNode
import com.app.leitor.domain.model.walkLibraryTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Google Drive API v3 (somente leitura, pasta compartilhada por link + API key, como no app Web). */
@Singleton
class DriveApi @Inject constructor(private val http: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true }
    private val folderMime = "application/vnd.google-apps.folder"

    /** Confirma que a pasta existe e é legível. Retorna o nome da pasta. */
    suspend fun validateFolder(folderId: String): String = withContext(Dispatchers.IO) {
        val body = get(
            "https://www.googleapis.com/drive/v3/files/$folderId",
            mapOf("fields" to "id,name,mimeType", "supportsAllDrives" to "true"),
        )
        val obj = json.parseToJsonElement(body).jsonObject
        if (obj["mimeType"]?.jsonPrimitive?.content != folderMime) {
            throw LibraryAccessException("O link não aponta para uma pasta.")
        }
        obj["name"]?.jsonPrimitive?.content.orEmpty()
    }

    suspend fun scan(rootFolderId: String, isEbook: Boolean): List<ScannedFile> = withContext(Dispatchers.IO) {
        walkLibraryTree(
            rootId = rootFolderId,
            isEbook = isEbook,
            listChildren = { listChildren(it) },
            toFileId = { node, _ -> node.id },
        )
    }

    /**
     * Baixa o arquivo em streaming (buffer de 64 KB) direto para [target]; nunca carrega o arquivo na RAM.
     * Usado pelo leitor (cache temporário). A fila criptografada de downloads offline é da Fase 4.
     */
    suspend fun download(fileId: String, target: java.io.File, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            if (BuildConfig.GDRIVE_API_KEY.isBlank()) {
                throw LibraryAccessException("Chave da API do Google Drive não configurada.")
            }
            val url = "https://www.googleapis.com/drive/v3/files/$fileId".toHttpUrl().newBuilder()
                .addQueryParameter("alt", "media")
                .addQueryParameter("supportsAllDrives", "true")
                .addQueryParameter("key", BuildConfig.GDRIVE_API_KEY)
                .build()
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw LibraryAccessException(
                            if (resp.code == 403 || resp.code == 404) "Arquivo inacessível no Drive."
                            else "Falha ao baixar a edição (${resp.code}).",
                        )
                    }
                    val body = resp.body ?: throw LibraryAccessException("Resposta vazia do Drive.")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        target.outputStream().buffered().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                kotlin.coroutines.coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) onProgress(done.toFloat() / total)
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                throw LibraryAccessException("Sem conexão para baixar a edição.", e)
            }
        }

    /**
     * Abre o stream do arquivo (opcionalmente a partir de [startByte], para retomar download).
     * O chamador DEVE fechar a resposta. Retorna também o início efetivo (0 se o servidor ignorou o Range).
     */
    fun openMedia(fileId: String, startByte: Long): Pair<okhttp3.Response, Long> {
        if (BuildConfig.GDRIVE_API_KEY.isBlank()) {
            throw LibraryAccessException("Chave da API do Google Drive não configurada.")
        }
        val url = "https://www.googleapis.com/drive/v3/files/$fileId".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "media")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("key", BuildConfig.GDRIVE_API_KEY)
            .build()
        val req = Request.Builder().url(url).apply { if (startByte > 0) header("Range", "bytes=$startByte-") }.build()
        val resp = try {
            http.newCall(req).execute()
        } catch (e: IOException) {
            throw LibraryAccessException("Sem conexão para baixar a edição.", e)
        }
        if (!resp.isSuccessful) {
            val code = resp.code
            resp.close()
            throw LibraryAccessException(
                when (code) {
                    403, 404 -> "Arquivo inacessível no Drive."
                    429 -> "Muitas requisições ao Drive. Tentaremos novamente."
                    else -> "Falha ao baixar a edição ($code)."
                },
            )
        }
        return resp to (if (resp.code == 206) startByte else 0L)
    }

    /** Lê só os bytes [start, start+length) do arquivo (HTTP Range). Usado para extrair capas. */
    fun readRange(fileId: String, start: Long, length: Int): ByteArray {
        if (BuildConfig.GDRIVE_API_KEY.isBlank()) {
            throw LibraryAccessException("Chave da API do Google Drive não configurada.")
        }
        val url = "https://www.googleapis.com/drive/v3/files/$fileId".toHttpUrl().newBuilder()
            .addQueryParameter("alt", "media")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("key", BuildConfig.GDRIVE_API_KEY)
            .build()
        val req = Request.Builder().url(url).header("Range", "bytes=$start-${start + length - 1}").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val body = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                val reason = Regex("\"reason\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                // 429, cota, ou a página "Sorry..." anti-robô do Google (403 em HTML): bloqueio temporário.
                if (resp.code == 429 || body.contains("Sorry...") || reason?.contains("RateLimit", true) == true ||
                    reason?.contains("quotaExceeded", true) == true
                ) throw DriveBlockedException()
                throw IOException("Falha ao ler trecho do arquivo (${resp.code}${reason?.let { " $it" } ?: ""})")
            }
            val body = resp.body ?: throw IOException("Resposta vazia")
            // Servidor que ignora o Range (200) devolveria o arquivo todo: lê só o necessário.
            if (resp.code != 206) throw IOException("Servidor não suporta leitura parcial")
            return body.byteStream().use { input ->
                val out = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(out, read, length - read)
                    if (n < 0) break
                    read += n
                }
                if (read == length) out else out.copyOf(read)
            }
        }
    }

    private fun listChildren(folderId: String): List<TreeNode> {
        val result = mutableListOf<TreeNode>()
        var pageToken: String? = null
        do {
            val params = mutableMapOf(
                "q" to "'$folderId' in parents and trashed = false",
                "fields" to "nextPageToken,files(id,name,mimeType,size,thumbnailLink)",
                "pageSize" to "1000",
                "orderBy" to "name",
                "supportsAllDrives" to "true",
                "includeItemsFromAllDrives" to "true",
            )
            pageToken?.let { params["pageToken"] = it }
            val root = json.parseToJsonElement(get("https://www.googleapis.com/drive/v3/files", params)).jsonObject
            root["files"]?.jsonArray?.forEach { el ->
                val f: JsonObject = el.jsonObject
                val mime = f["mimeType"]?.jsonPrimitive?.content
                result += TreeNode(
                    id = f["id"]!!.jsonPrimitive.content,
                    name = f["name"]!!.jsonPrimitive.content,
                    isFolder = mime == folderMime,
                    size = f["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    thumbnailUrl = f["thumbnailLink"]?.jsonPrimitive?.content?.replace(Regex("=s\\d+$"), "=s480"),
                )
            }
            pageToken = root["nextPageToken"]?.jsonPrimitive?.content
        } while (pageToken != null)
        return result
    }

    private fun get(url: String, params: Map<String, String>): String {
        if (BuildConfig.GDRIVE_API_KEY.isBlank()) {
            throw LibraryAccessException("Chave da API do Google Drive não configurada.")
        }
        val httpUrl = url.toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
            addQueryParameter("key", BuildConfig.GDRIVE_API_KEY)
        }.build()
        try {
            http.newCall(Request.Builder().url(httpUrl).build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.isSuccessful) return text
                // Nunca propaga o JSON cru de erro para a UI.
                throw when (resp.code) {
                    404, 403 -> LibraryAccessException("Pasta inacessível. Compartilhe como \"qualquer pessoa com o link\".")
                    429 -> LibraryAccessException("Muitas requisições ao Drive. Tente novamente em instantes.")
                    else -> LibraryAccessException("Falha ao acessar o Google Drive (${resp.code}).")
                }
            }
        } catch (e: IOException) {
            throw LibraryAccessException("Sem conexão com o Google Drive.", e)
        }
    }
}

/** O Google bloqueou temporariamente downloads deste IP (excesso de requisições). */
class DriveBlockedException : IOException(
    "O Google Drive limitou temporariamente a leitura de arquivos (muitas requisições). Tente de novo mais tarde.",
)
