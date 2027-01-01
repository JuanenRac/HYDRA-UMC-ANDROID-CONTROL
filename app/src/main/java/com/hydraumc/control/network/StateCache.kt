// =============================================================================
// HYDRA-UMC CONTROL - Persistent cache for the last known system state
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val Context.cacheDataStore by preferencesDataStore(name = "state_cache")
private val KEY_LAST_STATE = stringPreferencesKey("last_known_state")
private val KEY_SAVED_AT = longPreferencesKey("last_known_state_saved_at")
private val KEY_SERVER = stringPreferencesKey("last_known_state_server")

/**
 * Manages persistence of the last known HydraState for offline viewing.
 */
class StateCache(private val context: Context) {

    /**
     * Saves the state to disk. Takes the already-serialized text, not the live
     * [JSONObject]: the caller serializes on the main thread (where the tree
     * is mutated by WebSocket deltas and optimistic commands) because org.json
     * is not thread-safe, and the DataStore lambda below runs on another one.
     * The camera credentials an administrator's tree carries are dropped
     * first - the cache has no use for them.
     */
    suspend fun saveState(serializedState: String, serverId: String) {
        val sanitized = redactSecrets(serializedState)
        edit { prefs ->
            prefs[KEY_LAST_STATE] = sanitized
            prefs[KEY_SAVED_AT] = System.currentTimeMillis()
            prefs[KEY_SERVER] = serverId
        }
    }

    companion object {
        /** Keys of the settings tree that hold credentials and never go to disk. */
        private val SECRET_KEYS = setOf("ipUsername", "ipPassword")

        /** [serializedState] without any [SECRET_KEYS] at any depth; an unreadable text is returned as it came. */
        fun redactSecrets(serializedState: String): String {
            val root = try {
                JSONObject(serializedState)
            } catch (_: Exception) {
                return serializedState
            }
            strip(root)
            return root.toString()
        }

        private fun strip(value: Any?) {
            when (value) {
                is JSONObject -> {
                    SECRET_KEYS.forEach { value.remove(it) }
                    val keys = value.keys().asSequence().toList()
                    keys.forEach { strip(value.opt(it)) }
                }
                is org.json.JSONArray -> for (i in 0 until value.length()) strip(value.opt(i))
            }
        }
    }

    /** Forgets the stored copy (the app changes server: one server's robots are never shown as another's). */
    suspend fun clear() {
        edit { prefs ->
            prefs.remove(KEY_LAST_STATE)
            prefs.remove(KEY_SAVED_AT)
            prefs.remove(KEY_SERVER)
        }
    }

    // DataStore runs a change in the context of its caller and one change at a time: made from the main thread, one that is not run (a screen that is
    // going away) would hold back every later one.
    private suspend fun edit(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        withContext(Dispatchers.IO) { context.cacheDataStore.edit { change(it) } }
    }

    /** Loads the last known state from disk. */
    suspend fun loadState(): JSONObject? {
        val prefs = context.cacheDataStore.data.first()
        val jsonStr = prefs[KEY_LAST_STATE] ?: return null
        return try {
            JSONObject(jsonStr)
        } catch (e: Exception) {
            null
        }
    }

    /** The server the cached state came from, or null when the copy does not say. */
    suspend fun loadServerId(): String? = context.cacheDataStore.data.first()[KEY_SERVER]?.takeIf { it.isNotEmpty() }

    /** When the cached state was written (epoch milliseconds), or null if unknown. */
    suspend fun loadSavedAtMs(): Long? = context.cacheDataStore.data.first()[KEY_SAVED_AT]
}
