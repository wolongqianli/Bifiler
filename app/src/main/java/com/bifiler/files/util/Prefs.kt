package com.bifiler.files.util

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

object Prefs {
    private var sp: SharedPreferences? = null
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (sp == null) {
            sp = context.applicationContext.getSharedPreferences("bifiler_prefs", Context.MODE_PRIVATE)
        }
    }

    @Synchronized
    private fun store(): SharedPreferences? {
        sp?.let { return it }
        val ctx = appContext ?: return null
        return try {
            ctx.getSharedPreferences("bifiler_prefs", Context.MODE_PRIVATE).also { sp = it }
        } catch (_: Throwable) { null }
    }

    var dualPane: Boolean
        get() = runCatching { store()?.getBoolean("dualPane", true) }.getOrNull() ?: true
        set(v) { store()?.edit()?.putBoolean("dualPane", v)?.apply() }

    var showHidden: Boolean
        get() = runCatching { store()?.getBoolean("showHidden", false) }.getOrNull() ?: false
        set(v) { store()?.edit()?.putBoolean("showHidden", v)?.apply() }

    var gridView: Boolean
        get() = runCatching { store()?.getBoolean("gridView", false) }.getOrNull() ?: false
        set(v) { store()?.edit()?.putBoolean("gridView", v)?.apply() }

    /** 0=name, 1=size, 2=date, 3=type */
    var sortBy: Int
        get() = (runCatching { store()?.getInt("sortBy", 0) }.getOrNull() ?: 0).coerceIn(0, 3)
        set(v) { store()?.edit()?.putInt("sortBy", v)?.apply() }

    var sortAsc: Boolean
        get() = runCatching { store()?.getBoolean("sortAsc", true) }.getOrNull() ?: true
        set(v) { store()?.edit()?.putBoolean("sortAsc", v)?.apply() }

    var rootMode: Boolean
        get() = runCatching { store()?.getBoolean("rootMode", false) }.getOrNull() ?: false
        set(v) { store()?.edit()?.putBoolean("rootMode", v)?.apply() }

    var wifiPort: Int
        get() = runCatching { store()?.getInt("wifiPort", 8080) }.getOrNull() ?: 8080
        set(v) { store()?.edit()?.putInt("wifiPort", v)?.apply() }

    var wifiTokenEnabled: Boolean
        get() = runCatching { store()?.getBoolean("wifiToken", true) }.getOrNull() ?: true
        set(v) { store()?.edit()?.putBoolean("wifiToken", v)?.apply() }

    var lastLeftPath: String
        get() = runCatching { store()?.getString("lastLeftPath", "local:/storage/emulated/0") ?: "local:/storage/emulated/0" }.getOrNull() ?: "local:/storage/emulated/0"
        set(v) { store()?.edit()?.putString("lastLeftPath", v)?.apply() }

    var lastRightPath: String
        get() = runCatching { store()?.getString("lastRightPath", "local:/storage/emulated/0") ?: "local:/storage/emulated/0" }.getOrNull() ?: "local:/storage/emulated/0"
        set(v) { store()?.edit()?.putString("lastRightPath", v)?.apply() }

    var favorites: MutableList<String>
        get() {
            return try {
                val raw = store()?.getString("favorites", "[]") ?: "[]"
                val arr = JSONArray(raw)
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)
                    if (s.isNotEmpty()) list.add(s)
                }
                list
            } catch (_: Exception) {
                mutableListOf()
            }
        }
        set(list) {
            val arr = JSONArray()
            list.forEach { arr.put(it) }
            store()?.edit()?.putString("favorites", arr.toString())?.apply()
        }

    fun toggleFavorite(locator: String): Boolean {
        val list = favorites
        val exists = list.contains(locator)
        if (exists) list.remove(locator) else list.add(locator)
        favorites = list
        return !exists
    }
}
