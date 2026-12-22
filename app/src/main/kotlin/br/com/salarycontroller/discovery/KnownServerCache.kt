package br.com.salarycontroller.discovery

import android.content.Context
import br.com.salarycontroller.updates.ServerAddress

data class RememberedServer(
    @JvmField val baseUrl: String,
    @JvmField val serverId: String?
)

/**
 * Persists the last discovered local server base URL and (when known) its server ID so
 * update checks, pairing, and sync can try the remembered address before subnet discovery.
 */
class KnownServerCache(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun get(): RememberedServer? {
        ensureMigrated()
        val rawUrl = preferences.getString(KEY_BASE_URL, null) ?: return null
        val normalized = normalizeLocalUrl(rawUrl) ?: return null
        return RememberedServer(normalized, readServerId())
    }

    fun getUrl(): String? = get()?.baseUrl

    fun getServerId(): String? = get()?.serverId

    fun save(baseUrl: String, serverId: String? = null) {
        val normalized = ServerAddress.normalizeAndValidate(baseUrl)
        ensureMigrated()
        preferences.edit().apply {
            putString(KEY_BASE_URL, normalized)
            val id = serverId?.trim()
            if (!id.isNullOrEmpty()) putString(KEY_SERVER_ID, id) else remove(KEY_SERVER_ID)
            putBoolean(KEY_MIGRATED, true)
        }.apply()
    }

    fun save(server: DiscoveredServer) {
        save(server.baseUrl, server.serverId)
    }

    fun clear() {
        preferences.edit()
            .remove(KEY_BASE_URL)
            .remove(KEY_SERVER_ID)
            .putBoolean(KEY_MIGRATED, true)
            .apply()
    }

    private fun ensureMigrated() {
        if (preferences.getBoolean(KEY_MIGRATED, false)) return
        val legacy = appContext.getSharedPreferences(LEGACY_PREFERENCES_NAME, Context.MODE_PRIVATE)
        val legacyUrl = legacy.getString(LEGACY_KEY_CACHED_URL, null)?.let(::normalizeLocalUrl)
        val legacyId = legacy.getString(LEGACY_KEY_PAIRED_SERVER_ID, null)?.trim()?.takeIf { it.isNotEmpty() }
        preferences.edit().apply {
            if (legacyUrl != null) {
                putString(KEY_BASE_URL, legacyUrl)
                if (legacyId != null) putString(KEY_SERVER_ID, legacyId)
            }
            putBoolean(KEY_MIGRATED, true)
        }.apply()
    }

    private fun readServerId(): String? =
        preferences.getString(KEY_SERVER_ID, null)?.trim()?.takeIf { it.isNotEmpty() }

    private fun normalizeLocalUrl(raw: String): String? =
        try {
            ServerAddress.normalizeAndValidate(raw)
        } catch (e: IllegalArgumentException) {
            null
        }

    companion object {
        const val PREFERENCES_NAME = "app_server_cache"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_SERVER_ID = "server_id"
        private const val KEY_MIGRATED = "legacy_migrated"
        private const val LEGACY_PREFERENCES_NAME = "app_sync"
        private const val LEGACY_KEY_CACHED_URL = "cached_server_url"
        private const val LEGACY_KEY_PAIRED_SERVER_ID = "paired_server_id"
    }
}
