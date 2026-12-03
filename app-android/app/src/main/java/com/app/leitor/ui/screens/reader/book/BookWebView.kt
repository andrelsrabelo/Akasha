package com.app.leitor.ui.screens.reader.book

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.data.reader.epub.BookServer

/** Ações extras do menu de seleção de texto. */
enum class SelectionAction(val id: Int, val label: String) {
    HIGHLIGHT(0x7A01, "Destacar"),
    NOTE(0x7A02, "Nota"),
    DEFINE(0x7A03, "Significado"),
    TRANSLATE(0x7A04, "Traduzir"),
}

/**
 * WebView do leitor: acrescenta Destacar/Nota/Significado/Traduzir ao menu de seleção do sistema
 * e repassa teclas (volume, setas, Page Up/Down, espaço) para virar a página.
 */
@SuppressLint("ViewConstructor")
class BookWebView(context: Context) : WebView(context) {
    var onSelectionAction: ((SelectionAction, String?) -> Unit)? = null
    var keyHandler: ((KeyEvent) -> Boolean)? = null

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        super.startActionMode(wrap(callback), type)

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? =
        super.startActionMode(wrap(callback))

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        keyHandler?.invoke(event) == true || super.dispatchKeyEvent(event)

    private fun wrap(cb: ActionMode.Callback?): ActionMode.Callback? {
        cb ?: return null
        return object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                val r = cb.onCreateActionMode(mode, menu)
                addItems(menu)
                return r
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                val r = cb.onPrepareActionMode(mode, menu)
                addItems(menu)
                return r
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val action = SelectionAction.entries.firstOrNull { it.id == item.itemId }
                    ?: return cb.onActionItemClicked(mode, item)
                evaluateJavascript("R.selection()") { raw ->
                    onSelectionAction?.invoke(action, raw)
                    mode.finish()
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) = cb.onDestroyActionMode(mode)

            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                if (cb is ActionMode.Callback2) cb.onGetContentRect(mode, view, outRect)
                else super.onGetContentRect(mode, view, outRect)
            }
        }
    }

    private fun addItems(menu: Menu) {
        SelectionAction.entries.forEachIndexed { i, a ->
            if (menu.findItem(a.id) == null) {
                menu.add(Menu.NONE, a.id, i, a.label).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        }
    }
}

/** Ponte JS -> Kotlin (só eventos; nenhuma API sensível exposta ao conteúdo do livro). */
private class Bridge(private val vm: BookReaderViewModel) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun post(type: String, data: String) {
        main.post { vm.onBridge(type, data) }
    }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun BookPage(
    vm: BookReaderViewModel,
    background: Color,
    volumeKeys: Boolean,
    rtl: Boolean,
    onSelection: (SelectionAction, Selection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val webView = remember {
        BookWebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.textZoom = 100
            settings.mediaPlaybackRequiresUserGesture = true
            // MATCH_PARENT: em WRAP_CONTENT (padrão do AndroidView) o WebView calcula "100vh" errado
            // e a paginação por colunas mostrava só uma linha por página.
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true
            addJavascriptInterface(Bridge(vm), "Android")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    vm.server?.serve(request.url)

                // Navegação disparada pelo próprio livro: o leitor decide (capítulo interno ou navegador).
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    vm.onBridge("link", "{\"href\":${BookReaderViewModel.jsString(request.url.toString())}}")
                    return true
                }
            }
        }
    }

    val url by vm.pageUrl.collectAsStateWithLifecycle()
    LaunchedEffect(url) { url?.let { webView.loadUrl(it) } }
    LaunchedEffect(webView) { vm.jsCommands.collect { webView.evaluateJavascript(it, null) } }
    // Pinça em capítulo pesado: escala visual em torno do ponto entre os dedos até o reflow real.
    LaunchedEffect(webView) {
        val density = context.resources.displayMetrics.density
        vm.pinchScale.collect { s ->
            webView.pivotX = (s?.x ?: 0f) * density
            webView.pivotY = (s?.y ?: 0f) * density
            webView.scaleX = s?.scale ?: 1f
            webView.scaleY = s?.scale ?: 1f
        }
    }

    SideEffect {
        webView.setBackgroundColor(background.toArgb())
        webView.onSelectionAction = { action, raw -> vm.parseSelection(raw)?.let { onSelection(action, it) } }
        webView.keyHandler = handler@{ e ->
            val dir = when (e.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeys) 1 else return@handler false
                KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeys) -1 else return@handler false
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (rtl) -1 else 1
                KeyEvent.KEYCODE_DPAD_LEFT -> if (rtl) 1 else -1
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_DOWN -> 1
                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_UP -> -1
                else -> return@handler false
            }
            if (e.action == KeyEvent.ACTION_DOWN) vm.turn(if (e.isShiftPressed && e.keyCode == KeyEvent.KEYCODE_SPACE) -1 else dir)
            true
        }
    }

    DisposableEffect(Unit) {
        webView.requestFocus()
        onDispose {
            webView.stopLoading()
            webView.removeJavascriptInterface("Android")
            webView.destroy()
        }
    }

    AndroidView(factory = { webView }, modifier = modifier)
}

