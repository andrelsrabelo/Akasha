package com.app.leitor.data.reader.epub

import android.content.res.AssetManager
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * Responde às requisições do WebView do leitor (origem fictícia `https://book.local`):
 * - `/epub/{caminho}`: arquivos de dentro do EPUB (capítulos recebem o motor `reader.js`);
 * - `/app/...`: motor do leitor (assets) e `config.js` do capítulo atual;
 * - `/fonts/...`: fontes baixadas pelo [FontManager].
 * Qualquer outro host é bloqueado (leitura offline e sem rastreadores embutidos no livro).
 */
class BookServer(
    private val book: ReflowBook,
    private val fonts: FontManager,
    private val assets: AssetManager,
) {
    /** Script `window.__RCFG = {...}` do capítulo que está carregando. */
    @Volatile
    var config: String = "window.__RCFG={};"

    fun serve(url: Uri): WebResourceResponse {
        if (url.host != HOST) return empty(403)
        val path = url.path?.trimStart('/').orEmpty()
        return runCatching {
            when {
                path.startsWith("epub/") -> epub(path.removePrefix("epub/"), url.getQueryParameter("html") == "1")
                path == "app/config.js" -> ok("text/javascript", config.toByteArray())
                path.startsWith("app/") -> ok(mime(path), assets.open("reader/" + path.removePrefix("app/")).use { it.readBytes() })
                path.startsWith("fonts/") -> fonts.file(path.removePrefix("fonts/"))?.let { ok(mime(it.name), it.readBytes()) }
                else -> null
            } ?: empty(404)
        }.getOrElse { empty(500) }
    }

    private fun epub(path: String, forceHtml: Boolean): WebResourceResponse? {
        val bytes = book.read(path) ?: return null
        val chapter = book.chapterOf(path)
        if (chapter < 0) return ok(mime(path), bytes)
        val xhtml = !forceHtml && book.isXhtml(chapter)
        return ok(if (xhtml) "application/xhtml+xml" else "text/html", inject(EpubBook.decode(bytes)).toByteArray())
    }

    private fun inject(html: String): String {
        val s = html.replaceFirst(XML_ENCODING, "$1UTF-8")
        val tags = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no\"/>" +
            "<script type=\"text/javascript\" src=\"https://$HOST/app/config.js?n=${System.nanoTime()}\"></script>" +
            "<script type=\"text/javascript\" src=\"https://$HOST/app/reader.js\"></script>"
        HEAD.find(s)?.let { return s.substring(0, it.range.last + 1) + tags + s.substring(it.range.last + 1) }
        HTML.find(s)?.let { return s.substring(0, it.range.last + 1) + "<head>$tags</head>" + s.substring(it.range.last + 1) }
        return "<head>$tags</head>$s"
    }

    private fun ok(mime: String, bytes: ByteArray) =
        WebResourceResponse(mime, if (mime.startsWith("text") || mime.contains("xml") || mime.contains("javascript")) "UTF-8" else null, ByteArrayInputStream(bytes))

    private fun empty(code: Int) = WebResourceResponse("text/plain", "UTF-8", code, if (code == 404) "Not Found" else "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val HOST = "book.local"
        private val XML_ENCODING = Regex("(<\\?xml[^>]*encoding=[\"'])[^\"']+")
        private val HEAD = Regex("(?i)<head(\\s[^>]*)?>")
        private val HTML = Regex("(?i)<html(\\s[^>]*)?>")

        /** [version] muda a cada carga para o WebView sempre recarregar (e pedir o config.js novo). */
        fun chapterUrl(path: String, forceHtml: Boolean, version: Int): String {
            val b = Uri.Builder().scheme("https").authority(HOST).appendPath("epub")
            path.split('/').forEach { b.appendPath(it) }
            b.appendQueryParameter("v", version.toString())
            if (forceHtml) b.appendQueryParameter("html", "1")
            return b.build().toString()
        }

        fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "css" -> "text/css"
            "js" -> "text/javascript"
            "xhtml", "xht", "xml" -> "application/xhtml+xml"
            "html", "htm" -> "text/html"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "mp3" -> "audio/mpeg"
            "mp4", "m4v" -> "video/mp4"
            else -> "application/octet-stream"
        }
    }
}
