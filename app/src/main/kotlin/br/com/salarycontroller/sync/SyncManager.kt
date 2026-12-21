package br.com.salarycontroller.sync

import android.content.Context
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.discovery.DiscoveredServer
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.LocalServerDiscovery
import br.com.salarycontroller.discovery.ServerDiscovery
import br.com.salarycontroller.notifications.ReminderScheduler
import br.com.salarycontroller.receipts.ReceiptStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDateTime

data class SyncSummary(
    @JvmField val pushed: Int,
    @JvmField val pending: Int,
    @JvmField val conflicts: Int,
    @JvmField val receiptErrors: List<String>
)

class SyncManager(
    context: Context,
    private val repository: SalaryRepository,
    private val settings: SyncSettings = SyncSettings(context),
    private val discovery: ServerDiscovery = LocalServerDiscovery(context),
    private val cache: KnownServerCache = KnownServerCache(context),
    private val clientFactory: (String) -> SyncApi = { SyncClient(it) }
) {
    private val appContext = context.applicationContext
    private val receiptsDir = File(appContext.filesDir, "receipts")

    private fun requireToken(): String =
        settings.getToken()?.takeIf { it.isNotBlank() && settings.isPaired() }
            ?: throw IllegalStateException("Pareie este celular com o servidor primeiro.")

    fun pair(code: String, deviceLabel: String): PairingResponse {
        val normalizedCode = code.trim()
        if (normalizedCode.isEmpty()) throw IllegalArgumentException("Informe o código de pareamento.")
        if (!discovery.isOnWifi()) throw IOException("Conecte-se à Wi-Fi do servidor para parear.")
        val label = deviceLabel.trim().ifBlank { "Celular" }
        val triedUrls = HashSet<String>()
        var lastError: Exception? = null
        var identityError: Exception? = null

        val remembered = cache.get()
        if (remembered != null) {
            triedUrls.add(remembered.baseUrl)
            try {
                val response = clientFactory(remembered.baseUrl).pair(normalizedCode, label)
                val responseServerId = response.serverId.trim()
                val expectedId = remembered.serverId?.trim()?.takeIf { it.isNotEmpty() }
                if (responseServerId.isNotEmpty() &&
                    (expectedId == null || expectedId == responseServerId)
                ) {
                    settings.savePairing(response.token, response.deviceId, label, responseServerId)
                    cache.save(DiscoveredServer(remembered.baseUrl, responseServerId))
                    return response
                }
                identityError = IOException("O servidor respondeu com uma identidade diferente da descoberta.")
            } catch (e: Exception) {
                lastError = e
            }
        }

        val servers = discovery.findAll().filter { it.baseUrl !in triedUrls }
        if (servers.isEmpty()) {
            throw lastError ?: identityError ?: IOException("Nenhum servidor local encontrado nesta Wi-Fi.")
        }
        for (server in servers) {
            val response = try {
                clientFactory(server.baseUrl).pair(normalizedCode, label)
            } catch (e: Exception) {
                lastError = e
                continue
            }
            if (response.serverId.isBlank() || response.serverId != server.serverId) {
                identityError = IOException("O servidor respondeu com uma identidade diferente da descoberta.")
                continue
            }
            settings.savePairing(response.token, response.deviceId, label, response.serverId)
            cache.save(server)
            return response
        }
        throw lastError ?: identityError ?: IOException("Não foi possível parear com o servidor local.")
    }

    fun cancelPairing() {
        settings.clearPairing()
    }

    fun forgetServer() {
        settings.clearPairing()
        cache.clear()
        settings.setLastSyncAt(null)
        settings.setLastSyncError(null)
    }

    private fun resolvePinnedServer(): DiscoveredServer {
        val pinnedId = settings.getPinnedServerId()
            ?: throw IOException("Servidor pareado não encontrado nesta Wi-Fi.")
        if (!discovery.isOnWifi()) throw IOException("Conecte-se à Wi-Fi do servidor para sincronizar.")
        val remembered = cache.get()
        if (remembered != null && (remembered.serverId == null || remembered.serverId == pinnedId)) {
            discovery.validateCached(remembered.baseUrl, pinnedId)?.let { server ->
                cache.save(server.baseUrl, pinnedId)
                return server
            }
        }
        val server = discovery.findPinned(pinnedId, null)
            ?: throw IOException("Servidor pareado não encontrado nesta Wi-Fi.")
        cache.save(server.baseUrl, pinnedId)
        return server
    }

    private fun resolvePairedServer(): DiscoveredServer {
        if (settings.getPinnedServerId() != null) return resolvePinnedServer()
        // Older paired installs have a token but no pinned server ID yet: bind the
        // server that accepts an authenticated read-only request.
        if (!discovery.isOnWifi()) throw IOException("Conecte-se à Wi-Fi do servidor para sincronizar.")
        val token = requireToken()
        val cursor = repository.getSyncMeta("pull_cursor")?.toLongOrNull() ?: 0L
        val servers = discovery.findAll()
        if (servers.isEmpty()) throw IOException("Nenhum servidor local encontrado nesta Wi-Fi.")
        var lastError: Exception? = null
        for (server in servers) {
            try {
                clientFactory(server.baseUrl).pull(token, cursor)
            } catch (e: Exception) {
                lastError = e
                continue
            }
            settings.savePinnedServer(server.serverId)
            cache.save(server)
            return server
        }
        throw lastError ?: IOException("Servidor pareado não encontrado nesta Wi-Fi.")
    }

    fun requestPairingCode(): PairingCodeResponse {
        if (!settings.isPaired()) throw IllegalStateException("Pareie este celular com o servidor primeiro.")
        val token = requireToken()
        val server = resolvePairedServer()
        return clientFactory(server.baseUrl).requestPairingCode(token)
    }

    fun bootstrapAsReference() {
        val token = requireToken()
        val server = resolvePairedServer()
        val client = clientFactory(server.baseUrl)
        val snapshot = repository.exportSnapshotJson()
        val uploadedHashes = HashSet<String>()
        val receipts = snapshot.optJSONArray("receipts") ?: JSONArray()
        for (i in 0 until receipts.length()) {
            val row = receipts.getJSONObject(i)
            val id = row.getString("id")
            val record = repository.getReceipt(id)
                ?: throw IOException("Comprovante não encontrado no banco: $id")
            val file = File(receiptsDir, record.relativePath)
            if (!file.isFile) throw IOException("Arquivo de comprovante ausente: ${record.displayName}")
            val hash = record.contentSha256.ifBlank { ReceiptStore.sha256Hex(file) }
            if (record.contentSha256.isBlank()) repository.updateReceiptHash(id, hash)
            row.put("content_sha256", hash)
            if (uploadedHashes.add(hash)) {
                client.uploadReceipt(token, hash, record.mimeType, file)
            }
        }
        val bootstrapResponse = client.bootstrap(token, snapshot)
        val latest = bootstrapResponse.optLong("latestRevision", 0)
        val pullResponse = client.pull(token, 0)
        repository.applyPulled(pullResponse)
        repository.resetSyncQueueAfterBootstrap()
        repository.setSyncMeta("pull_cursor", pullResponse.optLong("latestRevision", latest).toString())
        settings.setLastSyncAt(nowTimestamp())
        settings.setLastSyncError(null)
    }

    fun joinFromServer() {
        val token = requireToken()
        val server = resolvePairedServer()
        val client = clientFactory(server.baseUrl)
        val snapshot = client.pull(token, 0)
        if (!snapshot.optBoolean("initialized", false)) {
            throw IOException("O servidor ainda não possui dados compartilhados.")
        }
        val receipts = snapshot.optJSONArray("receipts") ?: JSONArray()
        val staging = File(appContext.cacheDir, "sync_join_staging")
        deleteRecursively(staging)
        if (!staging.mkdirs()) throw IOException("Não foi possível preparar a área temporária.")
        val stagedBySha = HashMap<String, File>()
        try {
            for (i in 0 until receipts.length()) {
                val row = receipts.getJSONObject(i)
                val sha = row.optString("content_sha256", "")
                val relative = row.optString("relative_path", "")
                if (sha.isBlank() || relative.isBlank()) continue
                val staged = stagedBySha.getOrPut(sha) {
                    val target = File(staging, sha)
                    if (!target.isFile) client.downloadReceipt(token, sha, target)
                    target
                }
                if (!staged.isFile) throw IOException("Falha ao baixar comprovante.")
            }

            val backup = File(appContext.cacheDir, "sync_join_backup_${System.nanoTime()}")
            var movedOldDir = false
            if (receiptsDir.exists()) {
                if (!receiptsDir.renameTo(backup)) {
                    deleteRecursively(backup)
                    copyDirectory(receiptsDir, backup)
                    deleteRecursively(receiptsDir)
                } else {
                    movedOldDir = true
                }
            }
            if (!receiptsDir.exists() && !receiptsDir.mkdirs()) {
                throw IOException("Não foi possível criar a pasta de comprovantes.")
            }
            try {
                for (i in 0 until receipts.length()) {
                    val row = receipts.getJSONObject(i)
                    val sha = row.optString("content_sha256", "")
                    val relative = row.optString("relative_path", "")
                    if (sha.isBlank() || relative.isBlank()) continue
                    val source = stagedBySha[sha] ?: throw IOException("Comprovante não baixado.")
                    val dest = File(receiptsDir, relative)
                    if (dest.parentFile == receiptsDir) {
                        source.copyTo(dest, overwrite = true)
                    }
                }
                repository.replaceWithSnapshot(snapshot)
                repository.setSyncMeta("pull_cursor", snapshot.optLong("latestRevision", 0).toString())
                repository.withoutChangeCapture {
                    ReminderScheduler(appContext, repository).restoreEnabledReminders()
                }
                deleteRecursively(backup)
            } catch (e: Exception) {
                deleteRecursively(receiptsDir)
                if (backup.exists()) {
                    if (!backup.renameTo(receiptsDir)) {
                        copyDirectory(backup, receiptsDir)
                        deleteRecursively(backup)
                    }
                }
                throw e
            }
            settings.setLastSyncAt(nowTimestamp())
            settings.setLastSyncError(null)
        } finally {
            deleteRecursively(staging)
        }
    }

    fun syncNow(): SyncSummary {
        if (!settings.isPaired()) throw IllegalStateException("Pareie este celular com o servidor primeiro.")
        val token = requireToken()
        return try {
            val server = resolvePairedServer()
            val client = clientFactory(server.baseUrl)
            uploadPendingReceipts(token, client)
            var pushed = 0
            while (true) {
                val ops = repository.listPushableOps()
                if (ops.isEmpty()) break
                val firstPerEntity = LinkedHashMap<String, SalaryRepository.PendingOp>()
                for (op in ops) {
                    firstPerEntity.putIfAbsent(op.entityType + "\u0000" + op.entityId, op)
                }
                val batch = firstPerEntity.values.toList()
                val opsJson = JSONArray()
                for (op in batch) opsJson.put(opToJson(op))
                val response = client.push(token, opsJson)
                val results = response.optJSONArray("results") ?: JSONArray()
                val byId = HashMap<String, JSONObject>()
                for (i in 0 until results.length()) {
                    val result = results.optJSONObject(i) ?: continue
                    byId[result.optString("op_id")] = result
                }
                var acceptedNow = 0
                for (op in batch) {
                    val result = byId[op.opId] ?: continue
                    when (result.optString("status")) {
                        "accepted" -> {
                            repository.markOpAccepted(op, result.optLong("revision", 0))
                            pushed++
                            acceptedNow++
                        }
                        "conflict" -> repository.markOpConflict(op, result.toString())
                        else -> repository.markOpConflict(op, rejectedAsConflict(result))
                    }
                }
                if (acceptedNow == 0) break
            }

            val cursor = repository.getSyncMeta("pull_cursor")?.toLongOrNull() ?: 0L
            val pullResponse = client.pull(token, cursor)
            repository.applyPulled(pullResponse)
            val receiptErrors = downloadMissingReceipts(token, client)
            repository.withoutChangeCapture {
                ReminderScheduler(appContext, repository).restoreEnabledReminders()
            }
            val summary = SyncSummary(
                pushed,
                repository.countPendingOps(),
                repository.countConflicts(),
                receiptErrors
            )
            settings.setLastSyncAt(nowTimestamp())
            if (receiptErrors.isEmpty()) {
                settings.setLastSyncError(null)
            } else {
                settings.setLastSyncError("Alguns comprovantes não foram baixados: ${receiptErrors.first()}")
            }
            summary
        } catch (e: Exception) {
            settings.setLastSyncError(e.message ?: "Falha na sincronização")
            throw e
        }
    }

    fun resolveConflictKeepLocal(op: SalaryRepository.PendingOp): Boolean =
        repository.resolveConflictKeepLocal(op)

    fun resolveConflictKeepRemote(op: SalaryRepository.PendingOp): Boolean {
        val ok = repository.resolveConflictKeepRemote(op)
        if (ok) {
            repository.withoutChangeCapture {
                ReminderScheduler(appContext, repository).restoreEnabledReminders()
            }
        }
        return ok
    }

    private fun uploadPendingReceipts(token: String, client: SyncApi) {
        val done = HashSet<String>()
        for (op in repository.listPushableOps()) {
            if (op.entityType != "receipt" || op.operation != "upsert") continue
            val id = op.entityId
            if (!done.add(id)) continue
            val record = repository.getReceipt(id) ?: continue
            val file = File(receiptsDir, record.relativePath)
            if (!file.isFile) throw IOException("Comprovante local ausente: ${record.displayName}")
            val hash = record.contentSha256.ifBlank { ReceiptStore.sha256Hex(file) }
            if (record.contentSha256.isBlank()) repository.updateReceiptHash(id, hash)
            // Ensure the pending operation carries the hash server-side validation needs.
            val expectedHash = op.payload.optString("content_sha256", "")
            if (expectedHash.isBlank()) {
                throw IOException("Comprovante sem hash de conteúdo; reimporte o comprovante.")
            }
            client.uploadReceipt(token, expectedHash, record.mimeType, file)
        }
    }

    private fun downloadMissingReceipts(token: String, client: SyncApi): List<String> {
        val errors = ArrayList<String>()
        for (record in repository.listAllReceiptRecords()) {
            val file = File(receiptsDir, record.relativePath)
            val validLocal = file.parentFile == receiptsDir && file.isFile &&
                (record.contentSha256.isBlank() || ReceiptStore.sha256Hex(file).equals(record.contentSha256, true))
            if (validLocal) {
                if (record.blobState != "LOCAL") repository.updateReceiptBlobState(record.id, "LOCAL")
                continue
            }
            if (record.contentSha256.isBlank()) {
                repository.updateReceiptBlobState(record.id, "MISSING")
                continue
            }
            repository.updateReceiptBlobState(record.id, "MISSING")
            try {
                receiptsDir.mkdirs()
                val temp = File(receiptsDir, record.relativePath + ".part")
                if (temp.exists()) temp.delete()
                client.downloadReceipt(token, record.contentSha256, temp)
                if (file.exists()) file.delete()
                if (!temp.renameTo(file)) {
                    temp.copyTo(file, overwrite = true)
                    temp.delete()
                }
                repository.updateReceiptBlobState(record.id, "LOCAL")
            } catch (e: Exception) {
                errors.add(record.displayName + ": " + (e.message ?: "falha"))
            }
        }
        return errors
    }

    private fun opToJson(op: SalaryRepository.PendingOp): JSONObject {
        val obj = JSONObject()
        obj.put("op_id", op.opId)
        obj.put("entity_type", op.entityType)
        obj.put("entity_id", op.entityId)
        obj.put("operation", op.operation)
        obj.put("base_revision", op.baseRevision)
        val keys = JSONArray()
        for (key in op.fieldKeys) keys.put(key)
        obj.put("field_keys", keys)
        obj.put("payload", op.payload)
        return obj
    }

    private fun rejectedAsConflict(result: JSONObject): String {
        val conflict = JSONObject()
        conflict.put("kind", "rule")
        conflict.put("message", result.optString("message", "Operação rejeitada pelo servidor."))
        conflict.put("server_revision", 0L)
        conflict.put("server_row", JSONObject.NULL)
        conflict.put("server_deleted", false)
        conflict.put("conflicting_fields", JSONArray())
        return JSONObject().put("conflict", conflict).toString()
    }

    private fun nowTimestamp(): String = LocalDateTime.now().toString()

    private fun deleteRecursively(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
        file.delete()
    }

    private fun copyDirectory(source: File, destination: File) {
        if (!source.exists()) return
        destination.mkdirs()
        source.listFiles()?.forEach { child ->
            val target = File(destination, child.name)
            if (child.isDirectory) copyDirectory(child, target) else child.copyTo(target, overwrite = true)
        }
    }
}
