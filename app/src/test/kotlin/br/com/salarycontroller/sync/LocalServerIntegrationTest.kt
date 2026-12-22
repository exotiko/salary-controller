package br.com.salarycontroller.sync

import android.app.Application
import android.content.Context
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.discovery.DiscoveredServer
import br.com.salarycontroller.discovery.HttpDiscoveryProbe
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.ServerDiscovery
import br.com.salarycontroller.receipts.ReceiptStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files

/**
 * Exercises the real Android sync client/coordinator against the real Python LAN
 * server process, including reference bootstrap, second-phone join with receipt
 * transfer, and two-way convergence.
 */
@RunWith(RobolectricTestRunner::class)
class LocalServerIntegrationTest {
    private lateinit var context: Context
    private lateinit var serverScript: File
    private val processes = ArrayList<Process>()
    private val tempDirs = ArrayList<File>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        context.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        deleteDir(File(context.filesDir, "receipts"))
        serverScript = locateServerScript()
        assumeTrue("python is available", pythonAvailable())
    }

    @After
    fun tearDown() {
        processes.forEach { process ->
            try {
                process.destroy()
                if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
            } catch (ignored: Exception) {
            }
        }
        tempDirs.forEach { deleteDir(it) }
        try {
            context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
            context.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
            context.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        } catch (ignored: Exception) {
        }
    }

    private fun locateServerScript(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "update-server/server.py")
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        throw IllegalStateException("update-server/server.py not found from ${System.getProperty("user.dir")}")
    }

    private fun pythonAvailable(): Boolean {
        return try {
            val process = ProcessBuilder("python", "--version").redirectErrorStream(true).start()
            process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0
        } catch (e: Exception) {
            try {
                val process = ProcessBuilder("py", "-3", "--version").redirectErrorStream(true).start()
                process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0
            } catch (ignored: Exception) {
                false
            }
        }
    }

    private fun pythonCommand(vararg args: String): List<String> {
        val direct = try {
            val p = ProcessBuilder("python", "--version").redirectErrorStream(true).start()
            p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            p.exitValue() == 0
        } catch (e: Exception) {
            false
        }
        return if (direct) listOf("python") + args else listOf("py", "-3") + args
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private data class RunningServer(val process: Process, val port: Int, val pairingCode: String)

    private fun startServer(dataDir: File, apkFile: File): RunningServer {
        val port = freePort()
        val command = pythonCommand(
            "-u", serverScript.absolutePath,
            "--apk", apkFile.absolutePath,
            "--version-code", "1",
            "--version-name", "1.0",
            "--port", port.toString(),
            "--bind", "127.0.0.1",
            "--data-dir", dataDir.absolutePath
        )
        val builder = ProcessBuilder(command)
        builder.directory(serverScript.parentFile)
        builder.redirectErrorStream(true)
        val process = builder.start()
        processes.add(process)
        val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
        val codeRegex = Regex("Sync pairing code: (\\d+)")
        val deadline = System.currentTimeMillis() + 15_000
        var pairingCode: String? = null
        val output = StringBuilder()
        while (System.currentTimeMillis() < deadline) {
            if (reader.ready()) {
                val line = reader.readLine() ?: break
                output.appendLine(line)
                val match = codeRegex.find(line)
                if (match != null) {
                    pairingCode = match.groupValues[1]
                    break
                }
            } else {
                if (!process.isAlive) break
                Thread.sleep(25)
            }
        }
        // Keep draining stdout so the server process never blocks on its pipe.
        val drain = Thread {
            try {
                while (reader.readLine() != null) {
                    // discard
                }
            } catch (ignored: Exception) {
            }
        }
        drain.isDaemon = true
        drain.start()
        assertNotNull("Server did not print a pairing code. Output:\n$output", pairingCode)
        // Wait until the update endpoint is reachable.
        val url = URL("http://127.0.0.1:$port/latest.json")
        val httpDeadline = System.currentTimeMillis() + 10_000
        var reachable = false
        while (System.currentTimeMillis() < httpDeadline) {
            try {
                url.openConnection().getInputStream().use { reachable = true }
                break
            } catch (e: Exception) {
                if (!process.isAlive) break
                Thread.sleep(50)
            }
        }
        assertTrue("Server did not start. Output:\n$output", reachable)
        return RunningServer(process, port, pairingCode!!)
    }

    private fun stopServer(server: RunningServer) {
        server.process.destroy()
        if (!server.process.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) {
            server.process.destroyForcibly()
            server.process.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)
        }
        processes.remove(server.process)
    }

    private fun copyDir(source: File, destination: File) {
        if (!source.exists()) return
        if (source.isDirectory) {
            destination.mkdirs()
            source.listFiles()?.forEach { copyDir(it, File(destination, it.name)) }
        } else {
            destination.parentFile?.mkdirs()
            source.copyTo(destination, overwrite = true)
        }
    }

    private fun deleteDir(file: File?) {
        if (file == null || !file.exists()) return
        if (file.isDirectory) file.listFiles()?.forEach { deleteDir(it) }
        file.delete()
    }

    private fun discoverRealServer(port: Int): DiscoveredServer {
        val discovered = HttpDiscoveryProbe().probe("http://127.0.0.1:$port")
        assertNotNull("Server did not answer /discover", discovered)
        return discovered!!
    }

    private class FixedServerDiscovery : ServerDiscovery {
        @Volatile
        var servers: List<DiscoveredServer> = emptyList()

        override fun isOnWifi(): Boolean = true

        override fun findAll(): List<DiscoveredServer> = servers

        override fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer? =
            servers.firstOrNull {
                it.serverId == expectedServerId && it.baseUrl == cachedUrl?.trimEnd('/')
            }

        override fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer? {
            validateCached(cachedUrl, pinnedServerId)?.let { return it }
            return servers.firstOrNull { it.serverId == pinnedServerId }
        }
    }

    private fun savePhoneState(
        discovery: FixedServerDiscovery,
        dbBackup: File,
        receiptsBackup: File,
        settings: SyncSettings
    ): SyncState {
        val dbFile = context.getDatabasePath(SalaryDbHelper.DATABASE_NAME)
        listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm")).forEach { source ->
            val target = File(dbBackup.path + (if (source.name.endsWith("-wal")) "-wal" else if (source.name.endsWith("-shm")) "-shm" else ""))
            if (source.exists()) source.copyTo(target, overwrite = true)
        }
        deleteDir(receiptsBackup)
        copyDir(File(context.filesDir, "receipts"), receiptsBackup)
        return SyncState(
            serverId = settings.getPinnedServerId(),
            token = settings.getToken()!!,
            deviceId = settings.getDeviceId()!!,
            deviceLabel = settings.getDeviceLabel(),
            cachedUrl = KnownServerCache(context).getUrl()
        )
    }

    private fun restorePhoneState(
        discovery: FixedServerDiscovery,
        dbBackup: File,
        receiptsBackup: File,
        settings: SyncSettings,
        state: SyncState
    ) {
        val dbFile = context.getDatabasePath(SalaryDbHelper.DATABASE_NAME)
        listOf("", "-wal", "-shm").forEach { suffix ->
            val target = File(dbFile.path + suffix)
            if (target.exists()) target.delete()
        }
        dbFile.parentFile?.mkdirs()
        if (dbBackup.isFile) dbBackup.copyTo(dbFile, overwrite = true)
        File(dbBackup.path + "-wal").takeIf { it.isFile }?.copyTo(File(dbFile.path + "-wal"), overwrite = true)
        File(dbBackup.path + "-shm").takeIf { it.isFile }?.copyTo(File(dbFile.path + "-shm"), overwrite = true)
        deleteDir(File(context.filesDir, "receipts"))
        copyDir(receiptsBackup, File(context.filesDir, "receipts"))
        settings.clearAll()
        settings.savePairing(state.token, state.deviceId, state.deviceLabel, state.serverId)
        val cache = KnownServerCache(context)
        cache.clear()
        if (state.cachedUrl != null) cache.save(state.cachedUrl, state.serverId)
        assertTrue(discovery.servers.any { it.serverId == state.serverId })
    }

    private data class SyncState(
        val serverId: String?,
        val token: String,
        val deviceId: String,
        val deviceLabel: String,
        val cachedUrl: String?
    )

    @Test
    fun referenceBootstrapJoinReceiptTransferAndTwoWaySyncAgainstRealServer() {
        val tempRoot = Files.createTempDirectory("salary-sync-it").toFile()
        tempDirs.add(tempRoot)
        val dataDir = File(tempRoot, "data")
        val apkFile = File(tempRoot, "app.apk").apply { writeBytes("fake apk".toByteArray()) }
        val dbBackup = File(tempRoot, "phone-a.db")
        val receiptsBackup = File(tempRoot, "phone-a-receipts")
        val discovery = FixedServerDiscovery()

        val server1 = startServer(dataDir, apkFile)
        val discovered1 = discoverRealServer(server1.port)
        discovery.servers = listOf(discovered1)
        val settings = SyncSettings(context)
        var repository = SalaryRepository(context)
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val planner = InstallmentPlanner(
            CalendarEngine.fromJson(
                javaClass.classLoader.getResourceAsStream("manaus_2027.json")!!.use {
                    String(it.readAllBytes(), Charsets.UTF_8)
                }
            )
        )
        val plan = planner.planMonth(2027, 4, 10000L, 20000L, 1000L, employeeId)
        repository.syncPlannedInstallments(plan)
        repository.addAbsence(plan[0].id, "2027-04-06")
        val pdf = "%PDF-1.7\nintegration receipt".toByteArray()
        val receiptStore = ReceiptStore(context, repository)
        val receipt = receiptStore.importReceipt(plan[0].id, "integration.pdf", "application/pdf", ByteArrayInputStream(pdf))
        var manager = SyncManager(context, repository, settings, discovery)
        val pairingA = manager.pair(server1.pairingCode, "Phone A")
        assertFalse(pairingA.initialized)
        assertEquals(discovered1.serverId, settings.getPinnedServerId())
        assertEquals(discovered1.baseUrl, KnownServerCache(context).getUrl())
        manager.bootstrapAsReference()
        assertEquals(0, repository.countPendingOps())
        assertNotNull(repository.getSyncMeta("pull_cursor"))
        val phoneAState = savePhoneState(discovery, dbBackup, receiptsBackup, settings)
        repository.close()

        // Phone B joins the same canonical data after a server restart (same data dir => same server ID).
        stopServer(server1)
        val server2 = startServer(dataDir, apkFile)
        val discovered2 = discoverRealServer(server2.port)
        assertEquals(discovered1.serverId, discovered2.serverId)
        discovery.servers = listOf(discovered2)
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        deleteDir(File(context.filesDir, "receipts"))
        settings.clearAll()
        restorePhoneState(discovery, dbBackup, receiptsBackup, settings, phoneAState)
        repository = SalaryRepository(context)
        manager = SyncManager(context, repository, settings, discovery)
        val sharedCode = manager.requestPairingCode()
        assertTrue(sharedCode.code.matches(Regex("\\d{6}")))
        assertEquals(600, sharedCode.expiresInSeconds)
        repository.close()

        // Phone B pairs using the code shown by paired Phone A.
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        deleteDir(File(context.filesDir, "receipts"))
        settings.clearAll()
        KnownServerCache(context).clear()
        repository = SalaryRepository(context)
        val localEmployee = repository.getActiveEmployeeId()
        repository.saveProfile("Local", 1, 2, 3, 9, 0)
        val pairingB = SyncManager(context, repository, settings, discovery)
            .pair(sharedCode.code, "Phone B")
        assertTrue(pairingB.initialized)
        assertEquals(discovered2.serverId, settings.getPinnedServerId())
        manager = SyncManager(context, repository, settings, discovery)
        manager.joinFromServer()
        assertEquals(1, repository.listEmployees().size)
        val joinedProfile = repository.getProfile()
        assertEquals("Ana", joinedProfile.personName)
        val joinedInstallment = repository.listInstallments().single { it.sequence == 1 }
        assertEquals(listOf("2027-04-06"), repository.listAbsenceDates(joinedInstallment.id))
        val joinedReceipt = repository.getReceipt(receipt.id)
        assertNotNull(joinedReceipt)
        assertEquals("LOCAL", joinedReceipt!!.blobState)
        assertEquals(ReceiptStore.sha256Hex(pdf), joinedReceipt.contentSha256)
        assertTrue(File(context.filesDir, "receipts/${joinedReceipt.relativePath}").isFile)
        assertTrue(repository.getEmployee(localEmployee) == null)

        // Phone B edits offline and syncs.
        repository.saveProfile("Bia", 10000L, 20000L, 1000L, 9, 0)
        repository.markReceived(joinedInstallment.id, 9550L, "2027-04-15")
        val summaryB = manager.syncNow()
        assertEquals(0, summaryB.conflicts)
        assertEquals(0, repository.countPendingOps())
        val phoneBName = repository.getProfile().personName
        repository.close()

        // Restore Phone A local data and sync: it must reconnect by pinned server ID and pull Phone B's changes.
        restorePhoneState(discovery, dbBackup, receiptsBackup, settings, phoneAState)
        repository = SalaryRepository(context)
        manager = SyncManager(context, repository, settings, discovery)
        assertEquals("Ana", repository.getProfile().personName)
        val summaryA = manager.syncNow()
        assertEquals(0, summaryA.conflicts)
        assertEquals(phoneBName, repository.getProfile().personName)
        val pulledInstallment = repository.getInstallment(joinedInstallment.id)!!
        assertEquals("RECEIVED", pulledInstallment.status)
        assertEquals(9550L, pulledInstallment.actualCents)
        assertEquals("2027-04-15", pulledInstallment.receivedDate)
        repository.close()

        // Existing update endpoints remain available alongside discovery and sync endpoints.
        val latest = URL("http://127.0.0.1:${server2.port}/latest.json").readText()
        assertEquals("1.0", org.json.JSONObject(latest).getString("versionName"))
        stopServer(server2)
    }
}
