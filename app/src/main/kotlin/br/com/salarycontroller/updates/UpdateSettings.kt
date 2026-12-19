package br.com.salarycontroller.updates

import android.content.Context

/** Stores the manually configured local update server outside the salary database. */
class UpdateSettings(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun getServerUrl(): String =
        preferences.getString(KEY_SERVER_URL, null) ?: DEFAULT_SERVER_URL

    fun saveServerUrl(raw: String): String {
        val normalized = ServerAddress.normalizeAndValidate(raw)
        preferences.edit().putString(KEY_SERVER_URL, normalized).apply()
        return normalized
    }

    fun clearServerUrl() {
        preferences.edit().remove(KEY_SERVER_URL).apply()
    }

    companion object {
        const val PREFERENCES_NAME = "app_updates"
        const val KEY_SERVER_URL = "server_url"
        const val DEFAULT_SERVER_URL = "http://192.168.15.3:8080"
    }
}
