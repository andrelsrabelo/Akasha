package com.app.leitor.data.local.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.app.leitor.data.reader.PageSourceFactory
import com.app.leitor.domain.model.EpubOpf
import com.app.leitor.domain.model.EpubOpfMeta
import com.app.leitor.data.reader.PfdOrigin
import com.app.leitor.data.reader.ReaderOrigin
import com.app.leitor.data.reader.ReflowLayout
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Capas persistentes em `filesDir/covers/{file_id}.webp`.
 * Totalmente desacoplado da Groq. Nunca guarda links temporários do Drive: o thumbnail é
 * baixado uma vez (via Coil), redimensionado e salvo em disco.
 */
@Singleton
class CoverCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: okhttp3.OkHttpClient,
) {

    /**
     * Baixa uma capa encontrada na internet e salva em `filesDir/covers` (WebP redimensionado).
     * Limite de 8 MB por imagem; lança em erro (para o diagnóstico da busca).
     */
    suspend fun saveFromWeb(key: String, url: String): String = withContext(Dispatchers.IO) {
        val req = okhttp3.Request.Builder().url(url)
            .header("User-Agent", com.app.leitor.data.remote.covers.OnlineCoverSearch.USER_AGENT).build()
        val bytes = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Imagem indisponível (HTTP ${resp.code})")
            val body = resp.body ?: throw IllegalStateException("Imagem vazia")
            if (body.contentLength() > 8L * 1024 * 1024) throw IllegalStateException("Imagem grande demais")
            body.byteStream().use { it.readNBytesCompat(8 * 1024 * 1024) }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 1 || bounds.outHeight <= 1) throw IllegalStateException("Imagem inválida")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 480) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalStateException("Não foi possível decodificar a imagem")
        persist(key, bmp)
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) throw IllegalStateException("Imagem grande demais")
        }
        return out.toByteArray()
    }

    private val dir = File(context.filesDir, "covers").apply { mkdirs() }
    private val imageExts = setOf("jpg", "jpeg", "png", "webp")

    fun fileFor(fileId: String) = File(dir, fileId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(150) + ".webp")

    fun exists(path: String?) = path != null && File(path).let { it.exists() && it.length() > 0 }

    fun delete(path: String?) {
        if (path != null) runCatching { File(path).delete() }
    }

    /** Baixa o thumbnail com Coil (sem cache próprio) e persiste. Retorna o caminho ou null. */
    suspend fun saveFromUrl(fileId: String, url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(url)
                .size(480, 720)
                .allowHardware(false)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
            val result = SingletonImageLoader.get(context).execute(request)
            val bmp = (result as? SuccessResult)?.image?.toBitmap() ?: return@runCatching null
            persist(fileId, bmp)
        }.getOrNull()
    }

    /** Capa de um arquivo da pasta local (qualquer formato suportado: 1ª página/imagem). */
    suspend fun saveFromLocal(fileId: String, sourceUri: String, format: String): String? =
        withContext(Dispatchers.IO) {
            val pfd = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r") }.getOrNull()
                ?: return@withContext null
            saveFromOriginBlocking(fileId, PfdOrigin(pfd), format)
        }

    /** Capa a partir de qualquer origem (ex.: download criptografado recém-concluído). */
    suspend fun saveFromOrigin(fileId: String, origin: ReaderOrigin, format: String): String? =
        withContext(Dispatchers.IO) { saveFromOriginBlocking(fileId, origin, format) }

    private fun saveFromOriginBlocking(fileId: String, origin: ReaderOrigin, format: String): String? =
        runCatching { extractBlocking(fileId, origin, format) }.getOrNull()

    /** Como [saveFromOrigin], mas propaga o erro (para diagnóstico na busca de capas). */
    suspend fun extract(fileId: String, origin: ReaderOrigin, format: String): String =
        withContext(Dispatchers.IO) { extractBlocking(fileId, origin, format) }

    suspend fun extractFromLocal(fileId: String, sourceUri: String, format: String): String = withContext(Dispatchers.IO) {
        val pfd = context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r")
            ?: throw IllegalStateException("Arquivo local inacessível")
        extractBlocking(fileId, PfdOrigin(pfd), format)
    }

    private fun extractBlocking(fileId: String, origin: ReaderOrigin, format: String): String {
        if (format.equals("epub", ignoreCase = true)) {
            val epubBmp = runCatching { extractEpubCoverBitmap(origin) }.getOrNull()
            if (epubBmp != null) {
                runCatching { origin.close() }
                return persist(fileId, epubBmp)
            }
        }
        // Livros de texto / PDF / HQs: pagina numa "tela" pequena ou lê a 1ª página.
        return PageSourceFactory.open(origin, format, ReflowLayout(320f, 480f, 11f)).use { source ->
            if (source.pageCount <= 0) throw IllegalStateException("Nenhuma página encontrada")
            val bmp = source.loadPage(0, 480) ?: throw IllegalStateException("Não foi possível decodificar a 1ª página")
            persist(fileId, bmp)
        }
    }

    /**
     * Extrai a imagem de capa declarada no OPF do EPUB direto do ZIP (apenas diretório central + OPF + 1 imagem,
     * custando ~3 requisições HTTP Range no Drive em vez de diagramar o livro inteiro no MuPDF).
     */
    private fun extractEpubCoverBitmap(origin: ReaderOrigin): Bitmap? {
        val rawCh = nonClosingChannel(origin.channel())
        val zip = org.apache.commons.compress.archivers.zip.ZipFile.builder()
            .setSeekableByteChannel(rawCh)
            .setIgnoreLocalFileHeader(true)
            .get()
        return zip.use { z ->
            val entries = z.entries.asSequence().filter { !it.isDirectory }.associateBy { it.name }
            val entriesLower = entries.mapKeys { it.key.lowercase() }
            fun entryFor(path: String) = entries[path] ?: entriesLower[path.lowercase()]
            fun readSmall(path: String, maxBytes: Long = 2L * 1024 * 1024): ByteArray? {
                val e = entryFor(path) ?: return null
                if (e.size > maxBytes) return null
                return z.getInputStream(e).use { it.readBytes() }
            }

            var coverImagePath: String? = null
            val container = readSmall("META-INF/container.xml", 128 * 1024)
            var opfPath: String? = null
            if (container != null) {
                parseXmlSafe(container) { p ->
                    if (p.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && p.name.substringAfter(':') == "rootfile" && opfPath == null) {
                        opfPath = p.attrLocal("full-path")
                    }
                }
            }
            val opfBytes = opfPath?.let { readSmall(it, 1024 * 1024) }
            if (opfBytes != null && opfPath != null) {
                val base = opfPath!!.substringBeforeLast('/', "")
                data class OpfItem(val id: String, val href: String, val mediaType: String, val props: String)
                val manifest = LinkedHashMap<String, OpfItem>()
                val spineIds = ArrayList<String>()
                var metaCoverId: String? = null
                parseXmlSafe(opfBytes) { p ->
                    if (p.eventType == org.xmlpull.v1.XmlPullParser.START_TAG) {
                        when (p.name.substringAfter(':')) {
                            "item" -> {
                                val id = p.attrLocal("id") ?: return@parseXmlSafe
                                val href = p.attrLocal("href") ?: return@parseXmlSafe
                                manifest[id] = OpfItem(
                                    id = id,
                                    href = com.app.leitor.data.reader.epub.EpubBook.resolve(base, href),
                                    mediaType = p.attrLocal("media-type").orEmpty().lowercase(),
                                    props = p.attrLocal("properties").orEmpty().lowercase(),
                                )
                            }
                            "meta" -> if (p.attrLocal("name")?.equals("cover", true) == true) {
                                metaCoverId = p.attrLocal("content")
                            }
                            "itemref" -> p.attrLocal("idref")?.let { spineIds += it }
                        }
                    }
                }

                // 1) EPUB 3: properties="cover-image"
                coverImagePath = manifest.values.firstOrNull {
                    it.props.split(' ').contains("cover-image") && it.mediaType.startsWith("image/")
                }?.href

                // 2) EPUB 2: <meta name="cover" content="id"/>
                if (coverImagePath == null && metaCoverId != null) {
                    val item = manifest[metaCoverId]
                    if (item != null) {
                        if (item.mediaType.startsWith("image/")) coverImagePath = item.href
                        else coverImagePath = findFirstImageInHtml(readSmall(item.href, 256 * 1024), item.href)
                    }
                }

                // 3) 1º capítulo do spine (ex.: cover.xhtml / titlepage.xhtml)
                if (coverImagePath == null && spineIds.isNotEmpty()) {
                    val first = manifest[spineIds.first()]
                    if (first != null && (first.href.contains("cover", true) || first.href.contains("capa", true) || first.href.contains("title", true))) {
                        coverImagePath = findFirstImageInHtml(readSmall(first.href, 256 * 1024), first.href)
                    }
                }

                // 4) Item de imagem com "cover" ou "capa" no id/caminho
                if (coverImagePath == null) {
                    coverImagePath = manifest.values.firstOrNull {
                        it.mediaType.startsWith("image/") &&
                            (it.id.contains("cover", true) || it.id.contains("capa", true) ||
                                it.href.contains("cover", true) || it.href.contains("capa", true))
                    }?.href
                }
            }

            // 5) Reserva: arquivo de imagem com "cover"/"capa" no ZIP
            if (coverImagePath == null) {
                coverImagePath = entries.keys.firstOrNull { name ->
                    val ext = name.substringAfterLast('.', "").lowercase()
                    ext in imageExts && (name.contains("cover", true) || name.contains("capa", true))
                }
            }

            val imgEntry = coverImagePath?.let { entryFor(it) }?.takeIf { it.size in 1..16L * 1024 * 1024 } ?: return@use null
            com.app.leitor.data.reader.decodeSampled({ z.getInputStream(imgEntry) }, 480)
        }
    }


    /** Arquivo já no aparelho: download criptografado ou pasta local (SAF). Null = só no Drive. */
    fun deviceOrigin(sourceUri: String, encrypted: ChunkedEncryptedStorage, fileId: String): ReaderOrigin? = when {
        encrypted.isComplete(fileId) -> com.app.leitor.data.reader.EncryptedOrigin(encrypted, fileId)
        sourceUri.isNotEmpty() ->
            runCatching { context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r") }.getOrNull()?.let { PfdOrigin(it) }
        else -> null
    }

    /** Lê o OPF de um EPUB já presente no aparelho (local ou baixado), sem usar rede. */
    suspend fun probeEpubOpf(sourceUri: String, encrypted: ChunkedEncryptedStorage, fileId: String): EpubOpfMeta? =
        withContext(Dispatchers.IO) {
            val origin: ReaderOrigin = when {
                encrypted.isComplete(fileId) -> com.app.leitor.data.reader.EncryptedOrigin(encrypted, fileId)
                sourceUri.isNotEmpty() -> {
                    val pfd = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r") }.getOrNull()
                        ?: return@withContext null
                    PfdOrigin(pfd)
                }
                else -> return@withContext null
            }
            probeEpubOpf(origin)
        }

    /**
     * Lê só o `container.xml` e o OPF de uma origem qualquer (inclusive Drive por HTTP Range:
     * diretório central + 2 entradas pequenas). Fecha a origem. Lança [DriveBlockedException].
     */
    suspend fun probeEpubOpf(origin: ReaderOrigin): EpubOpfMeta? =
        withContext(Dispatchers.IO) {
            origin.use { o ->
                runCatching {
                    val zip = org.apache.commons.compress.archivers.zip.ZipFile.builder()
                        .setSeekableByteChannel(nonClosingChannel(o.channel()))
                        .setIgnoreLocalFileHeader(true)
                        .get()
                    zip.use { z ->
                        val entries = z.entries.asSequence().filter { !it.isDirectory }.associateBy { it.name.lowercase() }
                        fun read(p: String) = entries[p.lowercase()]?.takeIf { it.size <= 1024 * 1024 }?.let { e -> z.getInputStream(e).use { it.readBytes() } }
                        var opfPath: String? = null
                        read("META-INF/container.xml")?.let { c ->
                            parseXmlSafe(c) { p ->
                                if (p.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && p.name.substringAfter(':') == "rootfile" && opfPath == null) {
                                    opfPath = p.attrLocal("full-path")
                                }
                            }
                        }
                        val opf = opfPath?.let { read(it) } ?: return@runCatching null
                        EpubOpf.parse(opf)
                    }
                }.onFailure { if (it is com.app.leitor.data.remote.drive.DriveBlockedException) throw it }.getOrNull()
            }
        }

    /**
     * Lê o `ComicInfo.xml` de um CBZ/ZIP já presente no aparelho (local ou baixado), sem rede.
     * Arquivo só no Drive fica de fora para não gastar requisições (risco de bloqueio do Google).
     */
    suspend fun probeComicInfo(sourceUri: String, encrypted: ChunkedEncryptedStorage, fileId: String): com.app.leitor.domain.model.ComicInfoMeta? =
        withContext(Dispatchers.IO) {
            val origin: ReaderOrigin = when {
                encrypted.isComplete(fileId) -> com.app.leitor.data.reader.EncryptedOrigin(encrypted, fileId)
                sourceUri.isNotEmpty() -> {
                    val pfd = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r") }.getOrNull()
                        ?: return@withContext null
                    PfdOrigin(pfd)
                }
                else -> return@withContext null
            }
            origin.use { o ->
                runCatching {
                    val zip = org.apache.commons.compress.archivers.zip.ZipFile.builder()
                        .setSeekableByteChannel(nonClosingChannel(o.channel()))
                        .setIgnoreLocalFileHeader(true)
                        .get()
                    zip.use { z ->
                        val entry = z.entries.asSequence().firstOrNull { e ->
                            !e.isDirectory && e.name.substringAfterLast('/').equals("ComicInfo.xml", ignoreCase = true)
                        }?.takeIf { it.size in 1..1024 * 1024 } ?: return@runCatching null
                        com.app.leitor.domain.model.ComicInfo.parse(z.getInputStream(entry).use { it.readBytes() })
                    }
                }.getOrNull()
            }
        }

    private fun findFirstImageInHtml(bytes: ByteArray?, htmlPath: String): String? {
        bytes ?: return null
        val html = String(bytes, Charsets.UTF_8)
        val raw = Regex("""(?:<img[^>]+src|<image[^>]+(?:xlink:)?href)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: return null
        val base = htmlPath.substringBeforeLast('/', "")
        return com.app.leitor.data.reader.epub.EpubBook.resolve(base, raw.substringBefore('#').substringBefore('?'))
    }

    private fun parseXmlSafe(bytes: ByteArray, onEvent: (org.xmlpull.v1.XmlPullParser) -> Unit) {
        val p = android.util.Xml.newPullParser()
        runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        p.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(bytes.inputStream(), null)
        runCatching { while (p.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) onEvent(p) }
    }

    private fun org.xmlpull.v1.XmlPullParser.attrLocal(name: String): String? {
        for (i in 0 until attributeCount) {
            if (getAttributeName(i).substringAfter(':').equals(name, ignoreCase = true)) return getAttributeValue(i)
        }
        return null
    }

    private fun nonClosingChannel(delegate: java.nio.channels.SeekableByteChannel) =
        object : java.nio.channels.SeekableByteChannel by delegate {
            override fun close() = Unit
        }

    /** Salva como capa uma página já decodificada (ex.: 1ª página da edição aberta no leitor). */
    fun saveBitmap(fileId: String, bitmap: Bitmap): String = persist(fileId, bitmap)

    private fun persist(fileId: String, source: Bitmap): String {
        val target = 480
        val bmp = if (source.width > target) {
            Bitmap.createScaledBitmap(source, target, (source.height.toFloat() * target / source.width).toInt().coerceAtLeast(1), true)
        } else source
        val out = fileFor(fileId)
        val tmp = File(out.parentFile, out.name + ".tmp")
        tmp.outputStream().use {
            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            bmp.compress(format, 85, it)
        }
        if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
        return out.absolutePath
    }
}
