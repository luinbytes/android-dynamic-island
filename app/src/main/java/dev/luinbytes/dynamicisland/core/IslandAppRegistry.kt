package dev.luinbytes.dynamicisland.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Remembers which apps have offered something to the Island, so the user can block or favour
 * them. Stores package names only, never content. Main thread only.
 */
object IslandAppRegistry {
    private const val PREFS = "island_seen_apps"
    private const val KEY = "packages"
    private const val MAX = 200

    private var prefs: SharedPreferences? = null

    /** Observable by Compose. */
    var seenPackages by mutableStateOf<Set<String>>(emptySet())
        private set

    fun initialize(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        seenPackages = store.getStringSet(KEY, emptySet())?.toSet().orEmpty()
    }

    fun record(packageName: String) {
        if (packageName.isBlank() || packageName in seenPackages || seenPackages.size >= MAX) return
        val next = seenPackages + packageName
        seenPackages = next
        prefs?.edit()?.putStringSet(KEY, next)?.apply()
    }

    fun forget(packageName: String) {
        if (packageName !in seenPackages) return
        val next = seenPackages - packageName
        seenPackages = next
        prefs?.edit()?.putStringSet(KEY, next)?.apply()
    }
}
