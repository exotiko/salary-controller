package br.com.salarycontroller.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build

data class WifiIdentity(
    @JvmField val ssid: String,
    @JvmField val bssid: String
)

sealed class WifiCheckResult {
    data class Trusted(val identity: WifiIdentity) : WifiCheckResult()
    data class Untrusted(val identity: WifiIdentity?) : WifiCheckResult()
    object NotWifi : WifiCheckResult()
    object PermissionRequired : WifiCheckResult()
    object PermissionDenied : WifiCheckResult()
    object LocationDisabled : WifiCheckResult()
    object Redacted : WifiCheckResult()
}

class TrustedWifiManager(context: Context) {
    private val appContext = context.applicationContext

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES, Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun missingPermissions(): List<String> =
        requiredPermissions().filter {
            appContext.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }

    fun hasRequiredPermission(): Boolean = missingPermissions().isEmpty()

    fun isLocationEnabled(): Boolean {
        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 28) manager.isLocationEnabled
            else manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (e: Exception) {
            false
        }
    }

    fun isWifiConnected(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    @Suppress("DEPRECATION")
    fun currentIdentity(): WifiIdentity? {
        val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        val info = wm.connectionInfo ?: return null
        val ssid = SyncSettings.normalizeSsid(info.ssid) ?: return null
        val bssid = SyncSettings.normalizeBssid(info.bssid) ?: return null
        return WifiIdentity(ssid, bssid)
    }

    fun checkCurrentNetwork(settings: SyncSettings, permissionOverride: Boolean? = null): WifiCheckResult {
        if (!isWifiConnected()) return WifiCheckResult.NotWifi
        val permissionOk = permissionOverride ?: hasRequiredPermission()
        if (!permissionOk) return WifiCheckResult.PermissionRequired
        if (!isLocationEnabled()) return WifiCheckResult.LocationDisabled
        val identity = currentIdentity() ?: return WifiCheckResult.Redacted
        return if (settings.isTrustedWifi(identity.ssid, identity.bssid)) {
            WifiCheckResult.Trusted(identity)
        } else {
            WifiCheckResult.Untrusted(identity)
        }
    }

    fun isOnTrustedWifi(settings: SyncSettings): Boolean =
        checkCurrentNetwork(settings) is WifiCheckResult.Trusted

    fun captureCurrentWifi(settings: SyncSettings): TrustedWifi {
        if (!isWifiConnected()) throw IllegalStateException("Conecte-se à Wi-Fi da casa primeiro.")
        if (!hasRequiredPermission()) throw SecurityException("Permita o acesso à Wi-Fi/localização para identificar a rede.")
        if (!isLocationEnabled()) throw IllegalStateException("Ative a Localização do sistema para identificar a Wi-Fi.")
        val identity = currentIdentity()
            ?: throw IllegalStateException("Não foi possível ler o nome ou o MAC desta Wi-Fi. Verifique a permissão e a Localização.")
        return settings.addTrustedWifi(identity.ssid, identity.bssid)
    }

    companion object {
        @JvmStatic
        fun classify(
            ssid: String?,
            bssid: String?,
            settings: SyncSettings,
            permissionOk: Boolean,
            locationOk: Boolean,
            wifiConnected: Boolean
        ): WifiCheckResult {
            if (!wifiConnected) return WifiCheckResult.NotWifi
            if (!permissionOk) return WifiCheckResult.PermissionRequired
            if (!locationOk) return WifiCheckResult.LocationDisabled
            val normalizedSsid = SyncSettings.normalizeSsid(ssid)
            val normalizedBssid = SyncSettings.normalizeBssid(bssid)
            if (normalizedSsid == null || normalizedBssid == null) return WifiCheckResult.Redacted
            val identity = WifiIdentity(normalizedSsid, normalizedBssid)
            return if (settings.isTrustedWifi(normalizedSsid, normalizedBssid)) {
                WifiCheckResult.Trusted(identity)
            } else {
                WifiCheckResult.Untrusted(identity)
            }
        }
    }
}
