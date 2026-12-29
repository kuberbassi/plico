package com.plico.app

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Coalesce text changes while preserving ordered writes and lifecycle flushes. */
internal class WorkspaceEdits(
    context: Context,
    private val dispatcher: CoroutineDispatcher,
    private val onError: (Throwable) -> Unit,
) {
    private val appContext=context.applicationContext
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val pending=linkedMapOf<String,JSONObject>()
    private var scheduled:Job?=null
    private var writing:Job?=null

    fun enqueue(id:String,patch:JSONObject) {
        val merged=pending.getOrPut(id){JSONObject()}
        patch.keys().forEach { merged.put(it,patch.get(it)) }
        val textOnly=patch.keys().asSequence().all { it=="title"||it=="body" }
        if(!textOnly){flush();return}
        scheduled?.cancel()
        scheduled=scope.launch { delay(180);flush() }
    }

    fun flush() {
        scheduled?.cancel()
        scheduled=null
        if(pending.isEmpty())return
        val batch=pending.toMap()
        pending.clear()
        val previous=writing
        writing=scope.launch {
            previous?.join()
            for((id,patch) in batch){
                try{
                    withContext(dispatcher){
                        Core.call(appContext,"patch",obj("id" to id,"patch" to patch))
                        if(listOf("reminderAt","repeatMinutes","repeatUntil","completed","archived","deleted").any(patch::has))Reminders.schedule(appContext)
                    }
                }catch(error:Exception){onError(error)}
            }
        }
    }

    suspend fun awaitWrites() { flush();writing?.join() }

    fun dispose() {
        flush()
        scope.launch { writing?.join();scope.cancel() }
    }
}
