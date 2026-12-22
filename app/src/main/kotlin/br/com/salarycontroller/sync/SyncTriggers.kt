package br.com.salarycontroller.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.LocalServerDiscovery
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object AutoSyncPolicy {
    @JvmStatic
    fun shouldAttempt(
        paired: Boolean,
        checkResult: WifiCheckResult,
        busy: Boolean
    ): Boolean = paired && !busy && checkResult is WifiCheckResult.Trusted
}

object BackgroundSyncGate {
    /** Re-verifies trusted Wi-Fi before running background work; returns whether sync ran. */
    @JvmStatic
    fun run(checkResult: WifiCheckResult, syncAction: () -> Unit): Boolean {
        if (!AutoSyncPolicy.shouldAttempt(paired = true, checkResult = checkResult, busy = false)) {
            return false
        }
        syncAction()
        return true
    }
}

class SyncTriggerManager(
    context: Context,
    private val settings: SyncSettings,
    private val wifiManager: TrustedWifiManager,
    private val onTrustedWifi: () -> Unit
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val lastTriggerAt = AtomicLong(0)
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            maybeTrigger()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) maybeTrigger()
        }
    }

    fun start() {
        if (registered) return
        try {
            connectivity?.registerDefaultNetworkCallback(callback)
            registered = true
        } catch (e: Exception) {
            registered = false
        }
        maybeTrigger()
    }

    private fun maybeTrigger() {
        if (!settings.isPaired()) return
        val result = wifiManager.checkCurrentNetwork(settings)
        if (!AutoSyncPolicy.shouldAttempt(true, result, false)) return
        val now = System.currentTimeMillis()
        val previous = lastTriggerAt.get()
        if (now - previous < DEBOUNCE_MS) return
        if (!lastTriggerAt.compareAndSet(previous, now)) return
        onTrustedWifi()
    }

    override fun close() {
        if (!registered) return
        try {
            connectivity?.unregisterNetworkCallback(callback)
        } catch (ignored: Exception) {
        }
        registered = false
    }

    companion object {
        const val DEBOUNCE_MS = 3_000L
    }
}

object SyncBackgroundScheduler {
    const val WORK_NAME = "salary-controller-trusted-wifi-sync"
    const val PERIODIC_WORK_NAME = "salary-controller-periodic-sync"
    const val PERIOD_MINUTES = 15L

    @JvmStatic
    fun scheduleOneShot(context: Context) {
        if (!SyncSettings(context).isPaired()) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    @JvmStatic
    fun ensurePeriodic(context: Context) {
        if (!SyncSettings(context).isPaired()) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {
    override fun doWork(): Result {
        val context = applicationContext
        val settings = SyncSettings(context)
        if (!settings.isPaired()) return Result.success()
        val wifi = TrustedWifiManager(context)
        BackgroundSyncGate.run(wifi.checkCurrentNetwork(settings)) {
            val repository = SalaryRepository(context)
            try {
                val discovery = LocalServerDiscovery(context)
                SyncManager(context, repository, settings, discovery, KnownServerCache(context)).syncNow()
            } catch (e: Exception) {
                // Failure is stored in sync settings; wait for the next explicit or scheduled attempt.
            } finally {
                repository.close()
            }
        }
        return Result.success()
    }
}
