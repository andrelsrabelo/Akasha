package com.app.leitor.domain.model

import java.text.Normalizer

/** Arquivo encontrado na origem (Drive ou pasta local). */
data class ScannedFile(
    val fileId: String,
    val fileName: String,
    val seriesTitle: String,
    val seriesSlug: String,
    val publisher: String,
    val format: String,
    val sizeBytes: Long,
    val sourceUri: String,
    /** Arquivo solto na raiz da pasta (sem pasta de série): aparece no filtro "Avulsos". */
    val loose: Boolean = false,
    /** Só Drive; temporário — usado imediatamente para gravar a capa em disco. */
    val thumbnailUrl: String?,
)

/** Nó genérico de uma árvore de pastas (Drive ou SAF). */
class TreeNode(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val size: Long = 0L,
    val uri: String = "",
    val thumbnailUrl: String? = null,
)

class LibraryAccessException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** HQs: CBZ/ZIP/CBR/RAR · Livros: EPUB, MOBI, AZW/AZW3, PRC, FB2, DJVU · Ambos: PDF. */
val SUPPORTED_EXTENSIONS = setOf(
    "cbz", "zip", "cbr", "rar", "pdf", "epub", "mobi", "azw", "azw3", "prc", "fb2", "djvu", "djv",
)

fun fileExtension(name: String): String = name.substringAfterLast('.', "").lowercase()

fun isSupportedFile(name: String): Boolean = fileExtension(name) in SUPPORTED_EXTENSIONS

private fun stripAccents(s: String) =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("[\\u0300-\\u036f]"), "")

/** Mesma regra do app Web (`normalizeSeriesSlug`) para compartilhar `series_slug`. */
fun normalizeSeriesSlug(rawTitle: String): String {
    val n = stripAccents(rawTitle).lowercase()
        .replace("&", " e ")
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .replace(Regex("-{2,}"), "-")
    return n.ifEmpty { "serie-desconhecida" }
}

/** Mesma chave `local:{slug}:{arquivo}` do app Web. */
fun buildLocalItemKey(seriesSlug: String, fileName: String): String {
    val clean = stripAccents(fileName).lowercase()
        .replace(Regex("[^a-z0-9.]+"), "-")
        .trim('-')
    return "local:$seriesSlug:$clean"
}

fun extractDriveFolderId(input: String): String? {
    val t = input.trim()
    if (t.isEmpty()) return null
    Regex("/folders/([a-zA-Z0-9_-]{10,})").find(t)?.let { return it.groupValues[1] }
    Regex("[?&]id=([a-zA-Z0-9_-]{10,})").find(t)?.let { return it.groupValues[1] }
    if (Regex("^[a-zA-Z0-9_-]{15,}$").matches(t)) return t
    return null
}

/** Nome de série para arquivo solto na raiz (sem pasta própria). */
fun deriveLooseItemGroupName(fileName: String, isEbook: Boolean): String {
    var base = fileName
        .replace(Regex("\\.(cbz|zip|cbr|rar|pdf|epub|mobi|azw3?|prc|fb2|djvu?|txt)$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\[[^\\]]*]"), " ")
        .replace(Regex("_+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    if (isEbook) return base.ifEmpty { fileName }
    base = base.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "").trim()
    val stripped = base
        .replace(
            Regex(
                "(?:\\s*[-–—:]\\s*|\\s+)(?:#|n[º°]?\\.?\\s*|ed(?:i[cç][aã]o)?\\.?\\s*|cap(?:[ií]tulo)?\\.?\\s*|ch(?:apter)?\\.?\\s*|vol(?:ume)?\\.?\\s*|v\\.?\\s*|parte\\s*|pt\\.?\\s*)?\\d+(?:\\s*de\\s*\\d+)?$",
                RegexOption.IGNORE_CASE,
            ),
            "",
        )
        .replace(Regex("[-–—:\\s]+$"), "")
        .trim()
    return if (stripped.length >= 2) stripped else base.ifEmpty { fileName }
}

/** Ordenação natural ("Vol 2" antes de "Vol 10"). */
val NaturalOrder: Comparator<String> = Comparator { a, b ->
    val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
    val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
    var i = 0
    while (i < ra.size && i < rb.size) {
        val x = ra[i]; val y = rb[i]
        val c = if (x[0].isDigit() && y[0].isDigit()) {
            val nx = x.trimStart('0').ifEmpty { "0" }; val ny = y.trimStart('0').ifEmpty { "0" }
            if (nx.length != ny.length) nx.length - ny.length else nx.compareTo(ny)
        } else x.compareTo(y)
        if (c != 0) return@Comparator c
        i++
    }
    ra.size - rb.size
}

/**
 * Percorre a árvore aceitando `Editora > Série > Edições` e `Série > Edições`.
 * Pasta que contém arquivos é uma série; pasta só com subpastas é container (editora).
 */
suspend fun walkLibraryTree(
    rootId: String,
    isEbook: Boolean,
    listChildren: suspend (String) -> List<TreeNode>,
    toFileId: (node: TreeNode, seriesSlug: String) -> String,
): List<ScannedFile> {
    val out = LinkedHashMap<String, ScannedFile>()

    suspend fun walk(id: String, name: String, depth: Int, publisher: String, series: String?) {
        if (depth > 6) return
        val kids = listChildren(id)
        val files = kids.filter { !it.isFolder && isSupportedFile(it.name) }
        val folders = kids.filter { it.isFolder }
        val curSeries = series ?: if (depth > 0 && files.isNotEmpty()) name else null
        for (f in files) {
            val title = curSeries ?: deriveLooseItemGroupName(f.name, isEbook)
            val slug = normalizeSeriesSlug(title)
            val fileId = toFileId(f, slug)
            out.putIfAbsent(
                fileId,
                ScannedFile(
                    fileId = fileId,
                    fileName = f.name,
                    seriesTitle = title,
                    seriesSlug = slug,
                    publisher = if (curSeries != null) publisher else "",
                    loose = curSeries == null,
                    format = fileExtension(f.name),
                    sizeBytes = f.size,
                    sourceUri = f.uri,
                    thumbnailUrl = f.thumbnailUrl,
                ),
            )
        }
        for (d in folders) {
            if (curSeries != null) walk(d.id, d.name, depth + 1, publisher, curSeries)
            else walk(d.id, d.name, depth + 1, if (depth >= 1) name else "", null)
        }
    }

    walk(rootId, "", 0, "", null)
    return out.values.toList()
}
