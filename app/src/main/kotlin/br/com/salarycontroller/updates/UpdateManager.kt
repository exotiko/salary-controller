package br.com.salarycontroller.updates

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/** Network operations for the manual local update flow. */
interface UpdateOperations : AutoCloseable {
    fun checkForUpdate(baseUrl: String, callback: (Result<UpdateManifest>) -> Unit)

    fun downloadUpdate(
        baseUrl: String,
        manifest: UpdateManifest,
        currentVersionCode: Long,
        onProgress: (Long, Long?) -> Unit,
        callback: (Result<File>) -> Unit
    )

    override fun close() {}
}

/** Runs manual update network/download work off the UI thread. */
class UpdateManager(
    context: Context,
    private val client: UpdateClient = UpdateClient(),
    private val executor: ExecutorService = Executors.newSingleThreadExecutor(),
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) : UpdateOperations {
    private val context: Context = context.applicationContext
    private val busy = AtomicBoolean(false)

    override fun checkForUpdate(
        baseUrl: String,
        callback: (Result<UpdateManifest>) -> Unit
    ) {
        runTask(callback) {
            client.fetchManifest(baseUrl)
        }
    }

    override fun downloadUpdate(
        baseUrl: String,
        manifest: UpdateManifest,
        currentVersionCode: Long,
        onProgress: (Long, Long?) -> Unit,
        callback: (Result<File>) -> Unit
    ) {
        runTask(callback) {
            val destination = UpdateProvider.updateFile(context)
            val file = client.downloadApk(baseUrl, manifest, destination) { downloaded, total ->
                mainHandler.post { onProgress(downloaded, total) }
            }
            try {
                UpdateVerifier.verifyApk(file, manifest, currentVersionCode) { apk ->
                    UpdateVerifier.inspectArchive(context, apk)
                }
                file
            } catch (e: Exception) {
                if (file.exists()) file.delete()
                throw e
            }
        }
    }

    private fun <T> runTask(
        callback: (Result<T>) -> Unit,
        task: () -> T
    ) {
        if (!busy.compareAndSet(false, true)) return
        try {
            executor.execute {
                val result = runCatching(task)
                busy.set(false)
                mainHandler.post { callback(result) }
            }
        } catch (e: RejectedExecutionException) {
            busy.set(false)
            mainHandler.post { callback(Result.failure(e)) }
        }
    }

    override fun close() {
        executor.shutdownNow()
    }
}
