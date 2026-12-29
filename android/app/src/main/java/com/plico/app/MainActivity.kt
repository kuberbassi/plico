package com.plico.app

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.platform.LocalContext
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
import com.google.android.gms.auth.api.identity.Identity
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private val light = lightColorScheme(
    primary=Color(0xFF235BE0),onPrimary=Color.White,primaryContainer=Color(0xFFDAE5FF),
    onPrimaryContainer=Color(0xFF153F97),secondaryContainer=Color(0xFFD6F3EB),
    onSecondaryContainer=Color(0xFF087F73),background=Color(0xFFF9FAFC),surface=Color(0xFFF9FAFC),
    surfaceContainer=Color(0xFFEDF0F5),surfaceContainerLow=Color(0xFFE8EDF5),onSurface=Color(0xFF15233A),
    onSurfaceVariant=Color(0xFF43536C),outline=Color(0xFFA0B0C7)
)
private val dark = darkColorScheme(
    primary=Color(0xFF76A9FF),onPrimary=Color(0xFF101E38),primaryContainer=Color(0xFF293E62),
    secondaryContainer=Color(0xFF293E62),background=Color(0xFF121923),surface=Color(0xFF121923),
    surfaceContainer=Color(0xFF171F2C),surfaceContainerLow=Color(0xFF273448),
    onSurface=Color(0xFFF2F6FD),onSurfaceVariant=Color(0xFFBCCCE1)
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
private data class Revision(val id:String,val original:String,val proposed:String)
private val io = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun PhIcon(id:Int,description:String?=null,modifier:Modifier=Modifier.size(22.dp),tint:Color=MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(painterResource(id),contentDescription=description,modifier=modifier,tint=tint)
}

class MainActivity: ComponentActivity() {
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BinWorker.schedule(this)
        setContent {
            MaterialExpressiveTheme(colorScheme=if(isSystemInDarkTheme())dark else light) {
                Surface(Modifier.fillMaxSize()) { Plico() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun Plico() {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val snackbar=remember { SnackbarHostState() }
    var entries by remember { mutableStateOf<List<Item>>(emptyList()) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var page by rememberSaveable { mutableStateOf("all") }
    var query by rememberSaveable { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<Item>?>(null) }
    var dialog by remember { mutableStateOf("") }
    var reminderId by remember { mutableStateOf<String?>(null) }
    var actionId by remember { mutableStateOf<String?>(null) }
    var focusTodo by remember { mutableStateOf<String?>(null) }
    var focusTitle by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableStateOf<Revision?>(null) }
    var reformatting by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(JSONObject()) }
    var connected by remember { mutableStateOf(Drive.enabled(context)) }
    var syncing by remember { mutableStateOf(false) }
    val drawer=rememberDrawerState(DrawerValue.Closed)
    val gridState=rememberLazyGridState()
    val item=entries.find { it.id==selected }
    val actionItem=entries.find { it.id==actionId }
    val folders=entries.filter { it.kind=="folder"&&!it.archived }
        .sortedWith(compareBy<Item>{it.folderOrder}.thenBy{it.created}.thenBy{it.id})
    val currentFolder=folders.find { it.id==page }
    val notifyPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted)scope.launch(io){Reminders.schedule(context)}
    }
    fun error(e:Throwable) { scope.launch { snackbar.showSnackbar(e.message ?: "Couldn't complete the action") } }
    suspend fun refresh() {
        val result=withContext(io){Core.list(context) to (Core.call(context,"settings") as JSONObject)}
        entries=result.first; settings=result.second
    }
    fun sync() {
        if(!connected||syncing)return
        syncing=true
        scope.launch {
            try { withContext(Dispatchers.IO){Drive.sync(context)};refresh() }
            catch(e:Exception){error(e)}
            finally{syncing=false}
        }
    }
    fun authorize(token:String) {
        connected=true;Drive.setEnabled(context,true)
        scope.launch {
            try { withContext(Dispatchers.IO){Core.call(context,"drive_config",obj("accessToken" to token));Core.call(context,"sync");Reminders.schedule(context)};refresh() }
            catch(e:Exception){error(e)}
        }
    }
    val googleResolution=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){ result ->
        if(result.resultCode==android.app.Activity.RESULT_OK) {
            try { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data).accessToken?.let(::authorize) }
            catch(e:Exception){error(e)}
        }
    }
    fun connect() {
        Identity.getAuthorizationClient(context).authorize(Drive.request())
            .addOnSuccessListener { result ->
                if(result.hasResolution()) result.pendingIntent?.let { googleResolution.launch(IntentSenderRequest.Builder(it).build()) }
                else result.accessToken?.let(::authorize)
            }.addOnFailureListener { error(it) }
    }
    fun patch(id:String, value:JSONObject) {
        entries=entries.map { if(it.id==id)it.with(value) else it }.filter { !it.json.optBoolean("deleted") }
        scope.launch {
            try { withContext(io){
                Core.call(context,"patch",obj("id" to id,"patch" to value))
                if(listOf("reminderAt","completed","archived","deleted").any(value::has))Reminders.schedule(context)
            } } catch(e:Exception){error(e);refresh()}
        }
    }
    fun select(target:Item) { selected=target.id;focusTitle=null;patch(target.id,obj("openedAt" to System.currentTimeMillis())) }
    suspend fun reorderFolders(parent:String?, ids:List<String>):Boolean {
        return try {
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
                val new=withContext(io){Item(Core.call(context,"create",obj("kind" to kind,"title" to title,"folderId" to folderId)) as JSONObject)}
                entries=entries+new;query="";dialog=""
                when(kind){
                    "folder"->{page=new.id;selected=null}
                    "todo"->{if(currentFolder==null&&page!="all"&&page!="todos")page="todos";selected=null;focusTodo=new.id}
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
        if(!settings.optBoolean("geminiConfigured")){dialog="settings";return}
        reformatting=target.id
        scope.launch {
            try{
                val text=withContext(Dispatchers.IO){Core.call(context,"gemini",obj("text" to target.body,"mode" to mode)) as String}
                revision=Revision(target.id,target.body,text);dialog="revision"
            }catch(e:Exception){error(e)}
            finally{reformatting=null}
        }
    }
    LaunchedEffect(Unit) {
        try { refresh();withContext(io){Reminders.deliver(context)};if(connected)sync() } catch(e:Exception){error(e)}
    }
    DisposableEffect(context) {
        val lifecycle=(context as ComponentActivity).lifecycle
        val observer=LifecycleEventObserver { _, event ->
            if(event==Lifecycle.Event.ON_RESUME)scope.launch {
                try{withContext(io){Reminders.schedule(context)};refresh()}catch(e:Exception){error(e)}
            }
        }
        lifecycle.addObserver(observer)
        onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(page) { while(page=="bin"){delay(60000);refresh()} }
    LaunchedEffect(connected) { while(connected){delay(120000);sync()} }
    LaunchedEffect(query,entries) {
        if(query.isBlank())matches=null
        else {delay(120);try{matches=withContext(io){(Core.call(context,"search",obj("query" to query)) as JSONArray).items()}}catch(e:Exception){error(e)}}
    }
    LaunchedEffect(page,query) { gridState.scrollToItem(0) }
    BackHandler(selected!=null){selected=null}
    ModalNavigationDrawer(drawerState=drawer,gesturesEnabled=item==null,drawerContent={
        ModalDrawerSheet(drawerShape=PlicoSquircle(24.dp),drawerContainerColor=MaterialTheme.colorScheme.surfaceContainer) {
            Spacer(Modifier.height(23.dp))
            Row(Modifier.padding(horizontal=24.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Image(painterResource(R.drawable.plico_icon),contentDescription=null,modifier=Modifier.size(36.dp))
                Text("plico",fontSize=28.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-1).sp)
            }
            Spacer(Modifier.height(12.dp))
            destinations.forEach { destination ->
                NavigationDrawerItem(label={Text(destination.label)},icon={PhIcon(destination.icon)},selected=page==destination.id,onClick={page=destination.id;selected=null;query="";scope.launch{drawer.close()}},modifier=Modifier.padding(horizontal=12.dp))
            }
            Row(Modifier.fillMaxWidth().padding(start=26.dp,end=16.dp,top=18.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Folders",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick={dialog="folder";scope.launch{drawer.close()}}){PhIcon(R.drawable.ph_folder_plus,"New folder")}
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                @Composable fun Branch(parent:String?,depth:Int,visited:Set<String>){
                    folders.filter { it.folder==parent&&it.id !in visited }.forEach { f ->
                        NavigationDrawerItem(label={Text(f.displayTitle,maxLines=1,overflow=TextOverflow.Ellipsis)},icon={PhIcon(R.drawable.ph_folder)},selected=page==f.id,
                            onClick={page=f.id;selected=null;query="";scope.launch{drawer.close()}},modifier=Modifier.padding(start=(12+depth*14).dp,end=12.dp))
                        Branch(f.id,depth+1,visited+f.id)
                    }
                }
                Branch(null,0,emptySet())
            }
            NavigationDrawerItem(label={Text("Settings")},icon={PhIcon(R.drawable.ph_gear)},selected=false,onClick={dialog="settings";scope.launch{drawer.close()}},modifier=Modifier.padding(horizontal=12.dp))
            Row(Modifier.padding(24.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(3.dp)))
                Text(if(connected)"Google Drive connected" else "Stored on this device",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }) {
        Scaffold(snackbarHost={SnackbarHost(snackbar)},containerColor=MaterialTheme.colorScheme.background){ padding ->
            SharedTransitionLayout(Modifier.padding(padding).imePadding().fillMaxSize()) {
                val sharedScope = this
                AnimatedContent(
                    targetState=item?.id,
                    transitionSpec={
                        (fadeIn(tween(220)) togetherWith fadeOut(tween(160))).using(SizeTransform(clip=false))
                    },
                    label="Workspace to note",
                    modifier=Modifier.fillMaxSize(),
                ) { screenId ->
                    val visibility=this
                    val screenItem=entries.find { it.id==screenId }
                    if(screenItem!=null) {
                        val settled=visibility.transition.currentState==EnterExitState.Visible &&
                            !visibility.transition.isRunning && !sharedScope.isTransitionActive && selected==screenId
                        key(screenId){
                            val morph = if(screenItem.kind=="folder") Modifier else sharedScope.noteMorph(
                                screenItem.id,visibility,restingRadius=0.dp,movingRadius=PlicoMotion.CardRadius,
                            )
                            var liveMounted by remember(screenId){mutableStateOf(false)}
                            var livePainted by remember(screenId){mutableStateOf(false)}
                            LaunchedEffect(settled){
                                if(settled){withFrameNanos{};liveMounted=true}
                                else{liveMounted=false;livePainted=false}
                            }
                            Box(Modifier.fillMaxSize()){
                                // The shared layer is entirely Compose content. AndroidView's
                                // hardware-backed document lives as a sibling at resting bounds.
                                Box(morph.fillMaxSize().background(MaterialTheme.colorScheme.background)){
                                    if(!settled||!livePainted)TransitionNotePreview(screenItem,folders)
                                }
                                if(settled&&liveMounted){
                                    Editor(screenItem,folders,Modifier.fillMaxSize(),focusTitle==screenItem.id,
                                        onBack={selected=null},onPatch={patch(screenItem.id,it)},onMove={action(screenItem,"move")},
                                        onReminder={reminder(screenItem)},onDelete={action(screenItem,"delete")},onError=::error,
                                        onAI={mode->reformat(screenItem,mode)},busy=reformatting==screenItem.id,
                                        onDocumentReady={livePainted=true})
                                }
                            }
                        }
                    }else if(screenId==null){
                        val list=(if(query.isNotBlank()&&page!="bin")matches.orEmpty() else entries.filter {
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
                            if(page=="recent")collection.sortedByDescending{it.opened?:0L}
                            else collection.sortedWith(compareByDescending<Item>{it.created}.thenByDescending{it.id})
                        }
                        val folderShelf = if(query.isBlank()&&(page=="all"||currentFolder!=null))folders.filter{it.folder==currentFolder?.id}else emptyList()
                        WorkspaceContent(
                            modifier=Modifier.fillMaxSize(),sharedScope=sharedScope,visibility=visibility,gridState=gridState,
                            title=if(query.isNotBlank())"Search results" else currentFolder?.displayTitle?:destinations.find{it.id==page}?.label?:"All items",
                            page=page,query=query,items=list,subfolders=folderShelf,
                            currentFolder=currentFolder,focusTodo=focusTodo,
                            onQuery={query=it},onDrawer={scope.launch{drawer.open()}},
                            onCreate={if(it=="folder-dialog")dialog="folder" else create(it)},onFolder={page=it.id;query=""},onOpen={select(it)},
                            onPatch={target,value->patch(target.id,value)},onReminder={reminder(it)},
                            onMove={action(it,"move")},onDelete={action(it,"delete")},
                            onNewTodo={target->create("todo","",target.folder)},onFocusHandled={focusTodo=null},
                            onReorder={ids->reorderFolders(currentFolder?.id,ids)},
                        )
                    }else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                }
            }
        }
    }
    when(dialog) {
        "folder" -> {
            var name by remember { mutableStateOf("") }
            AlertDialog(shape=PlicoSquircle(24.dp),onDismissRequest={dialog=""},title={Text("New folder")},text={OutlinedTextField(name,{name=it},shape=PlicoSquircle(14.dp),label={Text("Folder name")},singleLine=true)},
                confirmButton={Button(onClick={create("folder",name.trim())},enabled=name.isNotBlank()){Text("Create")}},dismissButton={TextButton(onClick={dialog=""}){Text("Cancel")}})
        }
        "reminder" -> entries.find{it.id==reminderId}?.let{target ->
            ReminderDialog(target,{dialog=""},{data->
                patch(target.id,data);dialog=""
                if(Build.VERSION.SDK_INT>=33)notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
        }
        "move" -> if(actionItem!=null)AlertDialog(shape=PlicoSquircle(24.dp),onDismissRequest={dialog=""},title={Text("Move to folder")},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick={patch(actionItem.id,obj("folderId" to null));dialog=""}){Text("Personal")}
                folders.filter{it.id!=actionItem.id}.forEach{f->TextButton(onClick={patch(actionItem.id,obj("folderId" to f.id));dialog=""}){Text(f.displayTitle)}}
            }
        },confirmButton={TextButton(onClick={dialog=""}){Text("Cancel")}})
        "delete" -> if(actionItem!=null)AlertDialog(shape=PlicoSquircle(24.dp),onDismissRequest={dialog=""},title={Text(if(actionItem.trashedAt!=null)"Delete permanently?" else if(actionItem.kind=="note")"Move note to bin?" else "Delete ${actionItem.kind}?")},text={Text(actionItem.displayTitle+if(actionItem.kind=="note"&&actionItem.trashedAt==null)"\n\nYou can restore this note for 15 days." else "")},confirmButton={Button(onClick={patch(actionItem.id,if(actionItem.kind=="note"&&actionItem.trashedAt==null)obj("trashedAt" to System.currentTimeMillis())else obj("deleted" to true));if(selected==actionItem.id)selected=null;dialog=""}){Text("Delete")}},dismissButton={TextButton(onClick={dialog=""}){Text("Cancel")}})
        "revision" -> revision?.let{candidate->
            var proposal by remember(candidate){mutableStateOf(candidate.proposed)}
            AlertDialog(shape=PlicoSquircle(24.dp),onDismissRequest={dialog=""},title={Text("Review reformatting")},text={
                RichDocument(proposal,{proposal=it},{},::error,Modifier.fillMaxWidth().height(300.dp))
            },confirmButton={Button(onClick={
                val current=entries.find{it.id==candidate.id}
                if(current?.body==candidate.original){patch(candidate.id,obj("body" to proposal));dialog=""}
                else{error(IllegalStateException("The note changed while reformatting. Try again."));dialog=""}
            }){Text("Apply revision")}},dismissButton={TextButton(onClick={dialog=""}){Text("Discard")}})
        }
        "settings" -> SettingsDialog(settings,connected,syncing,onDismiss={dialog=""},onConnect=::connect,onSync=::sync,onDisconnect={
            Drive.setEnabled(context,false);connected=false
            scope.launch{withContext(io){Core.call(context,"drive_disconnect")};refresh()}
        },onGemini={key,model->scope.launch{try{withContext(io){Core.call(context,"gemini_config",if(key==null)obj("model" to model)else obj("key" to key,"model" to model))};refresh()}catch(e:Exception){error(e)}}})
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun WorkspaceContent(
    modifier:Modifier,sharedScope:SharedTransitionScope,visibility:AnimatedVisibilityScope,gridState:LazyGridState,
    title:String,page:String,query:String,items:List<Item>,subfolders:List<Item>,
    currentFolder:Item?,focusTodo:String?,onQuery:(String)->Unit,onDrawer:()->Unit,
    onCreate:(String)->Unit,onFolder:(Item)->Unit,onOpen:(Item)->Unit,onPatch:(Item,JSONObject)->Unit,
    onReminder:(Item)->Unit,onMove:(Item)->Unit,onDelete:(Item)->Unit,onNewTodo:(Item)->Unit,onFocusHandled:()->Unit,
    onReorder:suspend (List<String>)->Boolean,
) {
    val haze=rememberHazeState()
    val titleEntries=if(subfolders.isEmpty())1 else 2
    val grouped=query.isBlank()&&(page=="all"||currentFolder!=null)
    val noteItems=items.filter{it.kind=="note"}
    val todoItems=items.filter{it.kind=="todo"}
    val displayItems=if(grouped)noteItems+todoItems else items
    LaunchedEffect(focusTodo,items.size){
        if(focusTodo!=null){
            val index=displayItems.indexOfFirst{it.id==focusTodo}
            if(index>=0)gridState.animateScrollToItem(titleEntries+index+if(grouped)2 else 0)
        }
    }
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)){
        LazyVerticalGrid(
            columns=GridCells.Adaptive(minSize=148.dp),state=gridState,
            modifier=Modifier.fillMaxSize().hazeSource(haze),
            contentPadding=PaddingValues(start=16.dp,end=16.dp,top=84.dp,bottom=108.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
        ){
            item(key="heading",span={GridItemSpan(maxLineSpan)}){
                Row(Modifier.fillMaxWidth().padding(start=4.dp,end=4.dp,top=10.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(title,fontSize=34.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.9).sp)
                        Spacer(Modifier.height(5.dp))
                        Text(if(grouped)"${noteItems.size} ${if(noteItems.size==1)"note" else "notes"}, ${todoItems.size} ${if(todoItems.size==1)"todo" else "todos"}" else "${items.size} ${if(items.size==1)"item" else "items"}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if(currentFolder!=null)ItemOptions(currentFolder,onOpen,onPatch,onReminder,onMove,onDelete)
                }
            }
            if(subfolders.isNotEmpty())item(key="folders",span={GridItemSpan(maxLineSpan)}){
                FolderShelf(subfolders,onFolder,onReorder,Modifier.padding(bottom=8.dp))
            }
            fun LazyGridScope.drawItems(entries:List<Item>){
                items(entries,key={it.id},span={target->GridItemSpan(if(target.kind=="note")1 else maxLineSpan)}){ target ->
                val morph=if(target.kind=="folder")Modifier else sharedScope.noteMorph(target.id,visibility,
                    restingRadius=if(target.kind=="note")PlicoMotion.CardRadius else 16.dp,movingRadius=0.dp)
                if(target.kind=="todo")TodoStackRow(target,focusTodo==target.id,onFocusHandled,
                    onTitle={onPatch(target,obj("title" to it))},onCheck={onPatch(target,obj("completed" to it))},
                    onNext={if(target.title.isNotBlank()&&!target.archived&&query.isBlank())onNewTodo(target)},
                    onOpen=onOpen,onPatch=onPatch,onReminder=onReminder,onMove=onMove,onDelete=onDelete,onQuickDelete={onPatch(target,obj("deleted" to true))},modifier=Modifier.animateItem().then(morph))
                else if(target.kind=="note")NoteCard(target,onOpen={if(target.trashedAt==null)onOpen(target)},modifier=Modifier.animateItem().then(morph),
                    options={ItemOptions(target,onOpen,onPatch,onReminder,onMove,onDelete)})
                else Row(Modifier.fillMaxWidth().clip(PlicoSquircle(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).clickable{onFolder(target)}.padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                    PhIcon(R.drawable.ph_folder);Spacer(Modifier.width(12.dp));Text(target.displayTitle,Modifier.weight(1f));PhIcon(R.drawable.ph_caret_right,modifier=Modifier.size(18.dp))
                }
            }
            }
            if(grouped){
                item(key="notes-header",span={GridItemSpan(maxLineSpan)}){
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                        PhIcon(R.drawable.ph_file_text,tint=MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text("Notes",fontSize=19.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                        MotionIconButton(onClick={onCreate("note")}){PhIcon(R.drawable.ph_plus,"Add note")}
                    }
                }
                drawItems(noteItems)
                item(key="todos-header",span={GridItemSpan(maxLineSpan)}){
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                        PhIcon(R.drawable.ph_list_checks,tint=MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text("Todos",fontSize=19.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                        if(todoItems.isNotEmpty())Text("${todoItems.count{it.completed}}/${todoItems.size}",color=MaterialTheme.colorScheme.onSurfaceVariant)
                        MotionIconButton(onClick={onCreate("todo")}){PhIcon(R.drawable.ph_plus,"Add todo")}
                    }
                }
                drawItems(todoItems)
            }else drawItems(displayItems)
            if(items.isEmpty()&&(query.isNotBlank()||(page=="archive"||page=="bin")))item(span={GridItemSpan(maxLineSpan)}){
                Text(if(query.isNotBlank())"No matching items" else if(page=="bin")"Your bin is empty. Notes stay here for 15 days." else "Your archive is empty",Modifier.padding(12.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(page!="archive"&&page!="bin"&&query.isBlank())item(span={GridItemSpan(maxLineSpan)}){AddButton(page,onCreate,primary=false)}
        }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp)
            .frostedSurface(haze,PlicoSquircle(22.dp)).padding(start=4.dp,end=10.dp),verticalAlignment=Alignment.CenterVertically){
            MotionIconButton(onClick=onDrawer){PhIcon(R.drawable.ph_sidebar_simple,"Open navigation")}
            Spacer(Modifier.width(7.dp))
            PhIcon(R.drawable.ph_magnifying_glass,modifier=Modifier.size(20.dp))
            BasicTextField(value=query,onValueChange=onQuery,modifier=Modifier.weight(1f).padding(horizontal=10.dp,vertical=14.dp),singleLine=true,
                textStyle=TextStyle(fontSize=16.sp,color=MaterialTheme.colorScheme.onSurface),cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox={inner->Box{if(query.isEmpty())Text("Search",fontSize=16.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);inner()}})
            if(query.isNotEmpty())MotionIconButton(onClick={onQuery("")}){PhIcon(R.drawable.ph_x,"Clear search")}
        }
        if(page!="archive"&&page!="bin"&&query.isBlank()){
            Box(Modifier.align(Alignment.BottomEnd).padding(end=20.dp,bottom=20.dp)
                .frostedSurface(haze,PlicoSquircle(24.dp)).padding(5.dp)){
                AddButton(page,onCreate,primary=true)
            }
        }
    }
}

@Composable
private fun AddButton(page:String,onCreate:(String)->Unit,primary:Boolean){
    var expanded by remember{mutableStateOf(false)}
    val click= { when(page){"todos"->onCreate("todo");"notes"->onCreate("note");else->expanded=true} }
    val label=if(primary)"Add" else when(page){"todos"->"Add todo";"notes"->"Add note";else->"Add item"}
    Box{
        MotionAction(onClick=click,primary=primary){
            PhIcon(R.drawable.ph_plus,tint=if(primary)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,modifier=Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp));Text(label,color=if(primary)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Medium)
        }
        DropdownMenu(expanded,{expanded=false},shape=PlicoSquircle(18.dp)){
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
    modifier:Modifier=Modifier,
){
    val requester=remember{FocusRequester()}
    LaunchedEffect(focus){if(focus){requester.requestFocus();onFocusHandled()}}
    Row(modifier.fillMaxWidth().clip(PlicoSquircle(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .combinedClickable(onClick={},onLongClick={onReminder(item)}).padding(vertical=4.dp,horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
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
}

internal fun noteExcerpt(body:String):String = body
    .replace(Regex("!\\[[^]]*]\\([^)]*\\)"),"Image")
    .replace(Regex("\\[([^]]+)]\\([^)]*\\)"),"$1")
    .replace(Regex("(?m)^\\s*:::[^\\n]*$"),"")
    .replace(Regex("(?m)^\\s*(#{1,6}\\s+|[-*+]\\s+\\[[ xX]]\\s+|[-*+]\\s+|>\\s*)"),"")
    .replace(Regex("[*_~`]"),"").trim()

@Composable
private fun NoteCard(item:Item,onOpen:()->Unit,modifier:Modifier=Modifier,options:@Composable ()->Unit){
    val interactions=remember{MutableInteractionSource()}
    val excerpt=remember(item.body){noteExcerpt(item.body)}
    val shape=PlicoSquircle(PlicoMotion.CardRadius)
    Column(modifier.fillMaxWidth().height(168.dp).tactilePress(interactions)
        .clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .border(.75.dp,MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f),shape)
        .clickable(interactions,indication=null,role=Role.Button,onClick=onOpen)
        .padding(start=15.dp,end=8.dp,top=14.dp,bottom=5.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            PhIcon(R.drawable.ph_file_text,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(20.dp))
            Text(item.displayTitle,Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(item.favorite)PhIcon(R.drawable.ph_star_fill,"Favourite",modifier=Modifier.size(16.dp),tint=MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(8.dp))
        Text(excerpt.ifEmpty{"Empty note"},Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=3,overflow=TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(if(item.trashedAt!=null)"${((item.trashedAt!!+15L*86400000-System.currentTimeMillis()+86399999)/86400000).coerceAtLeast(0)} days left" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.updated)),Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
            options()
        }
    }
}

@Composable
private fun ItemOptions(item:Item,onOpen:(Item)->Unit,onPatch:(Item,JSONObject)->Unit,onReminder:(Item)->Unit,onMove:(Item)->Unit,onDelete:(Item)->Unit){
    var menu by remember{mutableStateOf(false)}
    Box{
        MotionIconButton(onClick={menu=true}){PhIcon(R.drawable.ph_dots_three,"Item options")}
        DropdownMenu(menu,{menu=false},shape=PlicoSquircle(18.dp)){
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
    val barShape=PlicoSquircle(22.dp)
    Column(Modifier.fillMaxSize()){
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp).clip(barShape)
            .background(colors.surfaceContainerLow.copy(alpha=.94f)).border(.75.dp,colors.outlineVariant.copy(alpha=.6f),barShape)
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
                fontSize=34.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.8).sp,color=colors.onSurface)
        }
        if(item.kind!="folder"){
            Row(Modifier.padding(start=24.dp,end=24.dp,top=10.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.created)),style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                Box(Modifier.size(3.dp).background(colors.onSurfaceVariant,RoundedCornerShape(2.dp)))
                Text("Saved locally",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
            }
            Text(noteExcerpt(item.body).take(400),Modifier.padding(horizontal=24.dp,vertical=4.dp),style=MaterialTheme.typography.bodyMedium,
                color=colors.onSurfaceVariant,maxLines=12,overflow=TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Editor(item:Item,folders:List<Item>,modifier:Modifier,focusTitle:Boolean,onBack:()->Unit,onPatch:(JSONObject)->Unit,onMove:()->Unit,onReminder:()->Unit,onDelete:()->Unit,onError:(Throwable)->Unit,onAI:(String)->Unit,busy:Boolean,onDocumentReady:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val focus=remember{FocusRequester()}
    var menu by remember{mutableStateOf(false)}
    var formatMenu by remember{mutableStateOf(false)}
    LaunchedEffect(focusTitle){if(focusTitle)focus.requestFocus()}
    LaunchedEffect(item.kind){if(item.kind=="folder")onDocumentReady()}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")){uri->
        if(uri!=null)scope.launch{try{withContext(io){context.contentResolver.openOutputStream(uri)?.use{it.write(item.body.toByteArray())}}}catch(e:Exception){onError(e)}}
    }
    Column(modifier.fillMaxSize()){
        val barShape=PlicoSquircle(22.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp).clip(barShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha=.94f))
            .border(.75.dp,MaterialTheme.colorScheme.outlineVariant.copy(alpha=.6f),barShape)
            .padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            MotionIconButton(onClick=onBack){PhIcon(R.drawable.ph_arrow_left,"Back")}
            Text(folders.find{it.id==item.folder}?.displayTitle?:"Personal",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(item.kind!="folder")Box{
                MotionIconButton(enabled=!busy,onClick={formatMenu=true}){PhIcon(R.drawable.ph_text_align_left,"Reformat text")}
                DropdownMenu(formatMenu,{formatMenu=false},shape=PlicoSquircle(18.dp)){
                    listOf("format" to "Reformat text","restructure" to "Organise text","snippet" to "Generate snippet","offline" to "Tidy spacing (offline)").forEach{(mode,label)->DropdownMenuItem(text={Text(label)},leadingIcon={PhIcon(R.drawable.ph_text_align_left)},onClick={formatMenu=false;onAI(mode)})}
                }
            }
            if(item.kind=="todo")MotionIconButton(onClick=onReminder){PhIcon(if(item.reminder!=null)R.drawable.ph_bell_fill else R.drawable.ph_bell,"Reminder")}
            MotionIconButton(onClick={onPatch(obj("favorite" to !item.favorite))},haptic=true){PhIcon(if(item.favorite)R.drawable.ph_star_fill else R.drawable.ph_star,"Favourite",tint=if(item.favorite)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)}
            Box{MotionIconButton(onClick={menu=true}){PhIcon(R.drawable.ph_dots_three,"More actions")};DropdownMenu(menu,{menu=false},shape=PlicoSquircle(18.dp)){
                DropdownMenuItem(text={Text("Move to folder")},leadingIcon={PhIcon(R.drawable.ph_folder)},onClick={menu=false;onMove()})
                DropdownMenuItem(text={Text(if(item.archived)"Restore" else "Archive")},leadingIcon={PhIcon(R.drawable.ph_archive)},onClick={menu=false;onPatch(obj("archived" to !item.archived));onBack()})
                if(item.kind!="folder")DropdownMenuItem(text={Text("Export Markdown")},leadingIcon={PhIcon(R.drawable.ph_download_simple)},onClick={menu=false;export.launch(item.displayTitle+".md")})
                DropdownMenuItem(text={Text("Delete")},leadingIcon={PhIcon(R.drawable.ph_trash)},onClick={menu=false;onDelete()})
            }}
        }
        Row(Modifier.padding(start=24.dp,end=24.dp,top=20.dp),verticalAlignment=Alignment.CenterVertically){
            if(item.kind=="todo")PhosphorCheck(item.completed,{onPatch(obj("completed" to it))})
            BasicTextField(item.title,{onPatch(obj("title" to it))},modifier=Modifier.weight(1f).focusRequester(focus),singleLine=true,
                textStyle=TextStyle(fontSize=34.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.8).sp,color=MaterialTheme.colorScheme.onSurface),
                cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),decorationBox={inner->Box{if(item.title.isBlank())Text(if(item.kind=="todo")"New todo" else "Untitled",fontSize=32.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);inner()}})
        }
        if(item.kind!="folder"){
            Row(Modifier.padding(start=24.dp,end=24.dp,top=10.dp,bottom=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.created)),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.size(3.dp).background(MaterialTheme.colorScheme.onSurfaceVariant,RoundedCornerShape(2.dp)))
                Text(if(busy)"Reformatting?" else "Saved locally",Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(item.reminder!=null)MotionIconButton(onClick=onReminder){PhIcon(R.drawable.ph_bell_fill,"Reminder scheduled")}
            }
            RichDocument(item.body,{onPatch(obj("body" to it))},{onAI("format")},onError,Modifier.weight(1f).fillMaxWidth(),
                formattingBar=true,onDocumentReady=onDocumentReady)
        }
    }
}

@Composable
private fun ReminderDialog(item:Item,onDismiss:()->Unit,onSave:(JSONObject)->Unit) {
    val context=LocalContext.current
    var whenAt by remember{mutableLongStateOf(item.reminder?:System.currentTimeMillis()+3600000)}
    var frequency by remember{mutableStateOf(item.repeat?.toString()?:"")}
    var until by remember{mutableStateOf(item.until)}
    fun chooseDate(timestamp:Long,selected:(Long)->Unit){
        val calendar=Calendar.getInstance().apply{timeInMillis=timestamp}
        DatePickerDialog(context,{_,y,m,d->
            calendar.set(y,m,d)
            TimePickerDialog(context,{_,h,min->calendar.set(Calendar.HOUR_OF_DAY,h);calendar.set(Calendar.MINUTE,min);calendar.set(Calendar.SECOND,0);selected(calendar.timeInMillis)},calendar.get(Calendar.HOUR_OF_DAY),calendar.get(Calendar.MINUTE),false).show()
        },calendar.get(Calendar.YEAR),calendar.get(Calendar.MONTH),calendar.get(Calendar.DAY_OF_MONTH)).show()
    }
    AlertDialog(shape=PlicoSquircle(24.dp),onDismissRequest=onDismiss,title={Text("Set a reminder")},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Text(item.displayTitle,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                listOf("In an hour" to 3600000L,"Tomorrow" to 86400000L,"Next week" to 604800000L).forEach{(label,ms)->AssistChip(onClick={whenAt=System.currentTimeMillis()+ms},label={Text(label)})}
            }
            FilledTonalButton(onClick={chooseDate(whenAt){whenAt=it}},modifier=Modifier.fillMaxWidth()){Text(DateFormat.getDateTimeInstance().format(Date(whenAt)))}
            Text("Repeat",Modifier.padding(top=14.dp),style=MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                listOf("Never" to "","Daily" to "1440","Weekly" to "10080","Hourly" to "60").forEach{(name,value)->FilterChip(selected=frequency==value,onClick={frequency=value},label={Text(name)})}
            }
            OutlinedTextField(frequency,{frequency=it.filter(Char::isDigit)},label={Text("Custom repeat (minutes)")},singleLine=true)
            if(frequency.isNotBlank())TextButton(onClick={chooseDate(until?:whenAt+604800000){until=it}}){Text(until?.let{DateFormat.getDateTimeInstance().format(Date(it))}?:"Set optional end date")}
            if(until!=null)TextButton(onClick={until=null}){Text("Clear end date")}
            if(item.reminder!=null)TextButton(onClick={onSave(obj("reminderAt" to null,"repeatMinutes" to null,"repeatUntil" to null))}){Text("Remove reminder")}
        }
    },confirmButton={Button(onClick={onSave(obj("reminderAt" to whenAt,"repeatMinutes" to frequency.toLongOrNull()?.takeIf{it>0},"repeatUntil" to until))}){Text("Save")}},dismissButton={TextButton(onClick=onDismiss){Text("Cancel")}})
}

@Composable
private fun SettingsDialog(settings:JSONObject,connected:Boolean,syncing:Boolean,onDismiss:()->Unit,onConnect:()->Unit,onDisconnect:()->Unit,onSync:()->Unit,onGemini:(String?,String)->Unit){
    val context=LocalContext.current
    var key by remember{mutableStateOf("")};var model by remember{mutableStateOf(settings.optString("geminiModel","gemini-3.1-flash-lite"))}
    AlertDialog(shape=PlicoSquircle(24.dp),onDismissRequest=onDismiss,title={Text("Settings")},text={
        Column(Modifier.verticalScroll(rememberScrollState())){
            Text("Google Drive",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Text("Synchronise your workspace automatically.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(connected){Text("● Connected",Modifier.padding(top=8.dp),color=MaterialTheme.colorScheme.primary);Row{TextButton(onClick=onDisconnect){Text("Disconnect")};TextButton(onClick=onSync,enabled=!syncing){Text(if(syncing)"Syncing…" else "Sync now")}}}
            else FilledTonalButton(onClick=onConnect,modifier=Modifier.padding(top=8.dp)){Text("Connect Google Drive")}
            HorizontalDivider(Modifier.padding(vertical=16.dp))
            Text("Reminders",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            if(Build.VERSION.SDK_INT>=31&&!context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()) {
                Text("Allow exact alarms for precise reminder times.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick={context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+context.packageName)))}){Text("Open reminder access")}
            }else Text("Reminder scheduling is ready.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(Modifier.padding(vertical=16.dp))
            Text("Text reformatter",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            Text("Optional. Your note is sent only when you request assistance.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(key,{key=it},label={Text(if(settings.optBoolean("geminiConfigured"))"API key saved" else "API key")},singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth().padding(top=8.dp))
            OutlinedTextField(model,{model=it},label={Text("Model")},singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=6.dp))
            Row { if(settings.optBoolean("geminiConfigured"))TextButton(onClick={onGemini("",model)}){Text("Remove key")};Button(onClick={onGemini(key.ifBlank{null},model);key=""}){Text("Save settings")} }
        }
    },confirmButton={TextButton(onClick=onDismiss){Text("Done")}})
}
