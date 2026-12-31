package com.plico.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream

private const val EDITOR_HOST = "plico.local"
private const val EDITOR_URL = "https://$EDITOR_HOST/editor.html"

internal class DocumentController {
    var view: WebView? = null
    var ready = false
    var active = true
    var docId = "__warm__"
    var desired = ""
    var dark = false
    private var sent: String? = null
    private var sentDark: Boolean? = null
    private var sentDocId: String? = null

    fun sync() {
        val web = view ?: return
        if (!ready || !active || (sent == desired && sentDark == dark && sentDocId == docId)) return
        sent = desired
        sentDark = dark
        sentDocId = docId
        web.evaluateJavascript(
            "window.plicoEditor?.receive(${JSONObject.quote(desired)},$dark,${JSONObject.quote(docId)})",
            null,
        )
    }

    fun accept(value: String) {
        desired = value
        sent = value
    }

    fun resetForReuse(id: String, markdown: String, isDark: Boolean) {
        active = true
        docId = id
        desired = markdown
        dark = isDark
        // Force a fresh receive() even if same note is reopened after backgrounding.
        sentDocId = null
        sync()
    }

    fun insert(name: String, mime: String, label: String) {
        if (!ready || !active) return
        val arguments = listOf(name, mime, label).joinToString(",") { JSONObject.quote(it) }
        view?.evaluateJavascript("window.plicoEditor?.insertAttachment($arguments)", null)
    }

    fun command(action: String) {
        if (ready && active) view?.evaluateJavascript("window.plicoEditor?.command(${JSONObject.quote(action)})",null)
    }

    fun toolbarVisible(visible: Boolean) {
        if (ready && active) view?.evaluateJavascript("window.plicoEditor?.toolbarVisible($visible)",null)
    }

    fun flush() {
        if (ready && active) view?.evaluateJavascript("window.plicoEditor?.flush()",null)
    }

    fun getSelectionText(onResult: (String) -> Unit) {
        val web = view
        if (!ready || !active || web == null) { onResult(""); return }
        web.evaluateJavascript("window.plicoEditor?.getSelectionText()||''") { raw ->
            val decoded = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
            onResult(decoded.trim())
        }
    }
}

/**
 * Single reusable Activity-scoped WebView so opening any note avoids a ~1s
 * Chromium + React + Tiptap cold boot and swaps documents in milliseconds.
 */
internal object WarmEditorPool {
    private var webView: WebView? = null
    private var controller: DocumentController? = null
    private var bridge: DocumentBridge? = null
    private var appContext: Context? = null
    private var nextOwnerToken = 1L
    private var activeOwnerToken = 0L
    var preloadedDocId: String? = null
        private set
    var preloadedRendered: Boolean = false
        private set

    fun markRendered(docId: String) {
        if (preloadedDocId == docId) preloadedRendered = true
    }

    private fun ensureBridge(context: Context): DocumentBridge {
        val ctrl = controller ?: DocumentController().also { controller = it }
        return bridge ?: DocumentBridge(context.applicationContext, ctrl).also { bridge = it }
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    fun warm(context: Context, isDark: Boolean) {
        if (webView != null) return
        val app = context.applicationContext
        appContext = app
        val ctrl = controller ?: DocumentController().also { controller = it }
        val br = ensureBridge(app)
        val web = WebView(app).apply {
            ctrl.view = this
            ctrl.dark = isDark
            settings.javaScriptEnabled = true
            if (android.os.Build.VERSION.SDK_INT >= 35) setRequestedFrameRate(120f)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.setSupportMultipleWindows(false)
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            webViewClient = EditorClient(app)
            addJavascriptInterface(br, "PlicoNative")
            setBackgroundColor(if (isDark) 0xFF18181B.toInt() else 0xFFF5F7FC.toInt())
            loadUrl(EDITOR_URL)
        }
        webView = web
    }

    fun preload(context: Context, isDark: Boolean, docId: String, markdown: String) {
        warm(context, isDark)
        val ctrl = controller ?: return
        preloadedDocId = docId
        preloadedRendered = false
        ctrl.resetForReuse(docId, markdown, isDark)
    }

    fun getSelectionText(onResult: (String) -> Unit) {
        val ctrl = controller ?: run { onResult(""); return }
        ctrl.getSelectionText(onResult)
    }

    fun acquire(
        context: Context,
        isDark: Boolean,
        docId: String,
        markdown: String,
        callbacks: DocumentCallbacks,
    ): Triple<WebView, DocumentController, Long> {
        warm(context, isDark)
        val web = checkNotNull(webView)
        val ctrl = checkNotNull(controller)
        val br = ensureBridge(context)
        val token = nextOwnerToken++
        activeOwnerToken = token
        br.callbacks = callbacks
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.onResume()
        web.setBackgroundColor(if (isDark) 0xFF18181B.toInt() else 0xFFF5F7FC.toInt())
        ctrl.view = web
        if (preloadedDocId == docId && ctrl.desired == markdown && ctrl.dark == isDark) {
            ctrl.active = true
            if (preloadedRendered) callbacks.onRendered()
            else ctrl.sync()
        } else {
            preloadedDocId = docId
            preloadedRendered = false
            ctrl.resetForReuse(docId, markdown, isDark)
        }
        return Triple(web, ctrl, token)
    }

    fun release(web: WebView, ownerToken: Long) {
        if (webView !== web || activeOwnerToken != ownerToken) return
        controller?.flush()
        controller?.active = false
        bridge?.callbacks = null
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.onPause()
    }

    fun trimMemory(hasActiveNote: Boolean) {
        val web = webView ?: return
        if (!hasActiveNote) {
            web.clearCache(false)
            web.onPause()
        }
    }

    fun destroy() {
        val web = webView ?: return
        controller?.flush()
        controller?.active = false
        controller?.view = null
        bridge?.callbacks = null
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.removeJavascriptInterface("PlicoNative")
        web.stopLoading()
        web.destroy()
        webView = null
        controller = null
        bridge = null
        appContext = null
    }
}

internal data class ActiveLinkInfo(val href: String, val label: String, val site: String)

internal class DocumentCallbacks(
    val onChanged: (String) -> Unit,
    val onRequestFile: () -> Unit,
    val onClipboard: () -> Unit,
    val onOpen: (String, String) -> Unit,
    val onReformat: () -> Unit,
    val onReport: (String) -> Unit,
    val onFocusChanged: (Boolean) -> Unit,
    val onRendered: () -> Unit,
    val onTableChanged: (Boolean) -> Unit,
    val onMarksChanged: (Set<String>) -> Unit,
    val onSelectionChanged: (Boolean) -> Unit,
    val onActiveLinkChanged: (ActiveLinkInfo?) -> Unit = {},
)

/**
 * Serve only the bundled editor assets from a dedicated origin. The native bridge
 * exposes document updates and attachment operations, never arbitrary core calls.
 */
private class EditorClient(private val context: Context) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.scheme != "https" || url.host != EDITOR_HOST) return null
        val path = url.path?.removePrefix("/") ?: ""
        if (path != "editor.html" && !path.matches(Regex("assets/[A-Za-z0-9._-]+"))) {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        val mime = when (path.substringAfterLast('.')) {
            "html" -> "text/html"
            "js" -> "application/javascript"
            "css" -> "text/css"
            "svg" -> "image/svg+xml"
            "woff2" -> "font/woff2"
            else -> "application/octet-stream"
        }
        return try {
            WebResourceResponse(mime, "utf-8", context.assets.open("plico-editor/$path"))
        } catch (_: Exception) {
            WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
}

private class DocumentBridge(
    private val context: Context,
    private val controller: DocumentController,
) {
    var callbacks: DocumentCallbacks? = null
    private fun dispatch(action: (DocumentCallbacks) -> Unit) {
        controller.view?.post {
            val cb = callbacks ?: return@post
            if (controller.active) action(cb)
        }
    }
    @JavascriptInterface fun ready() = controller.view?.post {
        controller.ready = true
        controller.sync()
    }
    @JavascriptInterface fun changed(markdown: String) {
        // A document update already emitted by JS still belongs to that note
        // when the user immediately starts the reverse shared transition.
        Handler(Looper.getMainLooper()).post {
            controller.accept(markdown)
            callbacks?.onChanged?.invoke(markdown)
        }
    }
    @JavascriptInterface fun requestFile() = dispatch { it.onRequestFile() }
    @JavascriptInterface fun requestClipboardImage() = dispatch { it.onClipboard() }
    @JavascriptInterface fun reformat() = dispatch { it.onReformat() }
    @JavascriptInterface fun openLink(href: String, label: String) = dispatch { it.onOpen(href, label) }
    @JavascriptInterface fun report(message: String) = dispatch { it.onReport(message) }
    @JavascriptInterface fun focusChanged(focused: Boolean) = dispatch { it.onFocusChanged(focused) }
    @JavascriptInterface fun rendered() = controller.view?.post {
        WarmEditorPool.markRendered(controller.docId)
        val cb = callbacks ?: return@post
        if (controller.active) cb.onRendered()
    }
    @JavascriptInterface fun tableChanged(active:Boolean) = dispatch { it.onTableChanged(active) }
    @JavascriptInterface fun selectionChanged(hasSelection: Boolean) = dispatch { it.onSelectionChanged(hasSelection) }
    @JavascriptInterface fun activeLinkChanged(linkJson: String) = dispatch { cb ->
        if (linkJson.isBlank()) {
            cb.onActiveLinkChanged(null)
            return@dispatch
        }
        val parsed = runCatching { JSONObject(linkJson) }.getOrNull()
        val href = parsed?.optString("href").orEmpty()
        if (href.isBlank()) {
            cb.onActiveLinkChanged(null)
        } else {
            cb.onActiveLinkChanged(
                ActiveLinkInfo(
                    href = href,
                    label = parsed?.optString("label").orEmpty(),
                    site = parsed?.optString("site").orEmpty().ifBlank { "web" },
                ),
            )
        }
    }
    @JavascriptInterface fun marksChanged(json: String) = dispatch { cb ->
        val parsed = runCatching { JSONObject(json) }.getOrNull() ?: return@dispatch
        val active = buildSet {
            parsed.keys().forEach { key -> if (parsed.optBoolean(key)) add(key) }
        }
        cb.onMarksChanged(active)
    }
    @JavascriptInterface fun attach(name: String, data: String): String = result {
        Core.call(context, "attach", obj("name" to name, "data" to data))
    }
    @JavascriptInterface fun attachment(name: String): String = result {
        Core.call(context, "attachment", obj("name" to name))
    }
    @JavascriptInterface fun linkPreview(url: String): String = result {
        Core.call(context, "link_preview", obj("url" to url)).toString()
    }
    private fun result(block: () -> Any): String = try {
        obj("ok" to true, "value" to block()).toString()
    } catch (error: Exception) {
        obj("ok" to false, "error" to (error.message ?: "Attachment unavailable")).toString()
    }
}

@Composable
fun RichDocument(
    markdown: String,
    onChange: (String) -> Unit,
    onReformat: () -> Unit,
    onError: (Throwable) -> Unit,
    modifier: Modifier = Modifier,
    docId: String = "__inline__",
    formattingBar: Boolean = false,
    onDocumentReady: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = LocalPlicoDark.current
    val density = LocalDensity.current
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
    var documentFocused by remember { mutableStateOf(false) }
    var tableActive by remember { mutableStateOf(false) }
    var hasSelection by remember { mutableStateOf(false) }
    var activeLink by remember(docId) { mutableStateOf<ActiveLinkInfo?>(null) }
    var linkCopied by remember(docId) { mutableStateOf(false) }
    var activeMarks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var firstPaint by remember(docId) { mutableStateOf(false) }
    var ownerToken by remember(docId) { mutableLongStateOf(0L) }
    val showToolbar = formattingBar && documentFocused && (keyboardVisible || tableActive || hasSelection || activeLink != null)
    LaunchedEffect(linkCopied) {
        if (linkCopied) {
            kotlinx.coroutines.delay(1500L)
            linkCopied = false
        }
    }
    var controller by remember { mutableStateOf<DocumentController?>(null) }
    val latestChange by rememberUpdatedState(onChange)
    val latestReformat by rememberUpdatedState(onReformat)
    val latestError by rememberUpdatedState(onError)
    val latestReady by rememberUpdatedState(onDocumentReady)
    LaunchedEffect(docId) {
        // Safety reveal: guarantee a note can never stall on the preview if a JS callback is dropped.
        kotlinx.coroutines.delay(550L)
        if (!firstPaint) {
            firstPaint = true
            latestReady()
        }
    }
    var pendingAttachment by remember { mutableStateOf<String?>(null) }

    fun attach(uri: Uri) {
        scope.launch {
            try {
                val (name, mime, label) = withContext(Dispatchers.IO) {
                    val type = context.contentResolver.getType(uri) ?: "application/octet-stream"
                    val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "bin"
                    val label = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "attachment.$extension"
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't read file")
                    val saved = Core.call(context, "attach", obj("name" to label, "data" to Base64.encodeToString(bytes, Base64.NO_WRAP))) as String
                    Triple(saved, type, label)
                }
                controller?.insert(name, mime, label)
            } catch (error: Exception) { latestError(error) }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::attach) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val name = pendingAttachment
        if (uri != null && name != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val data = Core.call(context, "attachment", obj("name" to name)) as String
                    context.contentResolver.openOutputStream(uri)?.use { it.write(Base64.decode(data, Base64.DEFAULT)) }
                }
            } catch (error: Exception) { latestError(error) }
        }
    }
    val callbacks = remember(docId) {
        DocumentCallbacks(
            onChanged = { latestChange(it) },
            onRequestFile = { picker.launch(arrayOf("*/*")) },
            onClipboard = {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                val uri = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).uri else null
                if (uri != null) attach(uri) else latestError(IllegalStateException("Copy an image or file first"))
            },
            onOpen = { href, label ->
                if (href.startsWith("attachment:")) {
                    val name = href.removePrefix("attachment:")
                    if (name.matches(Regex("[A-Za-z0-9._-]+"))) {
                        pendingAttachment = name
                        save.launch(label.ifBlank { name })
                    }
                } else if (Uri.parse(href).scheme in listOf("https", "http", "mailto")) {
                    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(href))) }
                    catch (error: Exception) { latestError(error) }
                }
            },
            onReformat = { latestReformat() },
            onReport = { latestError(IllegalStateException(it)) },
            onFocusChanged = { documentFocused = it },
            onRendered = { firstPaint = true; latestReady() },
            onTableChanged = { tableActive = it },
            onMarksChanged = { activeMarks = it },
            onSelectionChanged = { hasSelection = it },
            onActiveLinkChanged = { info -> activeLink = info; if (info == null) linkCopied = false },
        )
    }
    LaunchedEffect(showToolbar, controller) { controller?.toolbarVisible(showToolbar) }
    val webAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (firstPaint) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(80),
        label = "editor reveal",
    )

    Box(modifier) {
    AndroidView(
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = webAlpha },
        factory = { ctx ->
            val (web, ctrl, token) = WarmEditorPool.acquire(ctx, dark, docId, markdown, callbacks)
            controller = ctrl
            ownerToken = token
            web
        },
        update = { web ->
            val ctrl = controller ?: return@AndroidView
            ctrl.desired = markdown
            ctrl.docId = docId
            if (ctrl.dark != dark) {
                ctrl.dark = dark
                web.setBackgroundColor(if (dark) 0xFF18181B.toInt() else 0xFFF5F7FC.toInt())
            }
            ctrl.sync()
        },
        onRelease = { web ->
            WarmEditorPool.release(web, ownerToken)
        },
    )
        if(!firstPaint) {
            // Keep the formatted native preview visible until the warm WebView paints.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(horizontal=20.dp,vertical=4.dp)) {
                FullNotePreview(markdown)
            }
        }
        AnimatedVisibility(
            visible=showToolbar,
            modifier=Modifier.align(Alignment.BottomCenter).padding(horizontal=10.dp,vertical=4.dp),
            enter=fadeIn()+slideInVertically(animationSpec=spring(dampingRatio=.82f,stiffness=Spring.StiffnessMediumLow)){it/2},
            exit=fadeOut()+slideOutVertically(animationSpec=spring(dampingRatio=.9f,stiffness=Spring.StiffnessMediumLow)){it/2},
        ) {
            var colorTray by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(showToolbar, tableActive) {
                if (!showToolbar || tableActive) colorTray = null
            }
            androidx.compose.foundation.layout.Column(
                horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(6.dp),
            ) {
                // Notion-style docked link strip — completely clear of Android teardrop selection handles!
                AnimatedVisibility(visible=activeLink!=null && !tableActive) {
                    val info=activeLink
                    if(info!=null){
                        val shortUrl=remember(info.href){
                            runCatching {
                                val u=Uri.parse(info.href)
                                val host=u.host?.removePrefix("www.").orEmpty()
                                val path=u.path.orEmpty().take(24)
                                (host+path).ifBlank{info.href}
                            }.getOrDefault(info.href)
                        }
                        Row(
                            Modifier.floatingSurface(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                .padding(start=10.dp,end=6.dp,top=4.dp,bottom=4.dp),
                            verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(6.dp),
                        ){
                            Row(
                                Modifier.weight(1f,fill=false)
                                    .clickable{
                                        if(Uri.parse(info.href).scheme in listOf("https","http","mailto")){
                                            runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(info.href)))}
                                        }
                                    }
                                    .padding(vertical=4.dp,horizontal=2.dp),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(6.dp),
                            ){
                                PhIcon(R.drawable.ph_link_simple,modifier=Modifier.size(15.dp),tint=MaterialTheme.colorScheme.primary)
                                Text(shortUrl,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=170.dp))
                            }
                            Row(
                                Modifier.background(
                                    if(linkCopied)androidx.compose.ui.graphics.Color(0x2210B981) else MaterialTheme.colorScheme.surfaceContainer,
                                    androidx.compose.foundation.shape.RoundedCornerShape(50),
                                ).clickable{
                                    val clip=context.getSystemService(ClipboardManager::class.java)
                                    clip.setPrimaryClip(android.content.ClipData.newPlainText("Link",info.href))
                                    linkCopied=true
                                }.padding(horizontal=10.dp,vertical=5.dp),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(4.dp),
                            ){
                                Text(if(linkCopied)"Copied" else "Copy",style=MaterialTheme.typography.labelSmall,color=if(linkCopied)androidx.compose.ui.graphics.Color(if(dark)0xFF4FD1A5 else 0xFF059669) else MaterialTheme.colorScheme.onSurface)
                            }
                            Row(
                                Modifier.background(MaterialTheme.colorScheme.primaryContainer,androidx.compose.foundation.shape.RoundedCornerShape(50))
                                    .clickable{controller?.command("link")}
                                    .padding(horizontal=10.dp,vertical=5.dp),
                                verticalAlignment=Alignment.CenterVertically,
                            ){
                                Text("Edit",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }
                }
                AnimatedVisibility(visible=colorTray!=null && !tableActive) {
                    Row(
                        Modifier.floatingSurface(androidx.compose.foundation.shape.RoundedCornerShape(50))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal=8.dp,vertical=5.dp),
                        verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(8.dp),
                    ) {
                        val swatches = if(colorTray=="highlight") {
                            if(dark) listOf(
                                Triple("highlight-clear",androidx.compose.ui.graphics.Color.Transparent,"Clear"),
                                Triple("highlight-yellow",androidx.compose.ui.graphics.Color(0xFF7D692B),"Yellow"),
                                Triple("highlight-blue",androidx.compose.ui.graphics.Color(0xFF2D4F87),"Blue"),
                                Triple("highlight-green",androidx.compose.ui.graphics.Color(0xFF245C48),"Green"),
                                Triple("highlight-rose",androidx.compose.ui.graphics.Color(0xFF753445),"Rose"),
                                Triple("highlight-violet",androidx.compose.ui.graphics.Color(0xFF51387D),"Violet"),
                            ) else listOf(
                                Triple("highlight-clear",androidx.compose.ui.graphics.Color.Transparent,"Clear"),
                                Triple("highlight-yellow",androidx.compose.ui.graphics.Color(0xFFF1D98B),"Yellow"),
                                Triple("highlight-blue",androidx.compose.ui.graphics.Color(0xFFB9D4FF),"Blue"),
                                Triple("highlight-green",androidx.compose.ui.graphics.Color(0xFFB7EBD4),"Green"),
                                Triple("highlight-rose",androidx.compose.ui.graphics.Color(0xFFF8C6CF),"Rose"),
                                Triple("highlight-violet",androidx.compose.ui.graphics.Color(0xFFD7C4F7),"Violet"),
                            )
                        } else listOf(
                            Triple("text-default",androidx.compose.ui.graphics.Color.Transparent,"Default"),
                            Triple("text-blue",androidx.compose.ui.graphics.Color(if(dark)0xFF7BB0FF else 0xFF3B82F6),"Blue"),
                            Triple("text-green",androidx.compose.ui.graphics.Color(if(dark)0xFF5EE6B3 else 0xFF10B981),"Green"),
                            Triple("text-amber",androidx.compose.ui.graphics.Color(if(dark)0xFFF6B74B else 0xFFD97706),"Amber"),
                            Triple("text-rose",androidx.compose.ui.graphics.Color(if(dark)0xFFFF8EA0 else 0xFFE11D48),"Rose"),
                            Triple("text-violet",androidx.compose.ui.graphics.Color(if(dark)0xFFBFA6FF else 0xFF7C3AED),"Violet"),
                        )
                        swatches.forEach { (action, color, label) ->
                            Box(
                                Modifier.size(28.dp)
                                    .background(if(color==androidx.compose.ui.graphics.Color.Transparent)MaterialTheme.colorScheme.surfaceContainerLow else color, androidx.compose.foundation.shape.CircleShape)
                                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f), androidx.compose.foundation.shape.CircleShape)
                                    .clickable { controller?.command(action); colorTray = null },
                                contentAlignment=Alignment.Center,
                            ) {
                                if(color==androidx.compose.ui.graphics.Color.Transparent){
                                    PhIcon(R.drawable.ph_x, label, modifier=Modifier.size(13.dp), tint=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.floatingSurface(androidx.compose.foundation.shape.RoundedCornerShape(50))
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal=6.dp,vertical=2.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(2.dp),
                ) {
                    val actions = if(tableActive) listOf(
                        Triple("table-row",R.drawable.ph_rows,"+ Row"),
                        Triple("table-column",R.drawable.ph_columns,"+ Col"),
                        Triple("table-row-before",R.drawable.ph_rows,"Row ↑"),
                        Triple("table-column-before",R.drawable.ph_columns,"Col ←"),
                        Triple("table-header",R.drawable.ph_table,"Header"),
                        Triple("table-move-row-up",R.drawable.ph_rows,"Move ↑"),
                        Triple("table-move-row-down",R.drawable.ph_rows,"Move ↓"),
                        Triple("table-move-col-left",R.drawable.ph_columns,"Move ←"),
                        Triple("table-move-col-right",R.drawable.ph_columns,"Move →"),
                        Triple("table-delete-row",R.drawable.ph_minus,"Del row"),
                        Triple("table-delete-column",R.drawable.ph_minus,"Del col"),
                        Triple("table-delete",R.drawable.ph_trash,"Delete table"),
                        Triple("undo",R.drawable.ph_arrow_counter_clockwise,"Undo"),
                    ) else listOf(
                        Triple("blocks",R.drawable.ph_plus,"Insert block"),
                        Triple("heading",R.drawable.ph_text_h,"Heading"),
                        Triple("bold",R.drawable.ph_text_b,"Bold"),
                        Triple("italic",R.drawable.ph_text_italic,"Italic"),
                        Triple("strike",R.drawable.ph_text_strikethrough,"Strikethrough"),
                        Triple("__text_color__",R.drawable.ph_text_aa,"Text color"),
                        Triple("__highlight__",R.drawable.ph_highlighter,"Highlight"),
                        Triple("link",R.drawable.ph_link_simple,"Link"),
                        Triple("callout",R.drawable.ph_quotes,"Callout"),
                        Triple("embed",R.drawable.ph_globe,"Embed"),
                        Triple("bullet",R.drawable.ph_list_bullets,"Bulleted list"),
                        Triple("task",R.drawable.ph_list_checks,"Checklist"),
                        Triple("quote",R.drawable.ph_quotes,"Quote"),
                        Triple("code",R.drawable.ph_code,"Inline code"),
                        Triple("block-move-up",R.drawable.ph_rows,"Move up"),
                        Triple("block-move-down",R.drawable.ph_rows,"Move down"),
                        Triple("block-duplicate",R.drawable.ph_file_text,"Duplicate"),
                        Triple("attachment",R.drawable.ph_paperclip,"Attach file"),
                        Triple("undo",R.drawable.ph_arrow_counter_clockwise,"Undo"),
                        Triple("redo",R.drawable.ph_arrow_clockwise,"Redo"),
                    )
                    actions.forEach { (action,icon,label) ->
                        val isActive = action in activeMarks ||
                            (action=="__highlight__" && colorTray=="highlight") ||
                            (action=="__text_color__" && colorTray=="text")
                        val chipText = when {
                            tableActive && action in listOf("table-row","table-column","table-row-before","table-column-before","table-header","table-move-row-up","table-move-row-down","table-move-col-left","table-move-col-right","table-delete-row","table-delete-column") -> label
                            action in listOf("callout","embed","block-move-up","block-move-down","block-duplicate") -> label
                            else -> null
                        }
                        if(chipText != null){
                            MotionAction(
                                onClick={ controller?.command(action) },
                                modifier=Modifier.height(34.dp),
                                primary=false,
                            ) {
                                PhIcon(icon,label,modifier=Modifier.size(15.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
                                Spacer(Modifier.size(4.dp))
                                Text(chipText,color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.labelSmall)
                            }
                        } else MotionIconButton(
                            onClick={
                                when(action){
                                    "__highlight__" -> colorTray = if(colorTray=="highlight") null else "highlight"
                                    "__text_color__" -> colorTray = if(colorTray=="text") null else "text"
                                    else -> { colorTray = null; controller?.command(action) }
                                }
                            },
                            modifier=Modifier.size(38.dp).background(
                                if(isActive)MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                                androidx.compose.foundation.shape.RoundedCornerShape(50),
                            ),
                        ) {
                            PhIcon(icon,label,modifier=Modifier.size(19.dp),tint=if(isActive)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}
