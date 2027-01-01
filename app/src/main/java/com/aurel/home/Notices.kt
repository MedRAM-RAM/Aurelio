package com.aurel.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** [NoticeCore]'s list on this phone (notices.json). */
object Notices {
    private fun store(ctx: Context) = JsonFile.of(File(ctx.filesDir, "notices.json"))

    /** Oldest first. Shared: read them, never change them. */
    fun all(ctx: Context): List<JSONObject> = store(ctx).peek().objects(JsonFile.ITEMS)

    /** False when it was said a short while ago. */
    fun add(ctx: Context, entry: JSONObject): Boolean = store(ctx).edit { r ->
        val next = NoticeCore.add(r.array(JsonFile.ITEMS).objects(), entry) ?: return@edit false
        r.put(JsonFile.ITEMS, JSONArray(next)); true
    }

    fun readAll(ctx: Context) = store(ctx).edit { r -> r.array(JsonFile.ITEMS).objects().forEach { it.put("read", true) } }

    fun clear(ctx: Context) = store(ctx).edit { r -> r.put(JsonFile.ITEMS, JSONArray()) }
}
