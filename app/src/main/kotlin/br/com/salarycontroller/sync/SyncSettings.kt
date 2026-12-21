package br.com.salarycontroller.sync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class TrustedWifi(
    @JvmField val ssid: String,
    @JvmField val bssids: Set<String>
)

class SyncSettings(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun getPinnedServerId(): String? =
        preferences.getString(KEY_PAIRED_SERVER_ID, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun getCachedServerUrl(): String? =
        preferences.getString(KEY_CACHED_SERVER_URL, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun savePinnedServer(serverId: String, cachedUrl: String?) {
        preferences.edit().apply {
            putString(KEY_PAIRED_SERVER_ID, serverId.trim())
            if (cachedUrl != null) putString(KEY_CACHED_SERVER_URL, cachedUrl)
            else remove(KEY_CACHED_SERVER_URL)
        }.apply()
    }

    fun saveCachedServerUrl(cachedUrl: String?) {
        preferences.edit().apply {
            if (cachedUrl != null) putString(KEY_CACHED_SERVER_URL, cachedUrl)
            else remove(KEY_CACHED_SERVER_URL)
        }.apply()
    }

    fun isPaired(): Boolean =
        !preferences.getString(KEY_TOKEN, null).isNullOrBlank() &&
            !preferences.getString(KEY_DEVICE_ID, null).isNullOrBlank()

    fun getToken(): String? = preferences.getString(KEY_TOKEN, null)

    fun getDeviceId(): String? = preferences.getString(KEY_DEVICE_ID, null)

    fun getDeviceLabel(): String = preferences.getString(KEY_DEVICE_LABEL, null) ?: "Celular"

    fun savePairing(token: String, deviceId: String, deviceLabel: String, serverId: String? = null) {
        preferences.edit().apply {
            putString(KEY_TOKEN, token)
            putString(KEY_DEVICE_ID, deviceId)
            putString(KEY_DEVICE_LABEL, deviceLabel)
            if (serverId != null) putString(KEY_PAIRED_SERVER_ID, serverId.trim())
            else remove(KEY_PAIRED_SERVER_ID)
        }.apply()
    }

    fun clearPairing() {
        preferences.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_DEVICE_ID)
            .remove(KEY_PAIRED_SERVER_ID)
            .remove(KEY_CACHED_SERVER_URL)
            .apply()
    }

    fun getTrustedWifis(): List<TrustedWifi> {
        val raw = preferences.getString(KEY_TRUSTED_WIFI, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val result = ArrayList<TrustedWifi>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val ssid = normalizeSsid(obj.optString("ssid", "")) ?: continue
                val bssids = LinkedHashSet<String>()
                val list = obj.optJSONArray("bssids") ?: JSONArray()
                for (j in 0 until list.length()) {
                    normalizeBssid(list.optString(j, ""))?.let { bssids.add(it) }
                }
                if (bssids.isNotEmpty()) result.add(TrustedWifi(ssid, bssids))
            }
            result
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addTrustedWifi(rawSsid: String, rawBssid: String): TrustedWifi {
        val ssid = normalizeSsid(rawSsid) ?: throw IllegalArgumentException("Wi-Fi inválido.")
        val bssid = normalizeBssid(rawBssid) ?: throw IllegalArgumentException("BSSID inválido.")
        val current = getTrustedWifis().toMutableList()
        val existingIndex = current.indexOfFirst { it.ssid == ssid }
        if (existingIndex >= 0) {
            current[existingIndex] = TrustedWifi(ssid, current[existingIndex].bssids + bssid)
        } else {
            current.add(TrustedWifi(ssid, setOf(bssid)))
        }
        saveTrustedWifis(current)
        return current.first { it.ssid == ssid }
    }

    fun removeTrustedWifi(ssid: String?) {
        if (ssid == null) {
            saveTrustedWifis(emptyList())
            return
        }
        saveTrustedWifis(getTrustedWifis().filter { it.ssid != normalizeSsid(ssid) })
    }

    private fun saveTrustedWifis(entries: List<TrustedWifi>) {
        val arr = JSONArray()
        for (entry in entries) {
            val obj = JSONObject()
            obj.put("ssid", entry.ssid)
            obj.put("bssids", JSONArray(entry.bssids.toList()))
            arr.put(obj)
        }
        preferences.edit().putString(KEY_TRUSTED_WIFI, arr.toString()).apply()
    }

    fun isTrustedWifi(ssid: String?, bssid: String?): Boolean {
        val normalizedSsid = normalizeSsid(ssid) ?: return false
        val normalizedBssid = normalizeBssid(bssid) ?: return false
        return getTrustedWifis().any { it.ssid == normalizedSsid && normalizedBssid in it.bssids }
    }

    fun trustedWifiSummary(): String {
        val entries = getTrustedWifis()
        if (entries.isEmpty()) return ""
        return entries.joinToString("; ") { entry ->
            "${entry.ssid} (${entry.bssids.joinToString(", ")})"
        }
    }

    fun getLastSyncAt(): String? = preferences.getString(KEY_LAST_SYNC_AT, null)

    fun setLastSyncAt(value: String?) {
        preferences.edit().apply {
            if (value == null) remove(KEY_LAST_SYNC_AT) else putString(KEY_LAST_SYNC_AT, value)
        }.apply()
    }

    fun getLastSyncError(): String? = preferences.getString(KEY_LAST_SYNC_ERROR, null)

    fun setLastSyncError(value: String?) {
        preferences.edit().apply {
            if (value == null) remove(KEY_LAST_SYNC_ERROR) else putString(KEY_LAST_SYNC_ERROR, value)
        }.apply()
    }

    fun clearAll() {
        preferences.edit().clear().apply()
    }

    companion object {
        const val PREFERENCES_NAME = "app_sync"
        private const val KEY_TOKEN = "device_token"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_LABEL = "device_label"
        private const val KEY_TRUSTED_WIFI = "trusted_wifi"
        private const val KEY_PAIRED_SERVER_ID = "paired_server_id"
        private const val KEY_CACHED_SERVER_URL = "cached_server_url"
        private const val KEY_LAST_SYNC_AT = "last_sync_at"
        private const val KEY_LAST_SYNC_ERROR = "last_sync_error"
        private val MAC_REGEX = Regex("^([0-9a-f]{2}:){5}[0-9a-f]{2}$")

        @JvmStatic
        fun normalizeSsid(raw: String?): String? {
            if (raw == null) return null
            var value = raw.trim()
            if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length - 1)
            }
            if (value.isEmpty()) return null
            val lower = value.lowercase(Locale.ROOT)
            if (lower == "<unknown ssid>" || lower == "unknown" || value == "0x") return null
            return value
        }

        @JvmStatic
        fun normalizeBssid(raw: String?): String? {
            if (raw == null) return null
            val value = raw.trim().lowercase(Locale.ROOT)
            if (value.isEmpty() || value == "02:00:00:00:00:00" || value == "00:00:00:00:00:00") return null
            if (!MAC_REGEX.matches(value)) return null
            return value
        }
    }
}
