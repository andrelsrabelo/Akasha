package com.app.leitor.data.reader.epub

import android.content.Context
import com.app.leitor.data.local.datastore.BookFont
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fontes do leitor de livros. As do Google Fonts (e a OpenDyslexic) são baixadas na primeira
 * vez que a pessoa escolhe a fonte e ficam em `filesDir/fonts/{fonte}` para uso offline.
 * O WebView as recebe em `https://book.local/fonts/...` (servidas pelo [BookServer]).
 */
@Singleton
class FontManager @Inject constructor(
    @ApplicationContext context: Context,
    private val http: OkHttpClient,
) {
    private val root = File(context.filesDir, "fonts").apply { mkdirs() }
    private val mutex = Mutex()

    private fun dir(font: BookFont) = File(root, font.name.lowercase())
    private fun cssFile(font: BookFont) = File(dir(font), "faces.css")

    fun isAvailable(font: BookFont): Boolean = !font.downloadable || cssFile(font).isFile

    /** Regras `@font-face` (URLs locais) ou "" se a fonte não precisa/ainda não foi baixada. */
    fun fontFaceCss(font: BookFont): String =
        if (font.downloadable) runCatching { cssFile(font).readText() }.getOrDefault("") else ""

    /** Arquivo de fonte pedido pelo WebView (`fonts/{fonte}/{arquivo}`). */
    fun file(relative: String): File? {
        val f = File(root, relative).canonicalFile
        return f.takeIf { it.path.startsWith(root.canonicalPath) && it.isFile }
    }

    /** Baixa a fonte se faltar. @return true se ficou disponível. */
    suspend fun ensure(font: BookFont): Boolean = withContext(Dispatchers.IO) {
        if (isAvailable(font)) return@withContext true
        mutex.withLock {
            if (isAvailable(font)) return@withLock true
            runCatching {
                val d = dir(font).apply { deleteRecursively(); mkdirs() }
                val css = if (font == BookFont.OPEN_DYSLEXIC) downloadOpenDyslexic(d) else downloadGoogle(font, d)
                cssFile(font).writeText(css)
                true
            }.getOrElse {
                dir(font).deleteRecursively()
                false
            }
        }
    }

    private fun get(url: String): okhttp3.Response =
        http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute()

    private fun save(url: String, target: File) {
        get(url).use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            val tmp = File(target.path + ".part")
            r.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.renameTo(target))
        }
    }

    /** CSS2 do Google Fonts (TTF para user-agents genéricos) -> arquivos locais + CSS reescrito. */
    private fun downloadGoogle(font: BookFont, d: File): String {
        val family = URLEncoder.encode(font.google!!, "UTF-8").replace("+", "%20")
        val css = get("https://fonts.googleapis.com/css2?family=$family:${font.axes}&display=swap").use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            r.body!!.string()
        }
        var n = 0
        val urlRe = Regex("url\\((https://[^)]+)\\)")
        val rewritten = urlRe.replace(css) { m ->
            val remote = m.groupValues[1]
            val ext = remote.substringAfterLast('.', "ttf").take(5)
            val name = "f${n++}.$ext"
            save(remote, File(d, name))
            "url('https://book.local/fonts/${d.name}/$name')"
        }
        check(n > 0) { "sem arquivos de fonte" }
        return rewritten
    }

    private fun downloadOpenDyslexic(d: File): String {
        val base = "https://cdn.jsdelivr.net/gh/antijingoist/opendyslexic@master/compiled"
        val faces = listOf("OpenDyslexic-Regular.otf" to 400, "OpenDyslexic-Bold.otf" to 700)
        return faces.joinToString("\n") { (file, weight) ->
            save("$base/$file", File(d, file))
            "@font-face { font-family: 'OpenDyslexic'; font-style: normal; font-weight: $weight; " +
                "src: url('https://book.local/fonts/${d.name}/$file') format('opentype'); }"
        }
    }
}
