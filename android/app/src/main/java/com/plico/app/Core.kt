package com.plico.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object NativeCore {
    init { System.loadLibrary("plico_core") }
    external fun call(root: String, request: String): String
}

object Core {
    fun call(context: Context, op: String, args: JSONObject = JSONObject()): Any {
        val request = JSONObject().put("op", op).put("args", args)
        val result = JSONObject(NativeCore.call(context.filesDir.resolve("workspace").absolutePath, request.toString()))
        check(result.getBoolean("ok")) { result.optString("error", "Plico couldn't complete the action") }
        return result.get("value")
    }
    fun list(context: Context): List<Item> = (call(context,"list") as JSONArray).items()
}

fun obj(vararg values: Pair<String, Any?>): JSONObject = JSONObject().apply {
    values.forEach { (key,value) -> put(key,value ?: JSONObject.NULL) }
}
fun JSONArray.items(): List<Item> = (0 until length()).map { Item(getJSONObject(it)) }

@androidx.compose.runtime.Immutable
data class Item(val json: JSONObject) {
    val id get() = json.getString("id")
    val kind get() = json.getString("kind")
    val title get() = json.optString("title")
    val displayTitle get() = title.ifBlank { "Untitled $kind" }
    val body get() = json.optString("body")
    val folder get() = json.stringOrNull("folderId")
    val folderOrder get() = json.longOrNull("folderOrder") ?: created
    val favorite get() = json.optBoolean("favorite")
    val trashedAt get() = json.longOrNull("trashedAt")
    val archived get() = json.optBoolean("archived")
    val completed get() = json.optBoolean("completed")
    val updated get() = json.optLong("updatedAt")
    val created get() = json.optLong("createdAt")
    val opened get() = json.longOrNull("openedAt")
    val reminder get() = json.longOrNull("reminderAt")
    val repeat get() = json.longOrNull("repeatMinutes")
    val until get() = json.longOrNull("repeatUntil")
    fun with(patch: JSONObject): Item = Item(JSONObject().apply {
        json.keys().forEach { key -> put(key,json.get(key)) }
        patch.keys().forEach { key -> put(key, patch.get(key)) }
        put("updatedAt",System.currentTimeMillis())
    })
}

fun JSONObject.stringOrNull(key: String): String? = if(isNull(key)) null else optString(key)
fun JSONObject.longOrNull(key: String): Long? = if(isNull(key)) null else optLong(key)
