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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream

private const val EDITOR_HOST = "plico.local"
private const val EDITOR_URL = "https://$EDITOR_HOST/editor.html"

private class DocumentController {
    var view: WebView? = null
    var ready = false
    var active = true
    var desired = ""
    var dark = false
    private var sent: String? = null
    private var sentDark: Boolean? = null

    fun sync() {
        val web = view ?: return
        if (!ready || !active || (sent == desired && sentDark == dark)) return
        sent = desired
        sentDark = dark
        web.evaluateJavascript("window.plicoEditor?.receive(${JSONObject.quote(desired)},$dark)", null)
    }

    fun accept(value: String) {
        desired = value
        sent = value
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
}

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
    private val onChanged: (String) -> Unit,
    private val onRequestFile: () -> Unit,
    private val onClipboard: () -> Unit,
    private val onOpen: (String, String) -> Unit,
    private val onReformat: () -> Unit,
    private val onReport: (String) -> Unit,
    private val onFocusChanged: (Boolean) -> Unit,
    private val onRendered: () -> Unit,
) {
    private fun dispatch(action: () -> Unit) {
        controller.view?.post { if (controller.active) action() }
    }
    @JavascriptInterface fun ready() = dispatch {
        controller.ready = true
        controller.sync()
    }
    @JavascriptInterface fun changed(markdown: String) {
        // A document update already emitted by JS still belongs to that note
        // when the user immediately starts the reverse shared transition.
        Handler(Looper.getMainLooper()).post {
            controller.accept(markdown)
            onChanged(markdown)
        }
    }
    @JavascriptInterface fun requestFile() = dispatch(onRequestFile)
    @JavascriptInterface fun requestClipboardImage() = dispatch(onClipboard)
    @JavascriptInterface fun reformat() = dispatch(onReformat)
    @JavascriptInterface fun openLink(href: String, label: String) = dispatch { onOpen(href, label) }
    @JavascriptInterface fun report(message: String) = dispatch { onReport(message) }
    @JavascriptInterface fun focusChanged(focused: Boolean) = dispatch { onFocusChanged(focused) }
    @JavascriptInterface fun rendered() = dispatch(onRendered)
    @JavascriptInterface fun attach(name: String, data: String): String = result {
        Core.call(context, "attach", obj("name" to name, "data" to data))
    }
    @JavascriptInterface fun attachment(name: String): String = result {
        Core.call(context, "attachment", obj("name" to name))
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
    formattingBar: Boolean = false,
    onDocumentReady: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val haze = rememberHazeState()
    val density = LocalDensity.current
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
    var documentFocused by remember { mutableStateOf(false) }
    var firstPaint by remember { mutableStateOf(false) }
    val showToolbar = formattingBar && keyboardVisible && documentFocused
    val controller = remember { DocumentController() }
    val latestChange by rememberUpdatedState(onChange)
    val latestReformat by rememberUpdatedState(onReformat)
    val latestError by rememberUpdatedState(onError)
    val latestReady by rememberUpdatedState(onDocumentReady)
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
                controller.insert(name, mime, label)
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
    val bridge = remember(controller) {
        DocumentBridge(context, controller, { latestChange(it) },
            { picker.launch(arrayOf("*/*")) },
            {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                val uri = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).uri else null
                if (uri != null) attach(uri) else latestError(IllegalStateException("Copy an image or file first"))
            },
            { href, label ->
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
            { latestReformat() },
            { latestError(IllegalStateException(it)) },
            { documentFocused = it },
            { firstPaint = true; latestReady() },
        )
    }
    LaunchedEffect(showToolbar) { controller.toolbarVisible(showToolbar) }

    Box(modifier) {
    AndroidView(
        modifier = Modifier.fillMaxSize().then(if(showToolbar)Modifier.hazeSource(haze) else Modifier),
        factory = { ctx ->
            WebView(ctx).apply {
                controller.view = this
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.setSupportMultipleWindows(false)
                webViewClient = EditorClient(ctx)
                addJavascriptInterface(bridge, "PlicoNative")
                setBackgroundColor(if (dark) 0xFF121923.toInt() else 0xFFF9FAFC.toInt())
                loadUrl(EDITOR_URL)
            }
        },
        update = { web ->
            controller.desired = markdown
            controller.dark = dark
            web.setBackgroundColor(if (dark) 0xFF121923.toInt() else 0xFFF9FAFC.toInt())
            controller.sync()
        },
        onRelease = { web ->
            controller.active = false
            controller.view = null
            web.removeJavascriptInterface("PlicoNative")
            web.stopLoading()
            web.destroy()
        },
    )
        if(!firstPaint) {
            // The old note preview remains visible until the editor has actually
            // applied its Markdown. This also covers the first WebView paint.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(horizontal=24.dp,vertical=4.dp)) {
                Text(noteExcerpt(markdown).take(500),style=MaterialTheme.typography.bodyMedium,
                    color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=12,overflow=TextOverflow.Ellipsis)
            }
        }
        AnimatedVisibility(
            visible=showToolbar,
            modifier=Modifier.align(Alignment.BottomCenter).padding(horizontal=12.dp,vertical=8.dp),
            enter=fadeIn()+slideInVertically(animationSpec=spring(dampingRatio=.78f,stiffness=Spring.StiffnessMediumLow)){it/2},
            exit=fadeOut()+slideOutVertically(animationSpec=spring(dampingRatio=.9f,stiffness=Spring.StiffnessMediumLow)){it/2},
        ) {
            Row(
                Modifier.frostedSurface(haze,PlicoSquircle(22.dp)).horizontalScroll(rememberScrollState()).padding(horizontal=4.dp,vertical=2.dp),
                verticalAlignment=Alignment.CenterVertically,
            ) {
                val actions = listOf(
                    Triple("blocks",R.drawable.ph_plus,"Insert block"),
                    Triple("bold",R.drawable.ph_text_b,"Bold"),
                    Triple("italic",R.drawable.ph_text_italic,"Italic"),
                    Triple("bullet",R.drawable.ph_list_bullets,"Bulleted list"),
                    Triple("task",R.drawable.ph_list_checks,"Checklist"),
                    Triple("attachment",R.drawable.ph_paperclip,"Attach file"),
                    Triple("undo",R.drawable.ph_arrow_counter_clockwise,"Undo"),
                    Triple("redo",R.drawable.ph_arrow_clockwise,"Redo"),
                )
                actions.forEach { (action,icon,label) ->
                    MotionIconButton(onClick={controller.command(action)}) { PhIcon(icon,label,modifier=Modifier.size(21.dp),tint=MaterialTheme.colorScheme.onSurface) }
                }
            }
        }
    }
}
