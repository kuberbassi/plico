package com.plico.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private val light = lightColorScheme(
    primary=Color(0xFF3162E8),onPrimary=Color.White,primaryContainer=Color(0xFFDBE4FB),
    onPrimaryContainer=Color(0xFF2250D4),secondaryContainer=Color(0xFFD4F0E6),
    onSecondaryContainer=Color(0xFF0B7D67),background=Color(0xFFE1EAFE),surface=Color(0xFFF5F7FC),
    surfaceContainer=Color(0xFFEEF2F9),surfaceContainerLow=Color(0xFFF8FAFF),onSurface=Color(0xFF111827),
    onSurfaceVariant=Color(0xFF475569),outline=Color(0xFFC8D3E6)
)
private val dark = darkColorScheme(
    primary=Color(0xFF386EED),onPrimary=Color.White,primaryContainer=Color(0xFF252B3B),
    onPrimaryContainer=Color(0xFF6D98FA),secondaryContainer=Color(0xFF182B25),
    onSecondaryContainer=Color(0xFF4FD1A5),background=Color(0xFF151722),surface=Color(0xFF18181B),
    surfaceContainer=Color(0xFF141417),surfaceContainerLow=Color(0xFF1C1C20),
    onSurface=Color(0xFFF4F4F6),onSurfaceVariant=Color(0xFFB4B4BD),outline=Color(0xFF2E2E35)
)
private data class Destination(val id:String,val label:String,val icon:Int)
private val destinations=listOf(
    Destination("all","All items",R.drawable.ph_book_open_text),
    Destination("notes","Notes",R.drawable.ph_file_text),
    Destination("todos","Todos",R.drawable.ph_list_checks),
    Destination("favorites","Favourites",R.drawable.ph_star),
    Destination("recent","Recent",R.drawable.ph_clock),
    Destination("archive","Archive",R.drawable.ph_archive),
    Destination("bin","Bin",R.drawable.ph_trash),
)
private data class Revision(
    val id:String,
    val original:String,
    val proposed:String,
    val mode:String="format",
    val originalWords:Int=0,
    val revisedWords:Int=0,
    val preservedUrls:Int=0,
    val totalUrls:Int=0,
    val preservedAttachments:Int=0,
    val totalAttachments:Int=0,
    val preservedEmbeds:Int=0,
    val totalEmbeds:Int=0,
    val preservedCode:Int=0,
    val totalCode:Int=0,
    val warnings:List<String> = emptyList(),
)
private val io = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun PhIcon(id:Int,description:String?=null,modifier:Modifier=Modifier.size(22.dp),tint:Color=MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(painterResource(id),contentDescription=description,modifier=modifier,tint=tint)
}

class MainActivity: ComponentActivity() {
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val currentDisplay=if(Build.VERSION.SDK_INT>=30)display else @Suppress("DEPRECATION") windowManager.defaultDisplay
        if(currentDisplay?.supportedModes?.any{it.refreshRate>=119f}==true){
            window.attributes=window.attributes.apply{preferredRefreshRate=120f}
            if(Build.VERSION.SDK_INT>=35)window.decorView.setRequestedFrameRate(120f)
        }
        BinWorker.schedule(this)
        Reminders.createChannel(this)
        com.plico.app.updates.AndroidUpdateManager(this).cleanupStaleUpdates()
        com.plico.app.updates.UpdateScheduler.ensurePeriodicCheck(this)
        lifecycleScope.launch(Dispatchers.IO) {
            val updater = com.plico.app.updates.AndroidUpdateManager(this@MainActivity)
            val found = runCatching { updater.checkForUpdate() }.getOrNull()
            if (found != null) {
                updater.recordSuccessfulCheck(true)
                com.plico.app.updates.AndroidUpdateManager.setAvailableUpdate(found)
            } else {
                updater.recordSuccessfulCheck(false)
            }
        }
        handleOAuthIntent(intent)
        intent?.getStringExtra(TodoWidgetProvider.EXTRA_ACTION)?.let{action->
            pendingWidgetAction.value=action
            intent.removeExtra(TodoWidgetProvider.EXTRA_ACTION)
        }
        setContent {
            val prefs=remember{getSharedPreferences("plico",Context.MODE_PRIVATE)}
            var themeMode by remember{mutableStateOf(prefs.getString("theme_mode","system")?:"system")}
            val systemDark=isSystemInDarkTheme()
            val isDark=when(themeMode){"dark"->true;"light"->false;else->systemDark}
            androidx.compose.runtime.SideEffect {
                val controller=androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
                controller.isAppearanceLightStatusBars=false
                controller.isAppearanceLightNavigationBars=false
            }
            androidx.compose.runtime.CompositionLocalProvider(LocalPlicoDark provides isDark){
                MaterialExpressiveTheme(colorScheme=if(isDark)dark else light,typography=PlicoTypography) {
                    Surface(Modifier.fillMaxSize(),color=Color.Transparent,contentColor=MaterialTheme.colorScheme.onSurface) {
                        Plico(
                            themeMode=themeMode,
                            onThemeMode={next->themeMode=next;prefs.edit().putString("theme_mode",next).apply()},
                            widgetAction=pendingWidgetAction.value,
                            onWidgetActionHandled={pendingWidgetAction.value=null},
                        )
                    }
                }
            }
        }
    }

    private val pendingWidgetAction=mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOAuthIntent(intent)
        intent.getStringExtra(TodoWidgetProvider.EXTRA_ACTION)?.let{action->
            pendingWidgetAction.value=action
            intent.removeExtra(TodoWidgetProvider.EXTRA_ACTION)
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { Drive.completePendingOAuth() }
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "com.plico.app" && uri.path == "/oauth2redirect") {
            lifecycleScope.launch { Drive.completePendingOAuth() }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_BACKGROUND) {
            WarmEditorPool.trimMemory(hasActiveNote = false)
        }
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            Drive.cancelPendingOAuth()
            WarmEditorPool.destroy()
        }
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Plico(themeMode:String,onThemeMode:(String)->Unit,widgetAction:String?=null,onWidgetActionHandled:()->Unit={}) {
    val isDark=LocalPlicoDark.current
    val context=LocalContext.current
    val prefs=remember{context.getSharedPreferences("plico",Context.MODE_PRIVATE)}
    var showOnboarding by remember{mutableStateOf(!prefs.getBoolean("onboarded",false))}
    var notesLayout by remember{mutableStateOf(prefs.getString("notes_layout","grid")?:"grid")}
    var sortBy by remember{mutableStateOf(when(prefs.getString("notes_sort","created-desc")){"updated"->"updated-desc";"title"->"title-asc";"created"->"created-desc";else->prefs.getString("notes_sort","created-desc")?:"created-desc"})}
    val scope=rememberCoroutineScope()
    val snackbar=remember { SnackbarHostState() }
    var entries by remember { mutableStateOf<List<Item>>(emptyList()) }
    var initialLoaded by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val lightBars = !isDark && selected != null
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        val win = (view.context as? ComponentActivity)?.window ?: return@SideEffect
        val controller = androidx.core.view.WindowCompat.getInsetsController(win, view)
        controller.isAppearanceLightStatusBars = lightBars
        controller.isAppearanceLightNavigationBars = lightBars
    }
    var page by rememberSaveable { mutableStateOf("all") }
    var query by rememberSaveable { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<Item>?>(null) }
    var dialog by remember { mutableStateOf("") }
    var reminderId by remember { mutableStateOf<String?>(null) }
    var actionId by remember { mutableStateOf<String?>(null) }
    var folderMenu by remember { mutableStateOf<Item?>(null) }
    var createParentId by remember { mutableStateOf<String?>(null) }
    var focusTodo by remember { mutableStateOf<String?>(null) }
    var focusTitle by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableStateOf<Revision?>(null) }
    var reformatting by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(JSONObject()) }
    var connected by remember { mutableStateOf(Drive.enabled(context)) }
    var connectingDrive by remember { mutableStateOf(false) }
    var driveError by remember { mutableStateOf<String?>(null) }
    var syncing by remember { mutableStateOf(false) }
    var drawerOpen by remember { mutableStateOf(false) }
    val gridState=rememberLazyGridState()
    val item=entries.find { it.id==selected }
    val actionItem=entries.find { it.id==actionId }
    val folders=remember(entries){entries.filter { it.kind=="folder"&&!it.archived }
        .sortedWith(compareBy<Item>{it.folderOrder}.thenBy{it.created}.thenBy{it.id})}
    val currentFolder=folders.find { it.id==page }
    val notifyPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted)scope.launch(io){Reminders.schedule(context)}
    }
    fun error(e:Throwable) { scope.launch { snackbar.showSnackbar(e.message ?: "Couldn't complete the action") } }
    var restoreNeeded by remember { mutableIntStateOf(0) }
    val edits=remember{WorkspaceEdits(context,io){error(it);restoreNeeded++}}
    var editGeneration by remember { mutableLongStateOf(0L) }
    val lifecycle=(context as ComponentActivity).lifecycle
    var foreground by remember{mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    suspend fun refresh() {
        val generation=editGeneration
        edits.awaitWrites()
        val result=withContext(io){Core.list(context) to (Core.call(context,"settings") as JSONObject)}
        if(generation==editGeneration)entries=result.first
        settings=result.second
        initialLoaded=true
        TodoWidgetProvider.refresh(context)
    }
    fun sync() {
        if(!connected||syncing)return
        syncing=true
        scope.launch {
            try { edits.awaitWrites();withContext(Dispatchers.IO){Drive.sync(context)};refresh() }
            catch(e:Exception){error(e)}
            finally{syncing=false}
        }
    }
    fun connect() {
        if(connectingDrive)return
        connectingDrive=true;driveError=null
        Drive.launchOneClickSignIn(
            activityContext=context,
            onConnected={
                connected=true
                connectingDrive=false
                driveError=null
                scope.launch {
                    try { refresh() } catch(e:Exception){ error(e) }
                    snackbar.showSnackbar("Google Drive connected & synced.")
                }
            },
            onError={ msg ->
                connectingDrive=false
                connected=false
                driveError=msg
                error(IllegalStateException(msg))
            },
        )
    }
    fun patch(id:String, value:JSONObject) {
        editGeneration++
        val targetKind=entries.find{it.id==id}?.kind
        entries=entries.map { if(it.id==id)it.with(value) else it }.filter { !it.json.optBoolean("deleted") }
        edits.enqueue(id,value)
        if(targetKind=="todo"){
            scope.launch{delay(220);TodoWidgetProvider.refresh(context)}
        }
    }
    fun select(target:Item) {
        if(target.kind=="folder"){actionId=target.id;dialog="rename";return}
        if(target.trashedAt!=null)return
        edits.flush()
        // Preload the warm WebView IMMEDIATELY on tap so parsing runs in parallel with noteMorph.
        WarmEditorPool.preload(context,isDark,target.id,target.body)
        selected=target.id;focusTitle=null;patch(target.id,obj("openedAt" to System.currentTimeMillis()))
    }
    suspend fun reorderFolders(parent:String?, ids:List<String>):Boolean {
        return try {
            edits.awaitWrites()
            val reordered = withContext(io) {
                (Core.call(context,"reorder_folders",obj("folderId" to parent, "ids" to JSONArray(ids))) as JSONArray).items()
            }.associateBy(Item::id)
            entries = entries.map { current ->
                reordered[current.id]?.let { saved -> current.with(obj("folderOrder" to saved.folderOrder)) } ?: current
            }
            true
        } catch (e:Exception) {
            error(e)
            refresh()
            false
        }
    }
    fun create(kind:String,title:String="",folderId:String?=currentFolder?.id) {
        scope.launch {
            try {
                edits.awaitWrites()
                val new=withContext(io){Item(Core.call(context,"create",obj("kind" to kind,"title" to title,"folderId" to folderId)) as JSONObject)}
                editGeneration++;entries=entries+new;query="";dialog=""
                when(kind){
                    "folder"->{page=new.id;selected=null}
                    "todo"->{if(currentFolder==null&&page!="all"&&page!="todos")page="todos";selected=null;focusTodo=new.id;TodoWidgetProvider.refresh(context)}
                    else->{if(currentFolder==null&&page!="all"&&page!="notes")page="notes";select(new);focusTitle=new.id}
                }
            } catch(e:Exception){error(e)}
        }
    }
    fun reminder(target:Item){reminderId=target.id;dialog="reminder"}
    fun action(target:Item,kind:String){actionId=target.id;dialog=kind}
    fun reformat(target:Item,mode:String){
        if(mode=="offline"){
            scope.launch{try{
                val text=withContext(io){Core.call(context,"format",obj("text" to target.body)) as String}
                patch(target.id,obj("body" to text))
            }catch(e:Exception){error(e)}}
            return
        }
        val runWithSelection: (String) -> Unit = { selectedText ->
            val input=if(mode=="table"&&selectedText.isNotBlank())selectedText else target.body
            if(input.isBlank()){error(IllegalStateException("Write some note content before running AI formatting."))}
            else if(!settings.optBoolean("geminiConfigured")){
                if(mode=="table"){
                    reformatting=target.id
                    scope.launch{
                        try{
                            val tableMd=withContext(io){Core.call(context,"table_offline",obj("text" to input)) as String}
                            val nextProposed=if(selectedText.isNotBlank())target.body.replace(selectedText,tableMd) else tableMd
                            val origWords=target.body.split(Regex("\\s+")).count{it.isNotBlank()}
                            val revWords=nextProposed.split(Regex("\\s+")).count{it.isNotBlank()}
                            revision=Revision(
                                id=target.id,original=target.body,proposed=nextProposed,mode="table",
                                originalWords=origWords,revisedWords=revWords,
                                warnings=listOf("Generated offline without Gemini. Add a Gemini API key in Settings for smart table extraction from mixed notes."),
                            )
                            dialog="revision"
                        }catch(e:Exception){error(e)}
                        finally{reformatting=null}
                    }
                } else {
                    dialog="settings"
                }
            } else {
                reformatting=target.id
                scope.launch {
                    try{
                        val res=withContext(Dispatchers.IO){Core.call(context,"gemini_review",obj("text" to input,"mode" to mode)) as JSONObject}
                        val warnArr=res.optJSONArray("warnings")
                        val warns=buildList{if(warnArr!=null)for(i in 0 until warnArr.length())add(warnArr.optString(i))}
                        val rawProposed=res.optString("markdown")
                        val proposed=if(mode=="table"&&selectedText.isNotBlank())target.body.replace(selectedText,rawProposed) else rawProposed
                        revision=Revision(
                            id=target.id,
                            original=target.body,
                            proposed=proposed,
                            mode=res.optString("mode",mode),
                            originalWords=res.optInt("originalWords"),
                            revisedWords=res.optInt("revisedWords"),
                            preservedUrls=res.optInt("preservedUrls"),
                            totalUrls=res.optInt("totalUrls"),
                            preservedAttachments=res.optInt("preservedAttachments"),
                            totalAttachments=res.optInt("totalAttachments"),
                            preservedEmbeds=res.optInt("preservedEmbeds"),
                            totalEmbeds=res.optInt("totalEmbeds"),
                            preservedCode=res.optInt("preservedCodeBlocks"),
                            totalCode=res.optInt("totalCodeBlocks"),
                            warnings=warns.filter{it.isNotBlank()},
                        )
                        dialog="revision"
                    }catch(e:Exception){error(e)}
                    finally{reformatting=null}
                }
            }
        }
        if(mode=="table") WarmEditorPool.getSelectionText(runWithSelection)
        else runWithSelection("")
    }
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver { _, event ->
            if(event==Lifecycle.Event.ON_RESUME)foreground=true
            if(event==Lifecycle.Event.ON_PAUSE){foreground=false;edits.flush()}
        }
        lifecycle.addObserver(observer)
        onDispose{lifecycle.removeObserver(observer);edits.dispose()}
    }
    LaunchedEffect(restoreNeeded){if(restoreNeeded>0)try{refresh()}catch(e:Exception){error(e)}}
    LaunchedEffect(foreground) {
        if(foreground)try{refresh();withContext(io){Reminders.deliver(context)};if(connected)sync()}catch(e:Exception){error(e)}
    }
    LaunchedEffect(page,foreground) { while(page=="bin"&&foreground){delay(60000);refresh()} }
    LaunchedEffect(connected,foreground) { while(connected&&foreground){delay(120000);sync()} }
    LaunchedEffect(query,entries) {
        if(query.isBlank())matches=null
        else {delay(160);try{edits.awaitWrites();matches=withContext(io){(Core.call(context,"search",obj("query" to query)) as JSONArray).items()}}catch(e:Exception){error(e)}}
    }
    LaunchedEffect(page,query) { gridState.scrollToItem(0) }
    LaunchedEffect(initialLoaded,isDark) {
        if(initialLoaded) {
            withFrameNanos{}
            WarmEditorPool.warm(context,isDark)
        }
    }
    LaunchedEffect(initialLoaded,widgetAction) {
        if(initialLoaded && widgetAction!=null){
            when(widgetAction){
                "open_todos" -> { selected=null; page="todos"; query="" }
                "new_todo" -> { selected=null; page="todos"; query=""; create("todo","",null) }
            }
            onWidgetActionHandled()
        }
    }
    if(showOnboarding){
        OnboardingScreen(
            isDark=isDark,
            connected=connected,
            connectingDrive=connectingDrive,
            driveError=driveError,
            geminiConfigured=settings.optBoolean("geminiConfigured"),
            snackbar=snackbar,
            onConnectDrive=::connect,
            onSaveGeminiKey={ key ->
                scope.launch {
                    try {
                        withContext(io){ Core.call(context,"gemini_config",obj("key" to key)) }
                        refresh()
                        snackbar.showSnackbar(if(key.isBlank())"Gemini API key removed." else "Gemini API key saved.")
                    } catch(e:Exception){ error(e) }
                }
            },
            onFinish={
                prefs.edit().putBoolean("onboarded",true).apply()
                showOnboarding=false
            },
        )
        return
    }
    BackHandler(selected!=null&&!drawerOpen){edits.flush();selected=null}
    BackHandler(drawerOpen){drawerOpen=false}
    Box(Modifier.fillMaxSize()) {
        PlicoGrainBackdrop(isDark)
        // Match status bar and navigation bar strips cleanly to the open full-screen note surface.
        AnimatedVisibility(visible=item!=null,enter=fadeIn(tween(180)),exit=fadeOut(tween(140)),modifier=Modifier.fillMaxSize()){
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        }
        Scaffold(snackbarHost={SnackbarHost(snackbar)},containerColor=Color.Transparent,contentColor=MaterialTheme.colorScheme.onSurface){ padding ->
            Box(Modifier.padding(padding).consumeWindowInsets(padding).displayCutoutPadding().imePadding().fillMaxSize()) {
                AnimatedContent(
                    targetState=item?.id,
                    transitionSpec={
                        if(targetState!=null){
                            (fadeIn(tween(160))+slideInVertically(spring(dampingRatio=.88f,stiffness=420f)){ it/28 }) togetherWith fadeOut(tween(110))
                        }else{
                            fadeIn(tween(150)) togetherWith fadeOut(tween(110))
                        }
                    },
                    label="Workspace to note",
                    modifier=Modifier.fillMaxSize(),
                ) { screenId ->
                    val screenItem=entries.find { it.id==screenId }
                    if(screenItem!=null) {
                        key(screenId){
                            var livePainted by remember(screenId){mutableStateOf(false)}
                            Box(Modifier.fillMaxSize()){
                                // Keep TransitionNotePreview visible underneath while the warm preloaded WebView
                                // mounts immediately and fades in seamlessly on first paint (zero wait/stall).
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)){
                                    if(!livePainted)TransitionNotePreview(screenItem,folders)
                                }
                                Editor(screenItem,folders,Modifier.fillMaxSize(),focusTitle==screenItem.id,
                                    onBack={edits.flush();selected=null},onPatch={patch(screenItem.id,it)},onMove={action(screenItem,"move")},
                                    onReminder={reminder(screenItem)},onDelete={action(screenItem,"delete")},onError=::error,
                                    onAI={mode->reformat(screenItem,mode)},busy=reformatting==screenItem.id,
                                    onNotice={msg->scope.launch{snackbar.showSnackbar(msg)}},
                                    onDocumentReady={livePainted=true},transparentSurface=!livePainted)
                            }
                        }
                    }else if(screenId==null){
                        val list=remember(query,page,matches,entries,sortBy){(if(query.isNotBlank()&&page!="bin")matches.orEmpty() else entries.filter {
                            (page=="bin" || it.trashedAt==null) && it.kind!="folder"&&when(page){
                                "bin"->it.trashedAt!=null&&(query.isBlank()||(it.title+" "+it.body).contains(query.trim(),ignoreCase=true))
                                "archive"->it.archived
                                "notes"->!it.archived&&it.kind=="note"
                                "todos"->!it.archived&&it.kind=="todo"
                                "favorites"->!it.archived&&it.favorite
                                "recent"->!it.archived&&it.opened!=null
                                "all"->!it.archived
                                else->!it.archived&&it.folder==page
                            }
                        }).let { collection ->
                            when {
                                page=="recent" -> collection.sortedByDescending{it.opened?:0L}
                                page=="todos" -> collection.sortedWith(compareByDescending<Item>{it.created}.thenByDescending{it.id})
                                sortBy=="created-asc" -> collection.sortedWith(compareBy<Item>{it.created}.thenBy{it.id})
                                sortBy=="updated-desc" || sortBy=="updated" -> collection.sortedWith(compareByDescending<Item>{it.updated}.thenByDescending{it.id})
                                sortBy=="updated-asc" -> collection.sortedWith(compareBy<Item>{it.updated}.thenBy{it.id})
                                sortBy=="title-asc" || sortBy=="title" -> collection.sortedWith(compareBy<Item>{it.displayTitle.lowercase()}.thenByDescending{it.created})
                                sortBy=="title-desc" -> collection.sortedWith(compareByDescending<Item>{it.displayTitle.lowercase()}.thenByDescending{it.created})
                                else -> collection.sortedWith(compareByDescending<Item>{it.created}.thenByDescending{it.id})
                            }
                        }}
                        val binCount=remember(entries){entries.count{it.trashedAt!=null}}
                        val folderShelf = remember(query,page,folders,currentFolder){if(query.isBlank()&&(page=="all"||currentFolder!=null))folders.filter{it.folder==currentFolder?.id}else emptyList()}
                        androidx.compose.animation.AnimatedVisibility(
                            visible=initialLoaded,
                            enter=fadeIn(tween(240)),
                            modifier=Modifier.fillMaxSize(),
                        ) {
                        WorkspaceContent(
                            modifier=Modifier.fillMaxSize(),gridState=gridState,
                            title=if(query.isNotBlank())"Search results" else currentFolder?.displayTitle?:destinations.find{it.id==page}?.label?:"All items",
                            page=page,query=query,items=list,subfolders=folderShelf,
                            currentFolder=currentFolder,focusTodo=focusTodo,
                            onQuery={query=it},onDrawer={drawerOpen=true},
                            onCreate={if(it=="folder-dialog"){createParentId=currentFolder?.id;dialog="folder"} else create(it)},onFolder={page=it.id;query=""},onOpen={select(it)},
                            onPatch={target,value->patch(target.id,value)},onReminder={reminder(it)},
                            onMove={action(it,"move")},onDelete={action(it,"delete")},
                            onNewTodo={target->create("todo","",target.folder)},onFocusHandled={focusTodo=null},
                            onReorder={ids->reorderFolders(currentFolder?.id,ids)},
                            onReorderTodos={reordered->
                                val top=maxOf(reordered.maxOfOrNull{it.created}?:0L,System.currentTimeMillis())
                                reordered.forEachIndexed{idx,todo->
                                    val nextCreated=top-idx
                                    if(todo.created!=nextCreated)patch(todo.id,obj("createdAt" to nextCreated))
                                }
                            },
                            onFolderOptions={folderMenu=it},
                            notesLayout=notesLayout,
                            onNotesLayout={next->notesLayout=next;prefs.edit().putString("notes_layout",next).apply()},
                            sortBy=sortBy,
                            onSortBy={next->sortBy=next;prefs.edit().putString("notes_sort",next).apply()},
                            binCount=binCount,
                            binRetentionDays=settings.optInt("binRetentionDays", 15),
                            onEmptyBin={dialog="empty_bin"},
                            isDark=isDark,onToggleTheme={onThemeMode(if(isDark)"light" else "dark")},
                        )
                        }
                    }else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                }
            }
        }
        AnimatedVisibility(visible=drawerOpen,enter=fadeIn(tween(115)),exit=fadeOut(tween(130)),modifier=Modifier.fillMaxSize()){
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.32f)).then(
                if(drawerOpen)Modifier.clickable(interactionSource=remember{MutableInteractionSource()},indication=null){drawerOpen=false} else Modifier
            ))
        }
        AnimatedVisibility(visible=drawerOpen,enter=slideInHorizontally(spring(dampingRatio=.86f,stiffness=380f)){ -it },
            exit=slideOutHorizontally(spring(dampingRatio=1f,stiffness=520f)){ -it },modifier=Modifier.align(Alignment.CenterStart)){
            Column(Modifier.fillMaxHeight().width(304.dp).clip(PlicoSquircle(22.dp)).background(MaterialTheme.colorScheme.surfaceContainer).statusBarsPadding().navigationBarsPadding()){
            Spacer(Modifier.height(23.dp))
            Row(Modifier.padding(horizontal=24.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Image(painterResource(R.drawable.plico_icon),contentDescription=null,modifier=Modifier.size(40.dp).clip(PlicoSquircle(12.dp)))
                Column{
                    Row(verticalAlignment=Alignment.Bottom){
                        Text("Plico",fontFamily=PlicoDisplayFont,fontSize=26.sp,fontWeight=FontWeight.Bold,letterSpacing=(-.8).sp,lineHeight=26.sp,color=MaterialTheme.colorScheme.onSurface)
                        Text(".",fontFamily=PlicoDisplayFont,fontSize=26.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onPrimaryContainer,lineHeight=26.sp)
                    }
                    Text("Notes. Todos. Clarity.",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            destinations.forEach { destination ->
                DrawerEntry(destination.label,destination.icon,page==destination.id,{edits.flush();page=destination.id;selected=null;query="";drawerOpen=false},Modifier.padding(horizontal=12.dp))
            }
            Row(Modifier.fillMaxWidth().padding(start=26.dp,end=16.dp,top=18.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Folders",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick={createParentId=currentFolder?.id;dialog="folder";drawerOpen=false}){PhIcon(R.drawable.ph_folder_plus,"New folder")}
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                @Composable fun Branch(parent:String?,depth:Int,visited:Set<String>){
                    folders.filter { it.folder==parent&&it.id !in visited }.forEach { f ->
                        DrawerEntry(
                            f.displayTitle,R.drawable.ph_folder,page==f.id,
                            onClick={edits.flush();page=f.id;selected=null;query="";drawerOpen=false},
                            modifier=Modifier.padding(start=(12+depth*14).dp,end=12.dp),
                            onLongClick={folderMenu=f},
                            trailing={
                                MotionIconButton(onClick={folderMenu=f},modifier=Modifier.size(30.dp)){
                                    PhIcon(R.drawable.ph_dots_three,"Folder options",modifier=Modifier.size(16.dp))
                                }
                            },
                        )
                        Branch(f.id,depth+1,visited+f.id)
                    }
                }
                Branch(null,0,emptySet())
            }
            val drawerUpdate by com.plico.app.updates.AndroidUpdateManager.availableUpdate.collectAsState()
            val lastSyncText = remember(settings) { formatLastSyncLabel(settings.optString("lastSync", "")) }
            DrawerEntry(
                "Settings",R.drawable.ph_gear,false,{dialog="settings";drawerOpen=false},Modifier.padding(horizontal=12.dp),
                trailing=if(drawerUpdate!=null){{Box(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary).padding(horizontal=7.dp,vertical=2.dp)){Text("v${drawerUpdate!!.version}",style=MaterialTheme.typography.labelSmall,color=Color.White)}}}else null,
            )
            Row(Modifier.padding(24.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(3.dp)))
                Text(if(connected) (if(syncing) "Syncing..." else lastSyncText) else "Stored on this device",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            }
        }
    }
    val coldStartUpdate by com.plico.app.updates.AndroidUpdateManager.availableUpdate.collectAsState()
    var dismissedUpdateVer by remember { mutableStateOf<String?>(null) }
    if (coldStartUpdate != null && dismissedUpdateVer != coldStartUpdate!!.version && dialog != "settings") {
        AlertDialog(
            onDismissRequest = { dismissedUpdateVer = coldStartUpdate!!.version },
            title = { Text("Plico v${coldStartUpdate!!.version} available", fontFamily = PlicoDisplayFont, fontWeight = FontWeight.Bold) },
            text = {
                val firstLine = coldStartUpdate!!.notes.lineSequence().map { it.trim().removePrefix("- ").removePrefix("* ") }.firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                Text(firstLine ?: "A newer version of Plico is ready to install.", style = MaterialTheme.typography.bodyMedium)
            },
            dismissButton = { TextButton(onClick = { dismissedUpdateVer = coldStartUpdate!!.version }) { Text("Later") } },
            confirmButton = { Button(onClick = { dismissedUpdateVer = coldStartUpdate!!.version; dialog = "settings" }, shape = RoundedCornerShape(50)) { Text("Update") } },
        )
    }
    folderMenu?.let { target ->
        FolderActionsSheet(
            folder=target,
            onDismiss={folderMenu=null},
            onOpen={folderMenu=null;edits.flush();page=target.id;selected=null;query="";drawerOpen=false},
            onNewSubfolder={folderMenu=null;drawerOpen=false;createParentId=target.id;dialog="folder"},
            onRename={folderMenu=null;drawerOpen=false;actionId=target.id;dialog="rename"},
            onMove={folderMenu=null;drawerOpen=false;actionId=target.id;dialog="move"},
            onDelete={folderMenu=null;drawerOpen=false;actionId=target.id;dialog="delete"},
        )
    }
    when(dialog) {
        "folder","rename" -> {
            val renaming=dialog=="rename"
            val parentName=if(!renaming)folders.find{it.id==createParentId}?.displayTitle else null
            var name by remember(actionId,dialog){mutableStateOf(if(renaming)actionItem?.title.orEmpty() else "")}
            ModalBottomSheet(
                onDismissRequest={dialog="";createParentId=null},
                shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
                containerColor=MaterialTheme.colorScheme.surface,
            ){
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Box(Modifier.size(42.dp).clip(PlicoSquircle(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center){
                            PhIcon(if(renaming)R.drawable.ph_text_aa else R.drawable.ph_folder_plus,modifier=Modifier.size(20.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Column(Modifier.weight(1f)){
                            Text(if(renaming)"Rename folder" else if(parentName!=null)"New subfolder" else "New folder",fontFamily=PlicoDisplayFont,fontSize=22.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
                            Text(if(parentName!=null)"Inside $parentName" else if(renaming)"Choose a new name for this folder" else "Organise notes and todos together",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextField(
                        value=name,
                        onValueChange={name=it},
                        shape=PlicoSquircle(16.dp),
                        placeholder={Text("Folder name")},
                        singleLine=true,
                        colors=TextFieldDefaults.colors(
                            focusedContainerColor=MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor=MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedIndicatorColor=Color.Transparent,
                            unfocusedIndicatorColor=Color.Transparent,
                        ),
                        modifier=Modifier.fillMaxWidth().border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.55f),PlicoSquircle(16.dp)),
                    )
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={dialog="";createParentId=null}){Text("Cancel")}
                        Spacer(Modifier.weight(1f))
                        Button(
                            shape=RoundedCornerShape(50),
                            enabled=name.isNotBlank(),
                            onClick={if(renaming&&actionItem!=null){patch(actionItem.id,obj("title" to name.trim()));dialog=""}else{create("folder",name.trim(),createParentId);createParentId=null}},
                        ){
                            Text(if(renaming)"Save name" else "Create folder",Modifier.padding(horizontal=8.dp))
                        }
                    }
                }
            }
        }
        "reminder" -> entries.find{it.id==reminderId}?.let{target ->
            ReminderDialog(target,{dialog=""},{data->
                patch(target.id,data);dialog=""
                if(Build.VERSION.SDK_INT>=33)notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
        }
        "move" -> if(actionItem!=null) {
            val excluded=remember(actionItem.id,folders){folderDescendants(actionItem.id,folders)+actionItem.id}
            ModalBottomSheet(
                onDismissRequest={dialog=""},
                shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
                containerColor=MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("Move to folder",fontFamily=PlicoDisplayFont,fontSize=22.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
                    Text(actionItem.displayTitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(bottom=8.dp))
                    SheetActionRow("Personal",R.drawable.ph_book_open_text,selected=actionItem.folder==null){patch(actionItem.id,obj("folderId" to null));dialog=""}
                    folders.filter{it.id !in excluded}.forEach{f->
                        SheetActionRow(f.displayTitle,R.drawable.ph_folder,selected=actionItem.folder==f.id){patch(actionItem.id,obj("folderId" to f.id));dialog=""}
                    }
                }
            }
        }
        "delete" -> if(actionItem!=null){
            val isNoteToBin=actionItem.kind=="note"&&actionItem.trashedAt==null
            val dangerTint=if(LocalPlicoDark.current)Color(0xFFF87171) else Color(0xFFDC2626)
            val dangerBg=Color(0xFFEF4444).copy(alpha=if(LocalPlicoDark.current)0.16f else 0.12f)
            ModalBottomSheet(
                onDismissRequest={dialog=""},
                shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
                containerColor=MaterialTheme.colorScheme.surface,
            ){
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Box(Modifier.size(42.dp).clip(PlicoSquircle(14.dp)).background(dangerBg),contentAlignment=Alignment.Center){
                            PhIcon(R.drawable.ph_trash,modifier=Modifier.size(20.dp),tint=dangerTint)
                        }
                        Column(Modifier.weight(1f)){
                            Text(if(actionItem.trashedAt!=null)"Delete permanently?" else if(isNoteToBin)"Move note to bin?" else "Delete ${actionItem.kind}?",fontFamily=PlicoDisplayFont,fontSize=22.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
                            Text(actionItem.displayTitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                    }
                    if(isNoteToBin)Text("You can restore this note from the bin for ${settings.optInt("binRetentionDays", 15)} days.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={dialog=""}){Text("Cancel")}
                        Spacer(Modifier.weight(1f))
                        Button(
                            shape=RoundedCornerShape(50),
                            colors=ButtonDefaults.buttonColors(containerColor=dangerTint,contentColor=Color.White),
                            onClick={patch(actionItem.id,if(isNoteToBin)obj("trashedAt" to System.currentTimeMillis())else obj("deleted" to true));if(selected==actionItem.id)selected=null;dialog=""},
                        ){
                            Text(if(isNoteToBin)"Move to bin" else "Delete",Modifier.padding(horizontal=8.dp))
                        }
                    }
                }
            }
        }
        "empty_bin" -> {
            val dangerTint=if(LocalPlicoDark.current)Color(0xFFF87171) else Color(0xFFDC2626)
            val dangerBg=Color(0xFFEF4444).copy(alpha=if(LocalPlicoDark.current)0.16f else 0.12f)
            val binTotal=entries.count{it.trashedAt!=null}
            ModalBottomSheet(
                onDismissRequest={dialog=""},
                shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
                containerColor=MaterialTheme.colorScheme.surface,
            ){
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Box(Modifier.size(42.dp).clip(PlicoSquircle(14.dp)).background(dangerBg),contentAlignment=Alignment.Center){
                            PhIcon(R.drawable.ph_trash,modifier=Modifier.size(20.dp),tint=dangerTint)
                        }
                        Column(Modifier.weight(1f)){
                            Text("Empty bin?",fontFamily=PlicoDisplayFont,fontSize=22.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
                            Text("Permanently delete $binTotal ${if(binTotal==1)"note" else "notes"} from the bin.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("This cannot be undone. Notes and attachments in the bin will be removed from all synced devices.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={dialog=""}){Text("Cancel")}
                        Spacer(Modifier.weight(1f))
                        Button(
                            shape=RoundedCornerShape(50),
                            colors=ButtonDefaults.buttonColors(containerColor=dangerTint,contentColor=Color.White),
                            onClick={
                                dialog=""
                                scope.launch {
                                    try {
                                        withContext(io){Core.call(context,"empty_bin")}
                                        refresh()
                                        snackbar.showSnackbar("Bin emptied.")
                                    } catch(e:Exception){ error(e) }
                                }
                            },
                        ){
                            Text("Empty bin",Modifier.padding(horizontal=8.dp))
                        }
                    }
                }
            }
        }
        "revision" -> revision?.let{candidate->
            var proposal by remember(candidate){mutableStateOf(candidate.proposed)}
            var reviewTab by remember(candidate){mutableStateOf("revised")}
            val hasWarnings=candidate.warnings.isNotEmpty()
            val sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)
            val blockSheetDrag=remember {
                object:NestedScrollConnection {
                    override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset = available.copy(x=0f)
                    override suspend fun onPostFling(consumed:Velocity,available:Velocity):Velocity = available.copy(x=0f)
                }
            }
            ModalBottomSheet(
                onDismissRequest={dialog=""},
                sheetState=sheetState,
                shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
                containerColor=MaterialTheme.colorScheme.surface,
            ){
                Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Box(Modifier.size(40.dp).clip(PlicoSquircle(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center){
                            PhIcon(R.drawable.ph_text_align_left,modifier=Modifier.size(20.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Column(Modifier.weight(1f)){
                            Text(if(candidate.mode=="snippet")"Review summary" else if(candidate.mode=="table")"Review table" else "Review revision",fontFamily=PlicoDisplayFont,fontSize=21.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
                            Text("${candidate.originalWords} → ${candidate.revisedWords} words",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.clip(RoundedCornerShape(50)).background(if(hasWarnings)Color(0x28D97706) else MaterialTheme.colorScheme.secondaryContainer).padding(horizontal=10.dp,vertical=4.dp)){
                            Text(if(hasWarnings)"Review warnings" else "All data preserved",style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.SemiBold,color=if(hasWarnings)Color(if(LocalPlicoDark.current)0xFFF6B74B else 0xFFB45309) else MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        if(candidate.totalUrls>0)Text("${candidate.preservedUrls}/${candidate.totalUrls} links",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(candidate.totalAttachments>0)Text("${candidate.preservedAttachments}/${candidate.totalAttachments} files",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(candidate.totalEmbeds>0)Text("${candidate.preservedEmbeds}/${candidate.totalEmbeds} embeds",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(candidate.totalCode>0)Text("${candidate.preservedCode}/${candidate.totalCode} code",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if(hasWarnings){
                        Column(Modifier.fillMaxWidth().clip(PlicoSquircle(12.dp)).background(Color(0x1FD97706)).border(1.dp,Color(0x4AD97706),PlicoSquircle(12.dp)).padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            candidate.warnings.forEach{w->Text("• $w",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface)}
                        }
                    }
                    Row(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainer).padding(3.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                        listOf("revised" to "Revised","edit" to "Edit","original" to "Original").forEach{(key,lbl)->
                            val active=reviewTab==key
                            Box(Modifier.clip(RoundedCornerShape(50)).background(if(active)MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent).clickable{reviewTab=key}.padding(horizontal=14.dp,vertical=6.dp)){
                                Text(lbl,style=MaterialTheme.typography.labelMedium,color=if(active)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    // Render natively so opening/closing this sheet never steals WarmEditorPool's WebView from the live note behind it.
                    Box(
                        Modifier.fillMaxWidth()
                            .heightIn(min=180.dp,max=340.dp)
                            .clip(PlicoSquircle(18.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.5f),PlicoSquircle(18.dp))
                            .nestedScroll(blockSheetDrag),
                    ){
                        when(reviewTab){
                            "revised" -> Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp)){
                                FullNotePreview(proposal,maxLines=200)
                            }
                            "edit" -> BasicTextField(
                                value=proposal,
                                onValueChange={proposal=it},
                                textStyle=TextStyle(fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,fontSize=13.sp,lineHeight=20.sp,color=MaterialTheme.colorScheme.onSurface),
                                cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
                                modifier=Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
                            )
                            else -> Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp)){
                                Text(candidate.original,style=MaterialTheme.typography.bodySmall,fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={dialog=""}){Text("Discard")}
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(shape=RoundedCornerShape(50),onClick={
                            val current=entries.find{it.id==candidate.id}
                            if(current?.body==candidate.original){
                                val joined="${current.body.trimEnd()}\n\n---\n\n${proposal.trimStart()}"
                                patch(candidate.id,obj("body" to joined));dialog=""
                            } else {error(IllegalStateException("The note changed while reformatting. Try again."));dialog=""}
                        }){Text("Insert below")}
                        Button(shape=RoundedCornerShape(50),onClick={
                            val current=entries.find{it.id==candidate.id}
                            if(current?.body==candidate.original){patch(candidate.id,obj("body" to proposal));dialog=""}
                            else{error(IllegalStateException("The note changed while reformatting. Try again."));dialog=""}
                        }){Text("Replace",Modifier.padding(horizontal=4.dp))}
                    }
                }
            }
        }
        "settings" -> SettingsDialog(settings,connected,connectingDrive,driveError,syncing,themeMode=themeMode,onThemeMode=onThemeMode,onDismiss={dialog=""},onConnect=::connect,onSync=::sync,onRefresh={scope.launch{try{refresh()}catch(e:Exception){error(e)}}},onError=::error,onDisconnect={
            Drive.cancelPendingOAuth();Drive.setEnabled(context,false);connected=false;driveError=null
            scope.launch{withContext(io){Core.call(context,"drive_disconnect")};refresh()}
        },onGemini={key,model->scope.launch{try{withContext(io){Core.call(context,"gemini_config",if(key==null)obj("model" to model)else obj("key" to key,"model" to model))};refresh()}catch(e:Exception){error(e)}}})
    }
}

private fun folderDescendants(id:String,folders:List<Item>):Set<String>{
    val result=mutableSetOf<String>()
    val stack=ArrayDeque<String>()
    stack.add(id)
    while(stack.isNotEmpty()){
        val current=stack.removeFirst()
        folders.filter{it.folder==current&&it.id !in result}.forEach{child->
            result.add(child.id)
            stack.add(child.id)
        }
    }
    return result
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerEntry(
    label:String,
    icon:Int,
    selected:Boolean,
    onClick:()->Unit,
    modifier:Modifier=Modifier,
    onLongClick:(()->Unit)?=null,
    trailing:(@Composable ()->Unit)?=null,
){
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(50)
    val interactions=remember{MutableInteractionSource()}
    val feedback=LocalHapticFeedback.current
    Row(modifier.fillMaxWidth().height(46.dp).clip(shape).background(if(selected)colors.primaryContainer else Color.Transparent)
        .combinedClickable(
            interactionSource=interactions,
            indication=null,
            role=Role.Button,
            onClick=onClick,
            onLongClick=if(onLongClick!=null){{feedback.performHapticFeedback(HapticFeedbackType.LongPress);onLongClick()}}else null,
        )
        .padding(start=16.dp,end=if(trailing!=null)8.dp else 16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)){
        PhIcon(icon,tint=if(selected)colors.onPrimaryContainer else colors.onSurfaceVariant,modifier=Modifier.size(21.dp))
        Text(label,Modifier.weight(1f),fontSize=15.sp,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Medium,color=if(selected)colors.onSurface else colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        if(selected&&trailing==null)Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(colors.primary))
        if(trailing!=null)trailing()
    }
}

@Composable
private fun SheetActionRow(
    label:String,
    icon:Int,
    selected:Boolean=false,
    danger:Boolean=false,
    onClick:()->Unit,
){
    val colors=MaterialTheme.colorScheme
    val bg=when{
        selected->colors.primaryContainer
        danger->Color(0xFFEF4444).copy(alpha=if(LocalPlicoDark.current)0.14f else 0.10f)
        else->colors.surfaceContainerLow
    }
    val tint=when{
        danger->if(LocalPlicoDark.current)Color(0xFFF87171) else Color(0xFFDC2626)
        selected->colors.onPrimaryContainer
        else->colors.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().clip(PlicoSquircle(16.dp)).background(bg).clickable(onClick=onClick)
            .padding(horizontal=14.dp,vertical=13.dp),
        verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp),
    ){
        PhIcon(icon,modifier=Modifier.size(20.dp),tint=tint)
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.Medium,color=if(danger)tint else colors.onSurface)
        if(selected)PhIcon(R.drawable.ph_check_square,modifier=Modifier.size(18.dp),tint=colors.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderActionsSheet(
    folder:Item,
    onDismiss:()->Unit,
    onOpen:()->Unit,
    onNewSubfolder:()->Unit,
    onRename:()->Unit,
    onMove:()->Unit,
    onDelete:()->Unit,
){
    ModalBottomSheet(
        onDismissRequest=onDismiss,
        shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
        containerColor=MaterialTheme.colorScheme.surface,
    ){
        Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.padding(bottom=6.dp)){
                Box(Modifier.size(40.dp).clip(PlicoSquircle(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center){
                    PhIcon(R.drawable.ph_folder,modifier=Modifier.size(20.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Column{
                    Text(folder.displayTitle,fontFamily=PlicoDisplayFont,fontSize=20.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
                    Text("Folder actions",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SheetActionRow("Open folder",R.drawable.ph_book_open_text,onClick=onOpen)
            SheetActionRow("New subfolder",R.drawable.ph_folder_plus,onClick=onNewSubfolder)
            SheetActionRow("Rename",R.drawable.ph_text_aa,onClick=onRename)
            SheetActionRow("Move to folder",R.drawable.ph_folder,onClick=onMove)
            SheetActionRow("Delete folder",R.drawable.ph_trash,danger=true,onClick=onDelete)
        }
    }
}

@Composable
private fun WorkspaceContent(
    modifier:Modifier,gridState:LazyGridState,
    title:String,page:String,query:String,items:List<Item>,subfolders:List<Item>,
    currentFolder:Item?,focusTodo:String?,onQuery:(String)->Unit,onDrawer:()->Unit,
    onCreate:(String)->Unit,onFolder:(Item)->Unit,onOpen:(Item)->Unit,onPatch:(Item,JSONObject)->Unit,
    onReminder:(Item)->Unit,onMove:(Item)->Unit,onDelete:(Item)->Unit,onNewTodo:(Item)->Unit,onFocusHandled:()->Unit,
    onReorder:suspend (List<String>)->Boolean,
    onReorderTodos:(List<Item>)->Unit,
    onFolderOptions:(Item)->Unit,
    notesLayout:String,
    onNotesLayout:(String)->Unit,
    sortBy:String,
    onSortBy:(String)->Unit,
    binCount:Int,
    binRetentionDays:Int = 15,
    onEmptyBin:()->Unit,
    isDark:Boolean,onToggleTheme:()->Unit,
) {
    val titleEntries=if(subfolders.isEmpty())1 else 2
    val grouped=query.isBlank()&&(page=="all"||currentFolder!=null)
    val noteItems=remember(items){items.filter{it.kind=="note"}}
    // On All items / grouped views, keep Todos in their manual/created order so sort filters only affect Notes.
    val todoItems=remember(items,page){
        items.filter{it.kind=="todo"}.sortedWith(
            if(page=="recent") compareByDescending<Item>{it.opened?:0L}
            else compareByDescending<Item>{it.created}.thenByDescending{it.id}
        )
    }
    val displayItems=when {
        grouped -> todoItems + noteItems
        page=="todos" -> todoItems
        page=="recent" -> items
        items.isNotEmpty() && items.all{it.kind=="todo"} -> todoItems
        else -> items
    }
    var draggingTodoId by remember{mutableStateOf<String?>(null)}
    var todoDropTargetIdx by remember{mutableStateOf<Int?>(null)}
    LaunchedEffect(focusTodo,items.size){
        if(focusTodo!=null){
            val index=displayItems.indexOfFirst{it.id==focusTodo}
            if(index>=0)gridState.animateScrollToItem(titleEntries+index+if(grouped)1 else 0)
        }
    }
    val backdropInk=Color.White
    val backdropSub=Color(0xE0FFFFFF)
    Box(modifier.fillMaxSize()){
        LazyVerticalGrid(
            columns=GridCells.Adaptive(minSize=148.dp),state=gridState,
            modifier=Modifier.fillMaxSize(),
            contentPadding=PaddingValues(start=16.dp,end=16.dp,top=84.dp,bottom=108.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
        ){
            item(key="heading",contentType="heading",span={GridItemSpan(maxLineSpan)}){
                Row(Modifier.fillMaxWidth().padding(start=4.dp,end=4.dp,top=10.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(title,fontFamily=PlicoDisplayFont,fontSize=36.sp,fontWeight=FontWeight.Bold,letterSpacing=(-1.0).sp,color=backdropInk)
                        Spacer(Modifier.height(5.dp))
                        Text(if(grouped)"${noteItems.size} ${if(noteItems.size==1)"note" else "notes"}, ${todoItems.size} ${if(todoItems.size==1)"todo" else "todos"}" else "${items.size} ${if(items.size==1)"item" else "items"}",style=MaterialTheme.typography.bodySmall,color=backdropSub)
                    }
                    if(page=="bin"&&binCount>0){
                        Button(
                            onClick=onEmptyBin,
                            shape=RoundedCornerShape(50),
                            colors=ButtonDefaults.buttonColors(containerColor=if(LocalPlicoDark.current)Color(0xFFDC2626) else Color(0xFFB91C1C),contentColor=Color.White),
                            contentPadding=PaddingValues(horizontal=14.dp,vertical=8.dp),
                        ){
                            PhIcon(R.drawable.ph_trash,tint=Color.White,modifier=Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Empty bin",style=MaterialTheme.typography.labelLarge)
                        }
                    } else if(page!="bin"&&page!="todos"){
                        var sortMenu by remember{mutableStateOf(false)}
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            Box{
                                Row(
                                    Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha=.94f))
                                        .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.55f),RoundedCornerShape(50))
                                        .clickable{sortMenu=true}.padding(horizontal=12.dp,vertical=7.dp),
                                    verticalAlignment=Alignment.CenterVertically,
                                    horizontalArrangement=Arrangement.spacedBy(5.dp),
                                ){
                                    Text(
                                        when(sortBy){
                                            "created-asc"->"Created ↑"
                                            "updated-desc","updated"->"Edited ↓"
                                            "updated-asc"->"Edited ↑"
                                            "title-asc","title"->"Title A–Z"
                                            "title-desc"->"Title Z–A"
                                            else->"Created ↓"
                                        },
                                        style=MaterialTheme.typography.labelMedium,
                                        color=MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                DropdownMenu(
                                    expanded=sortMenu,
                                    onDismissRequest={sortMenu=false},
                                    shape=PlicoSquircle(18.dp),
                                    shadowElevation=2.dp,
                                    tonalElevation=0.dp,
                                    containerColor=MaterialTheme.colorScheme.surfaceContainerLow,
                                    border=BorderStroke(.75.dp,MaterialTheme.colorScheme.outline.copy(alpha=.65f)),
                                ){
                                    listOf(
                                        "created-desc" to "Date created (newest)",
                                        "created-asc" to "Date created (oldest)",
                                        "updated-desc" to "Last edited (newest)",
                                        "updated-asc" to "Last edited (oldest)",
                                        "title-asc" to "Title (A–Z)",
                                        "title-desc" to "Title (Z–A)",
                                    ).forEach{(k,label)->
                                        val selected=sortBy==k
                                        DropdownMenuItem(
                                            text={Text(label,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal,color=if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)},
                                            trailingIcon={if(selected)Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))},
                                            onClick={sortMenu=false;onSortBy(k)},
                                            modifier=Modifier.padding(horizontal=4.dp).clip(RoundedCornerShape(10.dp)).background(if(selected)MaterialTheme.colorScheme.primaryContainer.copy(alpha=.45f) else Color.Transparent),
                                        )
                                    }
                                }
                            }
                            Row(
                                Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha=.9f))
                                    .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.5f),RoundedCornerShape(50))
                                    .padding(3.dp),
                                horizontalArrangement=Arrangement.spacedBy(2.dp),
                            ){
                                Box(Modifier.size(28.dp).clip(RoundedCornerShape(50)).background(if(notesLayout=="grid")MaterialTheme.colorScheme.primaryContainer else Color.Transparent).clickable{onNotesLayout("grid")},contentAlignment=Alignment.Center){
                                    PhIcon(R.drawable.ph_squares_four,"Grid view",Modifier.size(15.dp),tint=if(notesLayout=="grid")MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Box(Modifier.size(28.dp).clip(RoundedCornerShape(50)).background(if(notesLayout=="list")MaterialTheme.colorScheme.primaryContainer else Color.Transparent).clickable{onNotesLayout("list")},contentAlignment=Alignment.Center){
                                    PhIcon(R.drawable.ph_rows,"List view",Modifier.size(15.dp),tint=if(notesLayout=="list")MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    if(currentFolder!=null)ItemOptions(currentFolder,onOpen,onPatch,onReminder,onMove,onDelete)
                }
            }
            if(subfolders.isNotEmpty())item(key="folders",contentType="folders",span={GridItemSpan(maxLineSpan)}){
                FolderShelf(subfolders,onFolder,onReorder,Modifier.padding(bottom=8.dp),onOptions=onFolderOptions)
            }
            fun LazyGridScope.drawItems(entries:List<Item>){
                val todoList=entries.filter{it.kind=="todo"}
                items(entries,key={it.id},contentType={it.kind},span={target->GridItemSpan(if(target.kind=="note"&&notesLayout=="grid")1 else maxLineSpan)}){ target ->
                if(target.kind=="todo"){
                    val idx=todoList.indexOfFirst{it.id==target.id}
                    val draggedFrom=draggingTodoId?.let{id->todoList.indexOfFirst{it.id==id}}?:-1
                    val showTop=draggingTodoId!=null&&draggedFrom>=0&&todoDropTargetIdx==idx&&idx<draggedFrom
                    val showBottom=draggingTodoId!=null&&draggedFrom>=0&&todoDropTargetIdx==idx&&idx>draggedFrom
                    TodoStackRow(target,focusTodo==target.id,onFocusHandled,
                        onTitle={onPatch(target,obj("title" to it))},onCheck={onPatch(target,obj("completed" to it))},
                        onNext={if(target.title.isNotBlank()&&!target.archived&&query.isBlank())onNewTodo(target)},
                        onOpen=onOpen,onPatch=onPatch,onReminder=onReminder,onMove=onMove,onDelete=onDelete,onQuickDelete={onPatch(target,obj("deleted" to true))},
                        canReorder=query.isBlank()&&page!="recent"&&todoList.size>1,
                        itemIndex=idx,
                        listSize=todoList.size,
                        showDropBefore=showTop,
                        showDropAfter=showBottom,
                        onDragTarget={ nextIdx ->
                            if(nextIdx==null){draggingTodoId=null;todoDropTargetIdx=null}
                            else{draggingTodoId=target.id;todoDropTargetIdx=nextIdx}
                        },
                        onMoveStep={ delta ->
                            val from=todoList.indexOfFirst{it.id==target.id}
                            val to=(from+delta).coerceIn(0,todoList.lastIndex)
                            if(from>=0&&from!=to){
                                val copy=todoList.toMutableList()
                                val moved=copy.removeAt(from)
                                copy.add(to,moved)
                                onReorderTodos(copy)
                            }
                        },
                        modifier=Modifier.animateItem(placementSpec=spring(dampingRatio=.78f,stiffness=Spring.StiffnessMediumLow)))
                }else if(target.kind=="note")NoteCard(target,compact=notesLayout=="list",onOpen={if(target.trashedAt==null)onOpen(target)},
                    modifier=Modifier.animateItem(placementSpec=spring(dampingRatio=.76f,stiffness=Spring.StiffnessMediumLow)),
                    options={ItemOptions(target,onOpen,onPatch,onReminder,onMove,onDelete)})
                else Row(Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(18.dp)).clickable{onFolder(target)}.padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                    PhIcon(R.drawable.ph_folder);Spacer(Modifier.width(12.dp));Text(target.displayTitle,Modifier.weight(1f));PhIcon(R.drawable.ph_caret_right,modifier=Modifier.size(18.dp))
                }
            }
            }
            if(grouped){
                item(key="todos-header",contentType="section-header",span={GridItemSpan(maxLineSpan)}){
                    Row(Modifier.fillMaxWidth().padding(start=4.dp,end=4.dp,top=2.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(34.dp).clip(PlicoSquircle(11.dp)).background(MaterialTheme.colorScheme.secondaryContainer),contentAlignment=Alignment.Center){
                            PhIcon(R.drawable.ph_list_checks,tint=MaterialTheme.colorScheme.onSecondaryContainer,modifier=Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("Todos",fontFamily=PlicoDisplayFont,fontSize=19.sp,fontWeight=FontWeight.SemiBold,color=backdropInk,modifier=Modifier.weight(1f))
                        if(todoItems.isNotEmpty())Text("${todoItems.count{it.completed}}/${todoItems.size}",style=MaterialTheme.typography.labelMedium,color=backdropSub)
                        MotionIconButton(onClick={onCreate("todo")}){PhIcon(R.drawable.ph_plus,"Add todo",tint=backdropInk)}
                    }
                }
                if(todoItems.isNotEmpty())item(key="todos-progress",contentType="progress",span={GridItemSpan(maxLineSpan)}){
                    val done=todoItems.count{it.completed}
                    val fraction=done.toFloat()/todoItems.size.toFloat()
                    Column(Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(16.dp)).padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text("$done of ${todoItems.size} complete",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${(fraction*100).toInt()}%",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.outline.copy(alpha=.35f))){
                            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.onSecondaryContainer))
                        }
                    }
                }
                drawItems(todoItems)
                item(key="notes-header",contentType="section-header",span={GridItemSpan(maxLineSpan)}){
                    Row(Modifier.fillMaxWidth().padding(start=4.dp,end=4.dp,top=10.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(34.dp).clip(PlicoSquircle(11.dp)).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center){
                            PhIcon(R.drawable.ph_file_text,tint=MaterialTheme.colorScheme.onPrimaryContainer,modifier=Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("Notes",fontFamily=PlicoDisplayFont,fontSize=19.sp,fontWeight=FontWeight.SemiBold,color=backdropInk,modifier=Modifier.weight(1f))
                        MotionIconButton(onClick={onCreate("note")}){PhIcon(R.drawable.ph_plus,"Add note",tint=backdropInk)}
                    }
                }
                if(noteItems.isEmpty())item(key="notes-empty",contentType="empty-card",span={GridItemSpan(maxLineSpan)}){
                    Column(Modifier.fillMaxWidth().plicoCardSurface(PlicoSquircle(20.dp)).clickable{onCreate("note")}.padding(vertical=26.dp,horizontal=18.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
                        PhIcon(R.drawable.ph_file_text,tint=MaterialTheme.colorScheme.onPrimaryContainer,modifier=Modifier.size(26.dp))
                        Text("No notes yet",fontFamily=PlicoDisplayFont,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                        Row(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal=14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            Text("Write a note",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onPrimaryContainer,fontWeight=FontWeight.SemiBold)
                            PhIcon(R.drawable.ph_plus,tint=MaterialTheme.colorScheme.onPrimaryContainer,modifier=Modifier.size(14.dp))
                        }
                    }
                }else drawItems(noteItems)
            }else drawItems(displayItems)
            if(items.isEmpty()&&(query.isNotBlank()||(page=="archive"||page=="bin")))item(key="empty-state",contentType="empty-state",span={GridItemSpan(maxLineSpan)}){
                Text(if(query.isNotBlank())"No matching items" else if(page=="bin")"Your bin is empty. Notes stay here for $binRetentionDays days." else "Your archive is empty",Modifier.padding(12.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(!grouped&&page!="archive"&&page!="bin"&&query.isBlank())item(key="add-row",contentType="add-row",span={GridItemSpan(maxLineSpan)}){AddButton(page,onCreate,primary=false)}
        }
        val updateAvailable by com.plico.app.updates.AndroidUpdateManager.availableUpdate.collectAsState()
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.weight(1f).floatingSurface(RoundedCornerShape(50)).padding(start=4.dp,end=10.dp),verticalAlignment=Alignment.CenterVertically){
                Box{
                    MotionIconButton(onClick=onDrawer){PhIcon(R.drawable.ph_sidebar_simple,"Open navigation")}
                    if(updateAvailable!=null)Box(Modifier.align(Alignment.TopEnd).padding(top=10.dp,end=10.dp).size(8.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
                }
                Spacer(Modifier.width(4.dp))
                PhIcon(R.drawable.ph_magnifying_glass,modifier=Modifier.size(19.dp))
                BasicTextField(value=query,onValueChange=onQuery,modifier=Modifier.weight(1f).padding(horizontal=10.dp,vertical=14.dp),singleLine=true,
                    textStyle=TextStyle(fontFamily=PlicoBodyFont,fontSize=15.sp,color=MaterialTheme.colorScheme.onSurface),cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox={inner->Box{if(query.isEmpty())Text("Search",fontSize=15.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);inner()}})
                if(query.isNotEmpty())MotionIconButton(onClick={onQuery("")}){PhIcon(R.drawable.ph_x,"Clear search")}
            }
            Box(Modifier.size(48.dp).floatingSurface(RoundedCornerShape(50)).clickable(onClick=onToggleTheme),contentAlignment=Alignment.Center){
                PhIcon(if(isDark)R.drawable.ph_sun else R.drawable.ph_moon,if(isDark)"Switch to light mode" else "Switch to dark mode",modifier=Modifier.size(20.dp),tint=MaterialTheme.colorScheme.onSurface)
            }
        }
        if(page!="archive"&&page!="bin"&&query.isBlank()){
            Box(Modifier.align(Alignment.BottomEnd).padding(end=20.dp,bottom=20.dp)){
                AddButton(page,onCreate,primary=true)
            }
        }
    }
}

@Composable
private fun AddButton(page:String,onCreate:(String)->Unit,primary:Boolean){
    var expanded by remember{mutableStateOf(false)}
    val isDark=LocalPlicoDark.current
    val click= { when(page){"todos"->onCreate("todo");"notes"->onCreate("note");else->expanded=true} }
    val label=if(primary)"Add" else when(page){"todos"->"Add todo";"notes"->"Add note";else->"Add item"}
    val bg=if(primary&&!isDark)Color.White else if(primary)MaterialTheme.colorScheme.primary else Color.Transparent
    val fg=if(primary&&!isDark)Color(0xFF1D4ED8) else if(primary)MaterialTheme.colorScheme.onPrimary else Color.White
    Box{
        MotionAction(onClick=click,primary=primary,containerColor=if(primary)bg else null){
            PhIcon(R.drawable.ph_plus,tint=fg,modifier=Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp));Text(label,color=fg,fontWeight=FontWeight.SemiBold)
        }
        DropdownMenu(expanded,{expanded=false},shape=PlicoSquircle(18.dp),shadowElevation=2.dp,tonalElevation=0.dp,containerColor=MaterialTheme.colorScheme.surfaceContainerLow,border=BorderStroke(.75.dp,MaterialTheme.colorScheme.outline.copy(alpha=.65f))){
            DropdownMenuItem(text={Text("New note")},leadingIcon={PhIcon(R.drawable.ph_file_text)},onClick={expanded=false;onCreate("note")})
            DropdownMenuItem(text={Text("New todo")},leadingIcon={PhIcon(R.drawable.ph_check_square)},onClick={expanded=false;onCreate("todo")})
            DropdownMenuItem(text={Text("New folder")},leadingIcon={PhIcon(R.drawable.ph_folder_plus)},onClick={expanded=false;onCreate("folder-dialog")})
        }
    }
}

@Composable
private fun PhosphorCheck(checked:Boolean,onChange:(Boolean)->Unit,modifier:Modifier=Modifier){
    val interactions=remember{MutableInteractionSource()}
    val feedback=LocalHapticFeedback.current
    Box(modifier.size(44.dp).tactilePress(interactions).toggleable(value=checked,role=Role.Checkbox,
        interactionSource=interactions,indication=null,onValueChange={value->feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove);onChange(value)}),contentAlignment=Alignment.Center){
        PhIcon(if(checked)R.drawable.ph_check_square else R.drawable.ph_square,if(checked)"Mark incomplete" else "Complete todo",modifier=Modifier.size(24.dp),tint=if(checked)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TodoStackRow(
    item:Item,focus:Boolean,onFocusHandled:()->Unit,onTitle:(String)->Unit,onCheck:(Boolean)->Unit,onNext:()->Unit,
    onOpen:(Item)->Unit,onPatch:(Item,JSONObject)->Unit,onReminder:(Item)->Unit,onMove:(Item)->Unit,onDelete:(Item)->Unit,onQuickDelete:()->Unit,
    canReorder:Boolean=false,
    itemIndex:Int=0,
    listSize:Int=1,
    showDropBefore:Boolean=false,
    showDropAfter:Boolean=false,
    onDragTarget:(Int?)->Unit={},
    onMoveStep:(Int)->Unit={},
    modifier:Modifier=Modifier,
){
    val requester=remember{FocusRequester()}
    val density=LocalDensity.current
    val stepPx=with(density){66.dp.toPx()}
    var dragOffsetY by remember(item.id){mutableStateOf(0f)}
    var isDragging by remember(item.id){mutableStateOf(false)}
    val feedback=LocalHapticFeedback.current
    LaunchedEffect(focus){if(focus){requester.requestFocus();onFocusHandled()}}
    Box(modifier.fillMaxWidth().zIndex(if(isDragging)2f else 0f)){
        if(showDropBefore){
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().offset(y=(-6).dp).zIndex(3f),
                verticalAlignment=Alignment.CenterVertically,
            ){
                Box(Modifier.size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .graphicsLayer{
                    translationY=dragOffsetY
                    scaleX=if(isDragging)1.015f else 1f
                    scaleY=if(isDragging)1.015f else 1f
                    alpha=if(isDragging)0.86f else 1f
                }
                .plicoCardSurface(PlicoSquircle(16.dp))
                .then(if(isDragging)Modifier.border(1.5.dp,MaterialTheme.colorScheme.primary,PlicoSquircle(16.dp)) else Modifier)
                .combinedClickable(onClick={},onLongClick={onReminder(item)})
                .padding(vertical=4.dp,horizontal=6.dp),
            verticalAlignment=Alignment.CenterVertically,
        ){
            if(canReorder){
                Box(
                    Modifier.size(28.dp,38.dp).pointerInput(item.id,itemIndex,listSize){
                        detectVerticalDragGestures(
                            onDragStart={
                                isDragging=true
                                onDragTarget(itemIndex)
                                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onDragEnd={
                                val steps=kotlin.math.round(dragOffsetY/stepPx).toInt()
                                isDragging=false
                                dragOffsetY=0f
                                onDragTarget(null)
                                if(steps!=0)onMoveStep(steps)
                            },
                            onDragCancel={
                                isDragging=false
                                dragOffsetY=0f
                                onDragTarget(null)
                            },
                            onVerticalDrag={ change, dragAmount ->
                                change.consume()
                                dragOffsetY+=dragAmount
                                val target=(itemIndex+kotlin.math.round(dragOffsetY/stepPx).toInt()).coerceIn(0,(listSize-1).coerceAtLeast(0))
                                onDragTarget(target)
                            },
                        )
                    },
                    contentAlignment=Alignment.Center,
                ){
                    PhIcon(R.drawable.ph_dots_six_vertical,"Drag to reorder todo",modifier=Modifier.size(16.dp),tint=if(isDragging)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.6f))
                }
            }
            PhosphorCheck(item.completed,onCheck)
            BasicTextField(item.title,onTitle,Modifier.weight(1f).focusRequester(requester).padding(vertical=12.dp),singleLine=true,
                textStyle=TextStyle(fontSize=16.sp,color=if(item.completed)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,textDecoration=if(item.completed)TextDecoration.LineThrough else null),
                cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),keyboardOptions=KeyboardOptions(imeAction=ImeAction.Next),keyboardActions=KeyboardActions(onNext={onNext()}),
                decorationBox={inner->Box{if(item.title.isEmpty())Text("New todo",color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=16.sp);inner()}})
            if(item.reminder!=null)MotionIconButton(onClick={onReminder(item)}){PhIcon(R.drawable.ph_bell_fill,"Reminder",modifier=Modifier.size(18.dp))}
            if(item.favorite)PhIcon(R.drawable.ph_star_fill,"Favourite",modifier=Modifier.size(16.dp),tint=MaterialTheme.colorScheme.primary)
            MotionIconButton(onClick=onQuickDelete){PhIcon(R.drawable.ph_trash,"Delete todo",modifier=Modifier.size(19.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)}
            ItemOptions(item,onOpen,onPatch,onReminder,onMove,onDelete)
        }
        if(showDropAfter){
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().offset(y=6.dp).zIndex(3f),
                verticalAlignment=Alignment.CenterVertically,
            ){
                Box(Modifier.size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

internal fun noteExcerpt(body:String):String = body
    .replace(Regex("\\\\([*_~`\\[\\]])"),"$1")
    .replace(Regex("!\\[[^]]*]\\([^)]*\\)"),"Image")
    .replace(Regex("\\[([^]]+)]\\([^)]*\\)"),"$1")
    .replace(Regex("(?m)^\\s*:::[^\\n]*$"),"")
    .replace(Regex("(?m)^\\s*(#{1,6}\\s+|[-*+]\\s+\\[[ xX]]\\s+|[-*+]\\s+|>\\s*)"),"")
    .replace(Regex("[*_~`]"),"").trim()

@Composable
private fun NoteCard(item:Item,onOpen:()->Unit,modifier:Modifier=Modifier,compact:Boolean=false,options:@Composable ()->Unit){
    val interactions=remember{MutableInteractionSource()}
    val shape=PlicoSquircle(PlicoMotion.CardRadius)
    Column(modifier.fillMaxWidth().then(if(compact)Modifier.heightIn(min=104.dp) else Modifier.height(180.dp)).tactilePress(interactions)
        .plicoCardSurface(shape)
        .clickable(interactions,indication=null,role=Role.Button,onClick=onOpen)
        .padding(start=15.dp,end=10.dp,top=14.dp,bottom=6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Box(Modifier.size(30.dp).clip(PlicoSquircle(10.dp)).background(MaterialTheme.colorScheme.primaryContainer),contentAlignment=Alignment.Center){
                PhIcon(R.drawable.ph_file_text,tint=MaterialTheme.colorScheme.onPrimaryContainer,modifier=Modifier.size(16.dp))
            }
            Text(item.displayTitle,Modifier.weight(1f),fontFamily=PlicoDisplayFont,fontSize=16.sp,fontWeight=FontWeight.SemiBold,maxLines=if(compact)1 else 2,overflow=TextOverflow.Ellipsis)
            if(item.favorite)PhIcon(R.drawable.ph_star_fill,"Favourite",modifier=Modifier.size(16.dp),tint=Color(0xFFD99B43))
        }
        Spacer(Modifier.height(if(compact)4.dp else 8.dp))
        NotePreview(item.body,if(compact)Modifier.fillMaxWidth() else Modifier.weight(1f).clip(RoundedCornerShape(4.dp)))
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            val metaText=remember(item.created,item.trashedAt){
                if(item.trashedAt!=null)"${((item.trashedAt!!+15L*86400000-System.currentTimeMillis()+86399999)/86400000).coerceAtLeast(0)} days left"
                else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.created))
            }
            Text(metaText,Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
            options()
        }
    }
}

@Composable
private fun ItemOptions(item:Item,onOpen:(Item)->Unit,onPatch:(Item,JSONObject)->Unit,onReminder:(Item)->Unit,onMove:(Item)->Unit,onDelete:(Item)->Unit){
    var menu by remember{mutableStateOf(false)}
    Box{
        MotionIconButton(onClick={menu=true}){PhIcon(R.drawable.ph_dots_three,"Item options")}
        DropdownMenu(menu,{menu=false},shape=PlicoSquircle(18.dp),shadowElevation=2.dp,tonalElevation=0.dp,containerColor=MaterialTheme.colorScheme.surfaceContainerLow,border=BorderStroke(.75.dp,MaterialTheme.colorScheme.outline.copy(alpha=.65f))){
            if(item.trashedAt!=null){
                DropdownMenuItem(text={Text("Restore note")},leadingIcon={PhIcon(R.drawable.ph_arrow_counter_clockwise)},onClick={menu=false;onPatch(item,obj("trashedAt" to null))})
                DropdownMenuItem(text={Text("Delete permanently")},leadingIcon={PhIcon(R.drawable.ph_trash)},onClick={menu=false;onDelete(item)})
                return@DropdownMenu
            }
            if(item.kind=="todo")DropdownMenuItem(text={Text("Open details")},leadingIcon={PhIcon(R.drawable.ph_file_text)},onClick={menu=false;onOpen(item)})
            if(item.kind=="folder")DropdownMenuItem(text={Text("Rename")},leadingIcon={PhIcon(R.drawable.ph_text_aa)},onClick={menu=false;onOpen(item)})
            if(item.kind=="todo")DropdownMenuItem(text={Text("Reminder")},leadingIcon={PhIcon(R.drawable.ph_bell)},onClick={menu=false;onReminder(item)})
            DropdownMenuItem(text={Text(if(item.favorite)"Remove favourite" else "Favourite")},leadingIcon={PhIcon(R.drawable.ph_star)},onClick={menu=false;onPatch(item,obj("favorite" to !item.favorite))})
            DropdownMenuItem(text={Text("Move to folder")},leadingIcon={PhIcon(R.drawable.ph_folder)},onClick={menu=false;onMove(item)})
            DropdownMenuItem(text={Text(if(item.archived)"Restore" else "Archive")},leadingIcon={PhIcon(R.drawable.ph_archive)},onClick={menu=false;onPatch(item,obj("archived" to !item.archived))})
            DropdownMenuItem(text={Text("Delete")},leadingIcon={PhIcon(R.drawable.ph_trash)},onClick={menu=false;onDelete(item)})
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransitionNotePreview(item:Item,folders:List<Item>){
    val colors=MaterialTheme.colorScheme
    val excerpt=remember(item.body){noteExcerpt(item.body).take(400)}
    val createdText=remember(item.created){DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.created))}
    Column(Modifier.fillMaxSize().background(colors.surface)){
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp).floatingSurface(RoundedCornerShape(50))
            .padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){PhIcon(R.drawable.ph_arrow_left)}
            Text(folders.find{it.id==item.folder}?.displayTitle?:"Personal",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(item.kind!="folder")Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){PhIcon(R.drawable.ph_text_align_left)}
            if(item.kind=="todo")Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){PhIcon(R.drawable.ph_bell)}
            Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){PhIcon(if(item.favorite)R.drawable.ph_star_fill else R.drawable.ph_star)}
            Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){PhIcon(R.drawable.ph_dots_three)}
        }
        Row(Modifier.padding(start=24.dp,end=24.dp,top=20.dp),verticalAlignment=Alignment.CenterVertically){
            if(item.kind=="todo")Box(Modifier.size(44.dp),contentAlignment=Alignment.Center){PhIcon(if(item.completed)R.drawable.ph_check_square else R.drawable.ph_square)}
            Text(item.title.ifBlank{if(item.kind=="todo")"New todo" else "Untitled"},Modifier.weight(1f),
                fontFamily=PlicoDisplayFont,fontSize=34.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.8).sp,color=colors.onSurface,maxLines=3,overflow=TextOverflow.Ellipsis)
        }
        if(item.kind!="folder"){
            Row(Modifier.padding(start=24.dp,end=24.dp,top=10.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Text(createdText,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                Box(Modifier.size(3.dp).background(colors.onSurfaceVariant,RoundedCornerShape(2.dp)))
                Text("Saved locally",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
            }
            FullNotePreview(item.body,Modifier.padding(horizontal=20.dp,vertical=4.dp))
        }
    }
}

private fun formatMarkdownDoc(title:String,body:String):String {
    val clean=body.replace("\r\n","\n").replace(Regex("(?m)^:::[^\\n]*\\n?"),"").trim()
    val heading=title.trim()
    if(heading.isBlank())return clean
    if(Regex("^#\\s+").containsMatchIn(clean))return clean
    return if(clean.isNotEmpty())"# $heading\n\n$clean" else "# $heading"
}
private fun safeMdFilename(title:String):String =
    title.trim().ifBlank{"Untitled"}.replace(Regex("[\\\\/:*?\"<>|]+"),"-").take(80)
private fun formatLastSyncLabel(raw: String): String {
    val ms = raw.trim().toLongOrNull() ?: return "Not synced yet"
    if (ms <= 0L) return "Not synced yet"
    val diffSec = ((System.currentTimeMillis() - ms) / 1000L).coerceAtLeast(0L)
    val abs = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(Date(ms))
    return when {
        diffSec < 60L -> "Last synced just now · $abs"
        diffSec < 3600L -> "Last synced ${diffSec / 60L}m ago · $abs"
        diffSec < 86400L -> "Last synced ${diffSec / 3600L}h ago · $abs"
        else -> "Last synced $abs"
    }
}

private fun formatBytes(bytes:Long):String = when {
    bytes<1024->"$bytes B"
    bytes<1024*1024->String.format(java.util.Locale.US,"%.1f KB",bytes/1024.0)
    else->String.format(java.util.Locale.US,"%.2f MB",bytes/(1024.0*1024.0))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Editor(item:Item,folders:List<Item>,modifier:Modifier,focusTitle:Boolean,onBack:()->Unit,onPatch:(JSONObject)->Unit,onMove:()->Unit,onReminder:()->Unit,onDelete:()->Unit,onError:(Throwable)->Unit,onAI:(String)->Unit,busy:Boolean,onNotice:(String)->Unit,onDocumentReady:()->Unit,transparentSurface:Boolean=false) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val focus=remember{FocusRequester()}
    var menu by remember{mutableStateOf(false)}
    var formatMenu by remember{mutableStateOf(false)}
    LaunchedEffect(focusTitle){if(focusTitle)focus.requestFocus()}
    LaunchedEffect(item.kind){if(item.kind=="folder")onDocumentReady()}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")){uri->
        if(uri!=null)scope.launch{
            try{
                val md=formatMarkdownDoc(item.displayTitle,item.body)
                withContext(io){context.contentResolver.openOutputStream(uri)?.use{it.write(md.toByteArray(Charsets.UTF_8))}}
                onNotice("Exported Markdown")
            }catch(e:Exception){onError(e)}
        }
    }
    Column(modifier.fillMaxSize().background(if(transparentSurface)Color.Transparent else MaterialTheme.colorScheme.surface)){
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp).floatingSurface(RoundedCornerShape(50))
            .padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            MotionIconButton(onClick=onBack){PhIcon(R.drawable.ph_arrow_left,"Back")}
            Text(folders.find{it.id==item.folder}?.displayTitle?:"Personal",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(item.kind!="folder")Box{
                MotionIconButton(enabled=!busy,onClick={formatMenu=true}){PhIcon(R.drawable.ph_text_align_left,"Reformat text")}
                DropdownMenu(formatMenu,{formatMenu=false},shape=PlicoSquircle(18.dp),shadowElevation=2.dp,tonalElevation=0.dp,containerColor=MaterialTheme.colorScheme.surfaceContainerLow,border=BorderStroke(.75.dp,MaterialTheme.colorScheme.outline.copy(alpha=.65f))){
                    listOf(
                        Triple("restructure","Clean & organize",R.drawable.ph_list_checks),
                        Triple("table","Make table",R.drawable.ph_table),
                        Triple("snippet","Summarize",R.drawable.ph_file_text),
                        Triple("offline","Tidy spacing (offline)",R.drawable.ph_text_align_left),
                    ).forEach{(mode,label,icon)->DropdownMenuItem(text={Text(label)},leadingIcon={PhIcon(icon)},onClick={formatMenu=false;onAI(mode)})}
                }
            }
            if(item.kind=="todo")MotionIconButton(onClick=onReminder){PhIcon(if(item.reminder!=null)R.drawable.ph_bell_fill else R.drawable.ph_bell,"Reminder")}
            MotionIconButton(onClick={onPatch(obj("favorite" to !item.favorite))},haptic=true){PhIcon(if(item.favorite)R.drawable.ph_star_fill else R.drawable.ph_star,"Favourite",tint=if(item.favorite)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)}
            Box{MotionIconButton(onClick={menu=true}){PhIcon(R.drawable.ph_dots_three,"More actions")};DropdownMenu(menu,{menu=false},shape=PlicoSquircle(18.dp),shadowElevation=2.dp,tonalElevation=0.dp,containerColor=MaterialTheme.colorScheme.surfaceContainerLow,border=BorderStroke(.75.dp,MaterialTheme.colorScheme.outline.copy(alpha=.65f))){
                DropdownMenuItem(text={Text("Move to folder")},leadingIcon={PhIcon(R.drawable.ph_folder)},onClick={menu=false;onMove()})
                DropdownMenuItem(text={Text(if(item.archived)"Restore" else "Archive")},leadingIcon={PhIcon(R.drawable.ph_archive)},onClick={menu=false;onPatch(obj("archived" to !item.archived));onBack()})
                if(item.kind!="folder")DropdownMenuItem(text={Text("Copy all")},leadingIcon={PhIcon(R.drawable.ph_file_text)},onClick={
                    menu=false
                    val md=formatMarkdownDoc(item.displayTitle,item.body)
                    val clip=context.getSystemService(android.content.ClipboardManager::class.java)
                    clip.setPrimaryClip(android.content.ClipData.newPlainText(item.displayTitle,md))
                    onNotice("Copied Markdown to clipboard")
                })
                if(item.kind!="folder")DropdownMenuItem(text={Text("Export Markdown")},leadingIcon={PhIcon(R.drawable.ph_download_simple)},onClick={menu=false;export.launch(safeMdFilename(item.displayTitle)+".md")})
                DropdownMenuItem(text={Text("Delete")},leadingIcon={PhIcon(R.drawable.ph_trash)},onClick={menu=false;onDelete()})
            }}
        }
        val landscape=LocalConfiguration.current.orientation==Configuration.ORIENTATION_LANDSCAPE
        Row(Modifier.padding(start=24.dp,end=24.dp,top=if(landscape)8.dp else 20.dp),verticalAlignment=Alignment.CenterVertically){
            if(item.kind=="todo")PhosphorCheck(item.completed,{onPatch(obj("completed" to it))})
            BasicTextField(item.title,{onPatch(obj("title" to it))},modifier=Modifier.weight(1f).focusRequester(focus),maxLines=if(landscape)1 else 3,
                textStyle=TextStyle(fontFamily=PlicoDisplayFont,fontSize=if(landscape)26.sp else 34.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.8).sp,color=MaterialTheme.colorScheme.onSurface),
                cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),decorationBox={inner->Box{if(item.title.isBlank())Text(if(item.kind=="todo")"New todo" else "Untitled",fontFamily=PlicoDisplayFont,fontSize=if(landscape)26.sp else 34.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);inner()}})
        }
        if(item.kind!="folder"){
            var showCreatedPicker by remember{mutableStateOf(false)}
            val currentYear=remember{Calendar.getInstance().get(Calendar.YEAR)}
            val createdDisplay=remember(item.created,currentYear){
                val cal=Calendar.getInstance().apply{timeInMillis=item.created}
                if(cal.get(Calendar.YEAR)==currentYear)java.text.SimpleDateFormat("d MMM",java.util.Locale.getDefault()).format(Date(item.created))
                else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.created))
            }
            if(showCreatedPicker){
                val pickerState=rememberDatePickerState(initialSelectedDateMillis=item.created)
                androidx.compose.material3.DatePickerDialog(
                    onDismissRequest={showCreatedPicker=false},
                    shape=PlicoSquircle(24.dp),
                    colors=DatePickerDefaults.colors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow),
                    confirmButton={
                        TextButton(onClick={
                            pickerState.selectedDateMillis?.let{pickedUtc->
                                val utcCal=Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply{timeInMillis=pickedUtc}
                                val localCal=Calendar.getInstance().apply{
                                    timeInMillis=item.created
                                    set(Calendar.YEAR,utcCal.get(Calendar.YEAR))
                                    set(Calendar.MONTH,utcCal.get(Calendar.MONTH))
                                    set(Calendar.DAY_OF_MONTH,utcCal.get(Calendar.DAY_OF_MONTH))
                                }
                                if(localCal.timeInMillis>0L)onPatch(obj("createdAt" to localCal.timeInMillis))
                            }
                            showCreatedPicker=false
                        }){Text("Apply")}
                    },
                    dismissButton={TextButton(onClick={showCreatedPicker=false}){Text("Cancel")}},
                ){
                    DatePicker(
                        state=pickerState,
                        colors=DatePickerDefaults.colors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow),
                    )
                }
            }
            Row(Modifier.padding(start=24.dp,end=24.dp,top=10.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha=.85f))
                        .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.45f),RoundedCornerShape(50))
                        .clickable{showCreatedPicker=true}
                        .padding(horizontal=9.dp,vertical=4.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(4.dp),
                ){
                    PhIcon(R.drawable.ph_clock,modifier=Modifier.size(12.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Created $createdDisplay",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurface)
                }
                Box(Modifier.size(3.dp).background(MaterialTheme.colorScheme.onSurfaceVariant,RoundedCornerShape(2.dp)))
                Text("Updated "+DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.updated)),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.size(3.dp).background(MaterialTheme.colorScheme.onSurfaceVariant,RoundedCornerShape(2.dp)))
                Text(if(busy)"Reformatting…" else "Saved locally",Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(item.reminder!=null)MotionIconButton(onClick=onReminder){PhIcon(R.drawable.ph_bell_fill,"Reminder scheduled")}
            }
            RichDocument(item.body,{onPatch(obj("body" to it))},{onAI("format")},onError,Modifier.weight(1f).fillMaxWidth(),
                docId=item.id,formattingBar=true,onDocumentReady=onDocumentReady)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderDialog(item:Item,onDismiss:()->Unit,onSave:(JSONObject)->Unit) {
    var whenAt by remember{mutableLongStateOf(item.reminder?:System.currentTimeMillis()+3600000)}
    var frequency by remember{mutableStateOf(item.repeat?.toString()?:"")}
    var until by remember{mutableStateOf(item.until)}
    var pickingTarget by remember{mutableStateOf<Pair<Long,(Long)->Unit>?>(null)}
    var pickingTime by remember{mutableStateOf<Pair<Calendar,(Long)->Unit>?>(null)}
    fun chooseDate(timestamp:Long,selected:(Long)->Unit){
        pickingTarget=timestamp to selected
    }
    pickingTarget?.let{(initialTs,onSelected)->
        val pickerState=rememberDatePickerState(initialSelectedDateMillis=initialTs)
        DatePickerDialog(
            onDismissRequest={pickingTarget=null},
            shape=PlicoSquircle(24.dp),
            colors=DatePickerDefaults.colors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow),
            confirmButton={
                TextButton(onClick={
                    val pickedUtc=pickerState.selectedDateMillis
                    if(pickedUtc!=null){
                        val utcCal=Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply{timeInMillis=pickedUtc}
                        val localCal=Calendar.getInstance().apply{
                            timeInMillis=initialTs
                            set(Calendar.YEAR,utcCal.get(Calendar.YEAR))
                            set(Calendar.MONTH,utcCal.get(Calendar.MONTH))
                            set(Calendar.DAY_OF_MONTH,utcCal.get(Calendar.DAY_OF_MONTH))
                        }
                        pickingTarget=null
                        pickingTime=localCal to onSelected
                    } else pickingTarget=null
                }){Text("Next")}
            },
            dismissButton={TextButton(onClick={pickingTarget=null}){Text("Cancel")}},
        ){
            DatePicker(
                state=pickerState,
                colors=DatePickerDefaults.colors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow),
            )
        }
    }
    pickingTime?.let{(localCal,onSelected)->
        val timeState=rememberTimePickerState(
            initialHour=localCal.get(Calendar.HOUR_OF_DAY),
            initialMinute=localCal.get(Calendar.MINUTE),
        )
        AlertDialog(
            onDismissRequest={pickingTime=null},
            shape=PlicoSquircle(24.dp),
            containerColor=MaterialTheme.colorScheme.surfaceContainerLow,
            title={Text("Pick a time",fontFamily=PlicoDisplayFont,fontWeight=FontWeight.SemiBold)},
            text={
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                    TimePicker(
                        state=timeState,
                        colors=TimePickerDefaults.colors(
                            containerColor=MaterialTheme.colorScheme.surfaceContainerLow,
                            clockDialColor=MaterialTheme.colorScheme.surfaceContainer,
                            selectorColor=MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
            },
            confirmButton={
                TextButton(onClick={
                    localCal.set(Calendar.HOUR_OF_DAY,timeState.hour)
                    localCal.set(Calendar.MINUTE,timeState.minute)
                    localCal.set(Calendar.SECOND,0)
                    onSelected(localCal.timeInMillis)
                    pickingTime=null
                }){Text("Apply")}
            },
            dismissButton={TextButton(onClick={pickingTime=null}){Text("Cancel")}},
        )
    }
    val sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    val blockSheetDrag=remember {
        object:NestedScrollConnection {
            override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset = available.copy(x=0f)
            override suspend fun onPostFling(consumed:Velocity,available:Velocity):Velocity = available.copy(x=0f)
        }
    }
    ModalBottomSheet(
        onDismissRequest=onDismiss,
        sheetState=sheetState,
        shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
        containerColor=MaterialTheme.colorScheme.surface,
    ){
        Column(
            Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp).nestedScroll(blockSheetDrag).verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(14.dp),
        ){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Box(Modifier.size(42.dp).clip(PlicoSquircle(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer),contentAlignment=Alignment.Center){
                    PhIcon(R.drawable.ph_bell_fill,modifier=Modifier.size(20.dp),tint=MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Column(Modifier.weight(1f)){
                    Text("Set a reminder",fontFamily=PlicoDisplayFont,fontSize=22.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface)
                    Text(item.displayTitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("In 1 hour" to 3600000L,"Tomorrow" to 86400000L,"Next week" to 604800000L).forEach{(label,ms)->
                    Box(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha=.7f))
                        .clickable{whenAt=System.currentTimeMillis()+ms}.padding(horizontal=14.dp,vertical=9.dp)){
                        Text(label,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().clip(PlicoSquircle(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.5f),PlicoSquircle(16.dp))
                    .clickable{chooseDate(whenAt){whenAt=it}}.padding(horizontal=16.dp,vertical=14.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp),
            ){
                PhIcon(R.drawable.ph_clock,modifier=Modifier.size(20.dp),tint=MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)){
                    Text("Date & time",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(whenAt)),style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                }
                PhIcon(R.drawable.ph_caret_right,modifier=Modifier.size(16.dp))
            }
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Repeat",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurface)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    listOf("Never" to "","Hourly" to "60","Daily" to "1440","Weekly" to "10080").forEach{(name,value)->
                        val active=frequency==value
                        Box(Modifier.clip(RoundedCornerShape(50))
                            .background(if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow)
                            .border(1.dp,if(active)Color.Transparent else MaterialTheme.colorScheme.outline.copy(alpha=.5f),RoundedCornerShape(50))
                            .clickable{frequency=value}.padding(horizontal=15.dp,vertical=9.dp)){
                            Text(name,style=MaterialTheme.typography.labelMedium,color=if(active)Color.White else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                TextField(
                    value=frequency,
                    onValueChange={frequency=it.filter(Char::isDigit)},
                    placeholder={Text("Custom repeat in minutes")},
                    singleLine=true,
                    shape=PlicoSquircle(14.dp),
                    colors=TextFieldDefaults.colors(focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent),
                    modifier=Modifier.fillMaxWidth(),
                )
            }
            if(frequency.isNotBlank()){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton(onClick={chooseDate(until?:whenAt+604800000){until=it}}){
                        Text(until?.let{"Ends "+DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it))}?:"Add optional end date")
                    }
                    if(until!=null)TextButton(onClick={until=null}){Text("Clear")}
                }
            }
            Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                if(item.reminder!=null){
                    TextButton(onClick={onSave(obj("reminderAt" to null,"repeatMinutes" to null,"repeatUntil" to null))}){
                        Text("Remove",color=Color(0xFFDC2626))
                    }
                }else{
                    TextButton(onClick=onDismiss){Text("Cancel")}
                }
                Spacer(Modifier.weight(1f))
                Button(
                    shape=RoundedCornerShape(50),
                    onClick={onSave(obj("reminderAt" to whenAt,"repeatMinutes" to frequency.toLongOrNull()?.takeIf{it>0},"repeatUntil" to until))},
                ){
                    Text("Save reminder",Modifier.padding(horizontal=8.dp))
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(icon:Int,tint:Color,badge:Color,title:String,subtitle:String?=null,content:@Composable ColumnScope.()->Unit){
    Column(
        Modifier.fillMaxWidth().clip(PlicoSquircle(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.45f),PlicoSquircle(20.dp))
            .padding(16.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),
    ){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Box(Modifier.size(36.dp).clip(PlicoSquircle(11.dp)).background(badge),contentAlignment=Alignment.Center){
                PhIcon(icon,modifier=Modifier.size(18.dp),tint=tint)
            }
            Column(Modifier.weight(1f)){
                Text(title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                if(subtitle!=null)Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDialog(settings:JSONObject,connected:Boolean,connectingDrive:Boolean,driveError:String?,syncing:Boolean,themeMode:String,onThemeMode:(String)->Unit,onDismiss:()->Unit,onConnect:()->Unit,onDisconnect:()->Unit,onSync:()->Unit,onRefresh:()->Unit,onError:(Throwable)->Unit,onGemini:(String?,String)->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var key by remember{mutableStateOf("")}
    val model=settings.optString("geminiModel","gemini-3.1-flash-lite")
    var testNotice by remember{mutableStateOf<String?>(null)}
    var backupNotice by remember{mutableStateOf<String?>(null)}
    var driveNotice by remember{mutableStateOf<String?>(null)}
    var driveBusy by remember{mutableStateOf(false)}
    var driveLatest by remember{mutableStateOf<JSONObject?>(null)}
    var pendingDriveFileId by rememberSaveable{mutableStateOf<String?>(null)}
    var driveReconnectHint by remember{mutableStateOf(false)}
    var backupBusy by remember{mutableStateOf(false)}
    LaunchedEffect(connected, settings.optString("lastSync", "")){
        if(!connected){ driveLatest = null; return@LaunchedEffect }
        runCatching { withContext(io){ Core.call(context, "drive_latest") as? JSONObject } }
            .onSuccess { res -> driveLatest = if(res != null && res.optString("fileId").isNotBlank()) res else null }
            .onFailure { err -> driveNotice = "Could not load cloud snapshot: ${err.message ?: "offline"}" }
    }
    val downloadDriveSnapshot=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        val targetId = pendingDriveFileId
        pendingDriveFileId = null
        if(uri!=null)scope.launch{
            driveBusy=true;driveNotice=null
            try{
                val res=withContext(io){
                    val data=Core.call(context,"drive_download",obj("fileId" to (targetId ?: driveLatest?.optString("fileId") ?: ""))) as JSONObject
                    val bytes=data.getString("data").toByteArray(Charsets.UTF_8)
                    context.contentResolver.openOutputStream(uri)?.use{it.write(bytes)}
                    data
                }
                driveNotice="Downloaded ${res.optString("name","cloud snapshot")}."
            }catch(e:Exception){onError(e)}finally{driveBusy=false}
        }
    }
    val exportBackup=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")){uri->
        if(uri!=null)scope.launch{
            backupBusy=true;driveReconnectHint=false
            try{
                val res=withContext(io){
                    val bundle=Core.call(context,"export_backup_compressed") as JSONObject
                    val bytes=android.util.Base64.decode(bundle.getString("data"),android.util.Base64.DEFAULT)
                    context.contentResolver.openOutputStream(uri)?.use{it.write(bytes)}
                    bundle
                }
                backupNotice="Exported ${formatBytes(res.optLong("compressedBytes"))} (${res.optInt("savedPercent")}% smaller). Secrets excluded."
            }catch(e:Exception){onError(e)}finally{backupBusy=false}
        }
    }
    val importBackup=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            backupBusy=true;driveReconnectHint=false
            try{
                val res=withContext(io){
                    val bytes=context.contentResolver.openInputStream(uri)?.use{it.readBytes()}?:error("Couldn't read backup file")
                    val isGzip=bytes.size>=2&&bytes[0]==0x1f.toByte()&&bytes[1]==0x8b.toByte()
                    val payload=if(isGzip)android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP) else String(bytes,Charsets.UTF_8)
                    Core.call(context,"import_backup",obj("data" to payload)) as JSONObject
                }
                backupNotice="Merged ${res.optInt("importedItems")} items and ${res.optInt("importedAttachments")} files${if(res.optBoolean("compressed"))" (compressed)" else ""}."
                if(res.optBoolean("driveWasConnected")&&!connected)driveReconnectHint=true
                onRefresh()
            }catch(e:Exception){onError(e)}finally{backupBusy=false}
        }
    }
    val notifyGranted=Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED
    val exactGranted=Build.VERSION.SDK_INT<31||context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
    val sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    ModalBottomSheet(
        onDismissRequest=onDismiss,
        sheetState=sheetState,
        shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),
        containerColor=MaterialTheme.colorScheme.surface,
    ){
        Column(
            Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=28.dp).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(12.dp),
        ){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("Settings",fontFamily=PlicoDisplayFont,fontSize=26.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface,modifier=Modifier.weight(1f))
                Text("Swipe down to close",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingsSection(R.drawable.ph_sun,MaterialTheme.colorScheme.onPrimaryContainer,MaterialTheme.colorScheme.primaryContainer,"Appearance","Choose light, dark, or match your device."){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf("light" to ("Light" to R.drawable.ph_sun),"dark" to ("Dark" to R.drawable.ph_moon),"system" to ("System" to R.drawable.ph_monitor)).forEach{(mode,pair)->
                        val selected=themeMode==mode
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if(selected)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.dp,if(selected)Color.Transparent else MaterialTheme.colorScheme.outline.copy(alpha=.45f),RoundedCornerShape(50))
                            .clickable{onThemeMode(mode)}.padding(vertical=10.dp),
                            horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                            PhIcon(pair.second,modifier=Modifier.size(15.dp),tint=if(selected)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(5.dp))
                            Text(pair.first,style=MaterialTheme.typography.labelMedium,color=if(selected)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            SettingsSection(R.drawable.ph_globe,MaterialTheme.colorScheme.onPrimaryContainer,MaterialTheme.colorScheme.primaryContainer,"Google Drive",if(connected) formatLastSyncLabel(settings.optString("lastSync","")) else "Sync your workspace across Windows and Android."){
                if(connected){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                        Text("Connected",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                        OutlinedButton(onClick=onDisconnect,shape=RoundedCornerShape(50)){Text("Disconnect")}
                        Button(onClick=onSync,enabled=!syncing&&!driveBusy,shape=RoundedCornerShape(50)){Text(if(syncing)"Syncing..." else "Sync")}
                    }
                    driveLatest?.let { snap ->
                        Column(Modifier.fillMaxWidth().padding(top=6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            val label = if(snap.optBoolean("isOwnDevice", false)) "Latest cloud snapshot (this device)" else "Latest cloud snapshot"
                            Text("$label · ${snap.optString("modifiedTime").take(19).replace("T"," ")}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                OutlinedButton(enabled=!driveBusy&&!syncing,onClick={
                                    pendingDriveFileId=snap.optString("fileId")
                                    downloadDriveSnapshot.launch(snap.optString("name","plico-cloud.json"))
                                },shape=RoundedCornerShape(50),modifier=Modifier.weight(1f)){Text("Download")}
                                FilledTonalButton(enabled=!driveBusy&&!syncing,onClick={
                                    scope.launch{
                                        driveBusy=true;driveNotice=null
                                        try{
                                            val res=withContext(io){Core.call(context,"drive_restore",obj("fileId" to snap.optString("fileId"))) as JSONObject}
                                            val items=res.optInt("mergedItems")
                                            val files=res.optInt("mergedAttachments")
                                            driveNotice=if(items==0 && files==0) "Already up to date with Drive snapshot." else "Merged $items updated item${if(items==1)"" else "s"}${if(files>0)" and $files file${if(files==1)"" else "s"}" else ""} from Drive."
                                            onRefresh()
                                        }catch(e:Exception){onError(e)}finally{driveBusy=false}
                                    }
                                },shape=RoundedCornerShape(50),modifier=Modifier.weight(1f)){Text("Restore")}
                            }
                        }
                    }
                    driveNotice?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                } else {
                    Button(onClick=onConnect,enabled=!connectingDrive,shape=RoundedCornerShape(50),modifier=Modifier.fillMaxWidth()){
                        if(connectingDrive){
                            CircularProgressIndicator(modifier=Modifier.size(16.dp),strokeWidth=2.dp,color=Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Connecting...")
                        } else {
                            Text(if(driveError!=null)"Retry Google Drive" else "Connect Google Drive")
                        }
                    }
                }
                if(!driveError.isNullOrBlank()&&!connected){
                    Text(driveError,style=MaterialTheme.typography.bodySmall,color=if(LocalPlicoDark.current)Color(0xFFFCA5A5) else Color(0xFFB91C1C))
                }
            }
            SettingsSection(R.drawable.ph_bell_fill,MaterialTheme.colorScheme.onSecondaryContainer,MaterialTheme.colorScheme.secondaryContainer,"Reminders",if(notifyGranted&&exactGranted)"Notifications and exact timing are ready." else "Check notification and alarm permissions."){
                if(BuildConfig.DEBUG||!notifyGranted||!exactGranted){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        if(BuildConfig.DEBUG){
                            FilledTonalButton(
                                onClick={
                                    val sent=Reminders.sendTest(context)
                                    testNotice=if(sent)"Test notification sent." else "Allow notifications in system settings first."
                                },
                                shape=RoundedCornerShape(50),
                                modifier=Modifier.weight(1f),
                            ){Text("Test alert")}
                        }
                        if(!notifyGranted||!exactGranted){
                            OutlinedButton(
                                onClick={
                                    val intent=if(!notifyGranted)Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName)
                                        else Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+context.packageName))
                                    context.startActivity(intent)
                                },
                                shape=RoundedCornerShape(50),
                                modifier=if(!BuildConfig.DEBUG)Modifier.fillMaxWidth() else Modifier,
                            ){Text("Allow notifications")}
                        }
                    }
                }
                testNotice?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            }
            SettingsSection(R.drawable.ph_text_align_left,MaterialTheme.colorScheme.onPrimaryContainer,MaterialTheme.colorScheme.primaryContainer,"Text reformatter","Optional. Notes are sent only when you ask."){
                TextField(key,{key=it},label={Text(if(settings.optBoolean("geminiConfigured"))"API key saved" else "Gemini API key")},singleLine=true,visualTransformation=PasswordVisualTransformation(),shape=PlicoSquircle(14.dp),colors=TextFieldDefaults.colors(focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent),modifier=Modifier.fillMaxWidth())
                val modelOptions = listOf(
                    "gemini-3.1-flash-lite" to "3.1 Flash-Lite",
                    "gemini-2.5-flash" to "2.5 Flash",
                    "gemini-2.5-pro" to "2.5 Pro",
                )
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    modelOptions.forEach{(id,label)->
                        val active = model == id
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if(active)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.dp,if(active)Color.Transparent else MaterialTheme.colorScheme.outline.copy(alpha=.4f),RoundedCornerShape(50))
                            .clickable{onGemini(null,id)}.padding(vertical=7.dp),
                            contentAlignment=Alignment.Center){
                            Text(label,style=MaterialTheme.typography.labelSmall,color=if(active)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://aistudio.google.com/apikey")))}){Text("Get API key")}
                    Spacer(Modifier.weight(1f))
                    if(settings.optBoolean("geminiConfigured"))TextButton(onClick={onGemini("",model)}){Text("Remove")}
                    Spacer(Modifier.width(4.dp))
                    Button(enabled=key.isNotBlank(),onClick={onGemini(key.trim(),model);key=""},shape=RoundedCornerShape(50)){Text("Save key")}
                }
            }
            SettingsSection(R.drawable.ph_shield_check,MaterialTheme.colorScheme.onSecondaryContainer,MaterialTheme.colorScheme.secondaryContainer,"Backup & storage","Compressed local backups. API keys and tokens are excluded."){
                val retentionDays = settings.optInt("binRetentionDays", 15)
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("Keep deleted notes in bin · $retentionDays days",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        listOf(15,30,60,90).forEach{days->
                            val active = retentionDays == days
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(50))
                                .background(if(active)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                                .border(1.dp,if(active)Color.Transparent else MaterialTheme.colorScheme.outline.copy(alpha=.4f),RoundedCornerShape(50))
                                .clickable{
                                    scope.launch{
                                        try{ withContext(io){Core.call(context,"bin_config",obj("days" to days))}; onRefresh() }
                                        catch(e:Exception){ onError(e) }
                                    }
                                }.padding(vertical=7.dp),
                                contentAlignment=Alignment.Center){
                                Text("${days}d",style=MaterialTheme.typography.labelSmall,color=if(active)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    FilledTonalButton(enabled=!backupBusy,onClick={exportBackup.launch("plico-backup-${java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.US).format(Date())}.plico.gz")},shape=RoundedCornerShape(50),modifier=Modifier.weight(1f)){
                        PhIcon(R.drawable.ph_download_simple,modifier=Modifier.size(16.dp));Spacer(Modifier.width(6.dp));Text("Export")
                    }
                    OutlinedButton(enabled=!backupBusy,onClick={importBackup.launch(arrayOf("application/gzip","application/octet-stream","application/json","*/*"))},shape=RoundedCornerShape(50),modifier=Modifier.weight(1f)){
                        PhIcon(R.drawable.ph_upload_simple,modifier=Modifier.size(16.dp));Spacer(Modifier.width(6.dp));Text("Import")
                    }
                }
                if(driveReconnectHint&&!connected){
                    Button(onClick={driveReconnectHint=false;onConnect()},shape=RoundedCornerShape(50),modifier=Modifier.fillMaxWidth()){
                        Text("Reconnect Google Drive")
                    }
                }
                TextButton(enabled=!backupBusy,onClick={
                    scope.launch{
                        backupBusy=true
                        try{
                            val res=withContext(io){Core.call(context,"integrity_check") as JSONObject}
                            backupNotice=if(res.optBoolean("ok"))"Healthy · ${res.optInt("items")} active, ${res.optInt("trashed")} in bin, ${res.optInt("tombstones")} tombstones, ${res.optInt("attachments")} files." else "Integrity check reported an issue."
                        }catch(e:Exception){onError(e)}finally{backupBusy=false}
                    }
                }){Text("Check database integrity")}
                backupNotice?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            }
            Box(Modifier.fillMaxWidth().clip(PlicoSquircle(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.45f),PlicoSquircle(20.dp)).padding(14.dp)){
                com.plico.app.updates.AndroidUpdateCard()
            }
            Row(Modifier.fillMaxWidth().padding(top=4.dp), horizontalArrangement=Arrangement.SpaceBetween, verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://kuberbassi.com")))}) {
                    Text("© Kuber Bassi", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement=Arrangement.spacedBy(2.dp), verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://plico.kuberbassi.com")))}) {
                        PhIcon(R.drawable.ph_globe, "Plico website", Modifier.size(18.dp))
                    }
                    IconButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/kuberbassi/plico")))}) {
                        PhIcon(R.drawable.ph_github_logo, "GitHub repository", Modifier.size(18.dp))
                    }
                    IconButton(onClick={context.startActivity(Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:me@kuberbassi.com")))}) {
                        PhIcon(R.drawable.ph_envelope_simple, "Email Kuber Bassi", Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
