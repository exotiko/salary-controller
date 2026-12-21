package br.com.salarycontroller.sync

import android.content.Context
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.discovery.DiscoveredServer
import br.com.salarycontroller.discovery.KnownServerCache
import br.com.salarycontroller.discovery.ServerDiscovery
import br.com.salarycontroller.receipts.ReceiptStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class SyncManagerTest {
    private lateinit var context: Context
    private lateinit var repository: SalaryRepository
    private lateinit var settings: SyncSettings
    private lateinit var planner: InstallmentPlanner
    private lateinit var fake: FakeSyncApi
    private lateinit var discovery: FakeDiscovery
    private lateinit var cache: KnownServerCache
    private lateinit var manager: SyncManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        context.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        File(context.filesDir, "receipts").listFiles()?.forEach { it.delete() }
        repository = SalaryRepository(context)
        settings = SyncSettings(context)
        fake = FakeSyncApi()
        discovery = FakeDiscovery()
        cache = KnownServerCache(context)
        manager = SyncManager(context, repository, settings, discovery, cache) { fake }
        val json = javaClass.classLoader.getResourceAsStream("manaus_2027.json")!!.use { input ->
            String(input.readAllBytes(), Charsets.UTF_8)
        }
        planner = InstallmentPlanner(CalendarEngine.fromJson(json))
    }

    @After
    fun tearDown() {
        repository.close()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        context.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(SyncSettings.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(KnownServerCache.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        File(context.filesDir, "receipts").listFiles()?.forEach { it.delete() }
    }

    private fun snapshotResponseFrom(snapshot: JSONObject, latest: Long): JSONObject {
        val root = JSONObject(snapshot.toString())
        root.put("initialized", true)
        root.put("latestRevision", latest)
        return root
    }

    @Test
    fun pairAndBootstrapReferencePhoneUploadsSnapshotReceiptsAndClearsOutbox() {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 4, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        val store = ReceiptStore(context, repository)
        val pdf = "%PDF-1.7\nreference".toByteArray()
        store.importReceipt(plan.id, "ref.pdf", "application/pdf", ByteArrayInputStream(pdf))
        assertFalse(repository.listPendingOps().isEmpty())

        fake.pairResponse = PairingResponse("tok-1", "dev-1", false, "server-1")
        fake.bootstrapHandler = { token, snapshot ->
            assertEquals("tok-1", token)
            fake.bootstrapSnapshot = snapshot
            JSONObject().put("initialized", true).put("latestRevision", 4)
        }
        fake.pullHandler = { token, since ->
            assertEquals(0L, since)
            snapshotResponseFrom(fake.bootstrapSnapshot!!, 4)
        }
        val pairing = manager.pair("123456", "Celular A")
        assertFalse(pairing.initialized)
        assertTrue(settings.isPaired())
        assertEquals("tok-1", settings.getToken())
        assertEquals("dev-1", settings.getDeviceId())
        assertEquals("server-1", settings.getPinnedServerId())
        assertEquals("http://192.168.0.10:8080", cache.getUrl())
        assertEquals("server-1", cache.getServerId())

        manager.bootstrapAsReference()
        assertTrue(fake.bootstrapCalled)
        assertTrue(fake.uploadedReceipts.containsKey(ReceiptStore.sha256Hex(pdf)))
        assertTrue(repository.listPendingOps().isEmpty())
        assertEquals("4", repository.getSyncMeta("pull_cursor"))
        assertNotNull(settings.getLastSyncAt())
        assertNull(settings.getLastSyncError())
    }

    @Test
    fun joinDownloadsReceiptsReplacesLocalDataAndFailurePreservesLocalData() {
        repository.saveProfile("Local", 10000L, 20000L, 1000L, 9, 0)
        val localEmployee = repository.getActiveEmployeeId()
        val localPlan = planner.planMonth(2027, 4, 10000L, 20000L, 1000L, localEmployee)[0]
        repository.syncPlannedInstallments(listOf(localPlan))
        val oldReceipt = ReceiptStore(context, repository)
            .importReceipt(localPlan.id, "old.pdf", "application/pdf", ByteArrayInputStream("%PDF-1.7\nold".toByteArray()))
        val oldFile = File(context.filesDir, "receipts/${oldReceipt.relativePath}")
        assertTrue(oldFile.isFile)
        settings.savePairing("tok", "dev", "Celular B", "server-1")

        val remoteId = "11111111-1111-1111-1111-111111111111"
        val remoteInstallmentId = "profile-$remoteId-2027-04-1"
        val remotePdf = "%PDF-1.7\nremote".toByteArray()
        val remoteHash = ReceiptStore.sha256Hex(remotePdf)
        val employeeRow = JSONObject()
            .put("id", remoteId).put("person_name", "Remoto")
            .put("first_expected_cents", 50000).put("second_expected_cents", 60000)
            .put("transport_daily_cents", 1000).put("reminder_hour", 8).put("reminder_minute", 30)
            .put("calendar_dataset_id", "manaus-2027").put("calendar_version", 1)
            .put("work_mode", "MONTHLY").put("daily_rate_cents", 0)
            .put("created_at", "2026-01-01").put("updated_at", "2026-01-01").put("revision", 1)
        val installmentRow = JSONObject()
            .put("id", remoteInstallmentId).put("employee_id", remoteId)
            .put("year", 2027).put("month", 4).put("sequence", 1)
            .put("nominal_date", "2027-04-15").put("due_date", "2027-04-15")
            .put("expected_cents", 50000).put("status", "UNPAID")
            .put("actual_cents", JSONObject.NULL).put("received_date", JSONObject.NULL)
            .put("calendar_dataset_id", "manaus-2027").put("calendar_version", 1)
            .put("transport_week_start", "2027-04-01").put("transport_week_business_days", 11)
            .put("transport_daily_cents", 1000)
            .put("created_at", "2026-01-01").put("updated_at", "2026-01-01").put("revision", 1)
        val receiptRow = JSONObject()
            .put("id", "remote-receipt").put("installment_id", remoteInstallmentId)
            .put("daily_payment_id", JSONObject.NULL).put("display_name", "remote.pdf")
            .put("mime_type", "application/pdf").put("relative_path", "remote.pdf")
            .put("size_bytes", remotePdf.size).put("content_sha256", remoteHash)
            .put("created_at", "2026-01-01").put("revision", 2)
        val snapshot = JSONObject()
            .put("initialized", true).put("latestRevision", 7)
            .put("employees", JSONArray().put(employeeRow))
            .put("installments", JSONArray().put(installmentRow)).put("absences", JSONArray())
            .put("dailyWorkDays", JSONArray()).put("dailyPayments", JSONArray())
            .put("receipts", JSONArray().put(receiptRow)).put("reminders", JSONArray())
            .put("tombstones", JSONArray())
        fake.pullHandler = { _, _ -> snapshot }
        fake.downloadReceiptHandler = { sha, dest ->
            dest.writeBytes(remotePdf)
            dest
        }
        manager.joinFromServer()
        val employees = repository.listEmployees()
        assertEquals(1, employees.size)
        assertEquals("Remoto", employees.single().personName)
        assertEquals(remoteId, employees.single().id)
        assertNull(repository.getEmployee(localEmployee))
        val receipt = repository.getReceipt("remote-receipt")!!
        assertEquals("LOCAL", receipt.blobState)
        assertTrue(File(context.filesDir, "receipts/remote.pdf").isFile)
        assertFalse(oldFile.exists())
        assertEquals("7", repository.getSyncMeta("pull_cursor"))
        assertTrue(repository.listPendingOps().isEmpty())

        // Failed join must leave existing local data and files untouched.
        repository.saveProfile("Depois", 0, 0, 0, 9, 0)
        val nameBefore = repository.listEmployees().single().personName
        val cursorBefore = repository.getSyncMeta("pull_cursor")
        fake.downloadReceiptHandler = { _, _ -> throw IOException("network down") }
        assertThrows(IOException::class.java) { manager.joinFromServer() }
        assertEquals(nameBefore, repository.listEmployees().single().personName)
        assertEquals(cursorBefore, repository.getSyncMeta("pull_cursor"))
        assertTrue(File(context.filesDir, "receipts/remote.pdf").isFile)
    }

    @Test
    fun retryAfterDroppedConnectionReusesSameOperationIdWithoutDuplicatingPayment() {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 10, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.resetSyncQueueAfterBootstrap()
        repository.markReceived(plan.id, 9500L, "2027-10-15")
        val opId = repository.listPushableOps().single().opId
        settings.savePairing("tok", "dev", "Celular A", "server-1")

        val applied = HashMap<String, JSONObject>()
        val pushCalls = ArrayList<List<String>>()
        lateinit var pendingOpsJson: JSONArray
        fake.pushHandler = { token, ops ->
            assertEquals("tok", token)
            val ids = ArrayList<String>()
            for (i in 0 until ops.length()) ids.add(ops.getJSONObject(i).getString("op_id"))
            pushCalls.add(ids)
            pendingOpsJson = ops
            if (pushCalls.size == 1) {
                // Simulate the server applying before the response is lost.
                for (i in 0 until ops.length()) {
                    val op = ops.getJSONObject(i)
                    applied[op.getString("op_id")] = JSONObject()
                        .put("op_id", op.getString("op_id"))
                        .put("status", "accepted")
                        .put("entity_type", op.getString("entity_type"))
                        .put("entity_id", op.getString("entity_id"))
                        .put("revision", 5)
                }
                throw IOException("conexão caiu")
            }
            val results = JSONArray()
            for (i in 0 until ops.length()) {
                val op = ops.getJSONObject(i)
                val id = op.getString("op_id")
                results.put(applied.getOrPut(id) {
                    JSONObject().put("op_id", id).put("status", "accepted")
                        .put("entity_type", op.getString("entity_type"))
                        .put("entity_id", op.getString("entity_id")).put("revision", 5)
                })
            }
            JSONObject().put("results", results)
        }
        fake.pullHandler = { _, _ ->
            JSONObject().put("initialized", true).put("latestRevision", 5)
        }

        assertThrows(IOException::class.java) { manager.syncNow() }
        assertTrue(settings.getLastSyncError() != null)
        assertEquals(1, repository.countPendingOps())
        val summary = manager.syncNow()
        assertEquals(1, summary.pushed)
        assertEquals(0, repository.countPendingOps())
        assertEquals(listOf(opId), pushCalls[0])
        assertEquals(listOf(opId), pushCalls[1])
        assertEquals(1, applied.size)
        assertEquals("RECEIVED", pendingOpsJson.getJSONObject(0).getJSONObject("payload").getString("status"))
    }

    @Test
    fun conflictIsPersistedWhileUnrelatedChangesSyncAndResolutionKeepsLocalVersion() {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 11, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.resetSyncQueueAfterBootstrap()
        repository.markReceived(plan.id, 9500L, "2027-11-15")
        repository.saveProfile("Ana Maria", 10000L, 20000L, 1000L, 9, 0)
        settings.savePairing("tok", "dev", "Celular A", "server-1")

        var conflictReturned = false
        var installmentAccepted = false
        var employeeAccepted = false
        fake.pushHandler = { _, ops ->
            val results = JSONArray()
            for (i in 0 until ops.length()) {
                val op = ops.getJSONObject(i)
                val type = op.getString("entity_type")
                val id = op.getString("op_id")
                when {
                    type == "installment" && !conflictReturned -> {
                        conflictReturned = true
                        val conflict = JSONObject()
                            .put("kind", "overlap")
                            .put("message", "Alterado nos dois celulares")
                            .put("server_revision", 3L)
                            .put("server_row", JSONObject().put("id", plan.id).put("status", "UNPAID")
                                .put("actual_cents", JSONObject.NULL).put("received_date", JSONObject.NULL)
                                .put("revision", 3L))
                            .put("server_deleted", false)
                            .put("conflicting_fields", JSONArray().put("status").put("actual_cents").put("received_date"))
                        results.put(JSONObject().put("op_id", id).put("status", "conflict")
                            .put("entity_type", type).put("entity_id", plan.id).put("conflict", conflict))
                    }
                    type == "installment" -> {
                        installmentAccepted = true
                        results.put(JSONObject().put("op_id", id).put("status", "accepted")
                            .put("entity_type", type).put("entity_id", plan.id).put("revision", 4L))
                    }
                    type == "employee" -> {
                        employeeAccepted = true
                        results.put(JSONObject().put("op_id", id).put("status", "accepted")
                            .put("entity_type", type).put("entity_id", employeeId).put("revision", 5L))
                    }
                }
            }
            JSONObject().put("results", results)
        }
        fake.pullHandler = { _, _ -> JSONObject().put("initialized", true).put("latestRevision", 5) }

        val summary = manager.syncNow()
        assertTrue(employeeAccepted)
        assertEquals(1, summary.conflicts)
        assertEquals(1, repository.countConflicts())
        // Unrelated employee change was accepted and is not blocked by the installment conflict.
        assertEquals(0, repository.listPushableOps().count { it.entityType == "employee" })
        val conflictOp = repository.listConflicts().single()
        assertTrue(repository.listPushableOps().none { it.entityId == plan.id })
        // Local payment was not overwritten while the conflict is unresolved.
        assertEquals("RECEIVED", repository.getInstallment(plan.id)!!.status)

        assertTrue(manager.resolveConflictKeepLocal(conflictOp))
        val resolved = repository.listPushableOps().single { it.seq == conflictOp.seq }
        assertEquals("PENDING", resolved.status)
        assertEquals(3L, resolved.baseRevision)
        val secondSummary = manager.syncNow()
        assertTrue(installmentAccepted)
        assertEquals(0, secondSummary.conflicts)
        assertEquals(0, repository.countPendingOps())
    }

    @Test
    fun manualSyncAttemptsServerEvenWithoutTrustedWifiConfiguration() {
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        assertTrue(settings.getTrustedWifis().isEmpty())
        var pulls = 0
        fake.pullHandler = { _, _ ->
            pulls++
            JSONObject().put("initialized", true).put("latestRevision", 2)
        }
        val summary = manager.syncNow()
        assertEquals(1, pulls)
        assertEquals(0, summary.pending)
        assertEquals(0, summary.conflicts)
        assertNotNull(settings.getLastSyncAt())
    }

    @Test
    fun pairingTriesDiscoveredServersAndPinsOnlyTheAcceptingServer() {
        val serverA = DiscoveredServer("http://192.168.0.20:8080", "server-a")
        val serverB = DiscoveredServer("http://192.168.0.30:8080", "server-b")
        discovery.servers = listOf(serverA, serverB)
        val fakeA = FakeSyncApi()
        fakeA.pairHandler = { _, _ -> throw SyncHttpException(401, "Código inválido") }
        val fakeB = FakeSyncApi()
        fakeB.pairResponse = PairingResponse("token-b", "device-b", true, "server-b")
        val tried = ArrayList<String>()
        val multiManager = SyncManager(context, repository, settings, discovery) { baseUrl ->
            tried.add(baseUrl)
            if (baseUrl == serverA.baseUrl) fakeA else fakeB
        }
        val response = multiManager.pair("123456", "Celular Novo")
        assertEquals("token-b", response.token)
        assertEquals(listOf(serverA.baseUrl, serverB.baseUrl), tried)
        assertEquals("server-b", settings.getPinnedServerId())
        assertEquals(serverB.baseUrl, cache.getUrl())
        assertEquals("server-b", cache.getServerId())
        assertTrue(settings.isPaired())
    }

    @Test
    fun pairingRejectsServerIdentityMismatchWithoutStoringToken() {
        fake.pairResponse = PairingResponse("tok", "dev", false, "other-server")
        assertThrows(IOException::class.java) { manager.pair("123456", "Celular") }
        assertFalse(settings.isPaired())
        assertNull(settings.getToken())
        assertNull(settings.getPinnedServerId())
        assertNull(cache.get())
    }

    @Test
    fun pinnedSyncIgnoresDifferentDiscoveredServerToProtectTokenAndData() {
        settings.savePairing("tok", "dev", "Celular A", "server-a")
        discovery.servers = listOf(DiscoveredServer("http://192.168.0.30:8080", "server-b"))
        var pulls = 0
        var pushes = 0
        fake.pullHandler = { _, _ ->
            pulls++
            JSONObject().put("initialized", true).put("latestRevision", 1)
        }
        fake.pushHandler = { _, _ ->
            pushes++
            JSONObject().put("results", JSONArray())
        }
        val error = assertThrows(IOException::class.java) { manager.syncNow() }
        assertTrue(error.message!!.contains("Servidor pareado não encontrado"))
        assertEquals(0, pulls)
        assertEquals(0, pushes)
        assertTrue(settings.getLastSyncError()!!.contains("Servidor pareado não encontrado"))
    }

    @Test
    fun legacyPairingBindsServerIdAfterFirstAuthenticatedSync() {
        settings.savePairing("tok", "dev", "Celular A")
        assertNull(settings.getPinnedServerId())
        discovery.servers = listOf(DiscoveredServer("http://192.168.0.30:8080", "server-b"))
        var pulls = 0
        fake.pullHandler = { _, _ ->
            pulls++
            JSONObject().put("initialized", true).put("latestRevision", 3)
        }
        val summary = manager.syncNow()
        assertEquals(0, summary.conflicts)
        assertEquals("server-b", settings.getPinnedServerId())
        assertEquals("http://192.168.0.30:8080", cache.getUrl())
        assertEquals("server-b", cache.getServerId())
        assertEquals(2, pulls)
    }

    @Test
    fun nonWifiSyncAndPairingMakeNoNetworkRequests() {
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        discovery.onWifi = false
        var pulls = 0
        fake.pullHandler = { _, _ ->
            pulls++
            JSONObject().put("initialized", true).put("latestRevision", 1)
        }
        val syncError = assertThrows(IOException::class.java) { manager.syncNow() }
        assertTrue(syncError.message!!.contains("Wi-Fi"))
        val pairError = assertThrows(IOException::class.java) { manager.pair("123456", "Celular") }
        assertTrue(pairError.message!!.contains("Wi-Fi"))
        assertEquals(0, pulls)
        assertEquals(0, fake.pairCalls)
        assertEquals(0, discovery.findAllCalls)
    }

    @Test
    fun forgetServerClearsPairingButKeepsLocalDataAndTrustedWifi() {
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        settings.addTrustedWifi("Casa", "AA:BB:CC:DD:EE:01")
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        cache.save("http://192.168.0.10:8080", "server-1")
        manager.forgetServer()
        assertFalse(settings.isPaired())
        assertNull(settings.getToken())
        assertNull(settings.getDeviceId())
        assertNull(settings.getPinnedServerId())
        assertNull(cache.get())
        assertNull(cache.getUrl())
        assertEquals(1, settings.getTrustedWifis().size)
        assertEquals("Ana", repository.getProfile().personName)
    }

    @Test
    fun cachedSyncUsesRememberedUrlWithSingleIdentityCheckAndNoSweep() {
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        cache.save("http://192.168.0.10:8080", "server-1")
        var pulls = 0
        fake.pullHandler = { _, _ ->
            pulls++
            JSONObject().put("initialized", true).put("latestRevision", 1)
        }
        manager.syncNow()
        assertEquals(1, pulls)
        assertEquals(1, discovery.validateCachedCalls)
        assertEquals(0, discovery.findPinnedCalls)
        assertEquals(0, discovery.findAllCalls)
        assertEquals("http://192.168.0.10:8080", cache.getUrl())
        assertEquals("server-1", cache.getServerId())
    }

    @Test
    fun cachedSyncMismatchSweepsOnceWithoutRevalidatingCacheAndUpdatesRememberedUrl() {
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        cache.save("http://192.168.0.50:8080", "server-1")
        discovery.servers = listOf(DiscoveredServer("http://192.168.0.30:8080", "server-1"))
        fake.pullHandler = { _, _ ->
            JSONObject().put("initialized", true).put("latestRevision", 1)
        }
        manager.syncNow()
        assertEquals(1, discovery.validateCachedCalls)
        assertEquals(1, discovery.findPinnedCalls)
        assertEquals("http://192.168.0.30:8080", cache.getUrl())
        assertEquals("server-1", cache.getServerId())
    }

    @Test
    fun cachedSync401DoesNotTriggerRediscovery() {
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        cache.save("http://192.168.0.10:8080", "server-1")
        fake.pullHandler = { _, _ -> throw SyncHttpException(401, "unauthorized") }
        val error = assertThrows(SyncHttpException::class.java) { manager.syncNow() }
        assertEquals(401, error.statusCode)
        assertEquals(1, discovery.validateCachedCalls)
        assertEquals(0, discovery.findPinnedCalls)
        assertEquals(0, discovery.findAllCalls)
        assertEquals("http://192.168.0.10:8080", cache.getUrl())
    }

    @Test
    fun cachedPairingCodeRequestUsesRememberedUrlWithoutDiscovery() {
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        cache.save("http://192.168.0.10:8080", "server-1")
        fake.pairingCodeResponse = PairingCodeResponse("777777", 600)
        val code = manager.requestPairingCode()
        assertEquals("777777", code.code)
        assertEquals(1, discovery.validateCachedCalls)
        assertEquals(0, discovery.findPinnedCalls)
        assertEquals(0, discovery.findAllCalls)
        assertEquals("tok", fake.pairingCodeToken)
    }

    @Test
    fun cachedPairingUsesRememberedServerWithoutDiscovery() {
        cache.save("http://192.168.0.10:8080", "server-1")
        fake.pairResponse = PairingResponse("tok", "dev", false, "server-1")
        val result = manager.pair("123456", "Celular")
        assertEquals("tok", result.token)
        assertEquals(1, fake.pairCalls)
        assertEquals(0, discovery.validateCachedCalls)
        assertEquals(0, discovery.findAllCalls)
        assertEquals("server-1", settings.getPinnedServerId())
        assertEquals("http://192.168.0.10:8080", cache.getUrl())
    }

    @Test
    fun cachedPairingRejectionFallsBackToDiscoveredServerAndPinsIt() {
        val rememberedUrl = "http://192.168.0.10:8080"
        cache.save(rememberedUrl, "server-1")
        discovery.servers = listOf(DiscoveredServer("http://192.168.0.30:8080", "server-2"))
        val cachedApi = FakeSyncApi().apply {
            pairHandler = { _, _ -> throw SyncHttpException(401, "invalid_pairing_code") }
        }
        val discoveredApi = FakeSyncApi().apply {
            pairResponse = PairingResponse("token-2", "dev-2", true, "server-2")
        }
        val tried = ArrayList<String>()
        val multiManager = SyncManager(context, repository, settings, discovery, cache) { url ->
            tried.add(url)
            if (url == rememberedUrl) cachedApi else discoveredApi
        }
        val response = multiManager.pair("123456", "Celular Novo")
        assertEquals("token-2", response.token)
        assertEquals(listOf(rememberedUrl, "http://192.168.0.30:8080"), tried)
        assertEquals("server-2", settings.getPinnedServerId())
        assertEquals("http://192.168.0.30:8080", cache.getUrl())
        assertEquals("server-2", cache.getServerId())
    }

    @Test
    fun cachedPairingNetworkFailureFallsBackToDiscoveredServer() {
        val rememberedUrl = "http://192.168.0.10:8080"
        cache.save(rememberedUrl, "server-1")
        discovery.servers = listOf(DiscoveredServer("http://192.168.0.30:8080", "server-1"))
        val cachedApi = FakeSyncApi().apply {
            pairHandler = { _, _ -> throw IOException("timeout") }
        }
        val discoveredApi = FakeSyncApi().apply {
            pairResponse = PairingResponse("token-1", "dev-1", true, "server-1")
        }
        val multiManager = SyncManager(context, repository, settings, discovery, cache) { url ->
            if (url == rememberedUrl) cachedApi else discoveredApi
        }
        val response = multiManager.pair("123456", "Celular")
        assertEquals("token-1", response.token)
        assertEquals("server-1", settings.getPinnedServerId())
        assertEquals("http://192.168.0.30:8080", cache.getUrl())
    }

    @Test
    fun cachedPairingIdentityMismatchFallsBackToDiscoveredMatchingServer() {
        val rememberedUrl = "http://192.168.0.10:8080"
        cache.save(rememberedUrl, "server-1")
        discovery.servers = listOf(DiscoveredServer("http://192.168.0.30:8080", "server-2"))
        val cachedApi = FakeSyncApi().apply {
            pairResponse = PairingResponse("token-x", "dev-x", false, "other-server")
        }
        val discoveredApi = FakeSyncApi().apply {
            pairResponse = PairingResponse("token-2", "dev-2", true, "server-2")
        }
        val tried = ArrayList<String>()
        val multiManager = SyncManager(context, repository, settings, discovery, cache) { url ->
            tried.add(url)
            if (url == rememberedUrl) cachedApi else discoveredApi
        }
        val response = multiManager.pair("123456", "Celular")
        assertEquals("token-2", response.token)
        assertEquals(listOf(rememberedUrl, "http://192.168.0.30:8080"), tried)
        assertEquals("server-2", settings.getPinnedServerId())
        assertEquals("http://192.168.0.30:8080", cache.getUrl())
    }

    @Test
    fun pairingCodeRequestUsesPinnedServerAndRequiresPairedPhone() {
        assertThrows(IllegalStateException::class.java) { manager.requestPairingCode() }
        settings.savePairing("tok", "dev", "Celular A", "server-1")
        fake.pairingCodeResponse = PairingCodeResponse("777777", 600)
        val code = manager.requestPairingCode()
        assertEquals("777777", code.code)
        assertEquals(600, code.expiresInSeconds)
        assertEquals("tok", fake.pairingCodeToken)
        assertEquals(1, fake.pairingCodeCalls)

        fake.pairingCodeHandler = { throw SyncHttpException(401, "unauthorized") }
        val revoked = assertThrows(SyncHttpException::class.java) { manager.requestPairingCode() }
        assertEquals(401, revoked.statusCode)

        discovery.onWifi = false
        assertThrows(IOException::class.java) { manager.requestPairingCode() }
    }

    private class FakeDiscovery(
        var servers: List<DiscoveredServer> = listOf(
            DiscoveredServer("http://192.168.0.10:8080", "server-1")
        ),
        var onWifi: Boolean = true
    ) : ServerDiscovery {
        var findAllCalls = 0
        var findPinnedCalls = 0
        var validateCachedCalls = 0

        override fun isOnWifi(): Boolean = onWifi

        override fun findAll(): List<DiscoveredServer> {
            findAllCalls++
            return if (onWifi) servers else emptyList()
        }

        override fun validateCached(cachedUrl: String?, expectedServerId: String): DiscoveredServer? {
            if (!cachedUrl.isNullOrBlank()) validateCachedCalls++
            if (!onWifi) return null
            return servers.firstOrNull {
                it.serverId == expectedServerId && it.baseUrl == cachedUrl?.trimEnd('/')
            }
        }

        override fun findPinned(pinnedServerId: String, cachedUrl: String?): DiscoveredServer? {
            findPinnedCalls++
            if (!onWifi) return null
            validateCached(cachedUrl, pinnedServerId)?.let { return it }
            return findAll().firstOrNull { it.serverId == pinnedServerId }
        }
    }

    private class FakeSyncApi : SyncApi {
        var pairResponse = PairingResponse("token", "device", false, "server-1")
        var pairHandler: ((String, String) -> PairingResponse)? = null
        var pairCalls = 0
        var pairingCodeResponse = PairingCodeResponse("654321", 600)
        var pairingCodeHandler: ((String) -> PairingCodeResponse)? = null
        var pairingCodeToken: String? = null
        var pairingCodeCalls = 0
        var bootstrapHandler: (String, JSONObject) -> JSONObject = { _, _ ->
            JSONObject().put("initialized", true).put("latestRevision", 1)
        }
        var pushHandler: (String, JSONArray) -> JSONObject = { _, _ -> JSONObject().put("results", JSONArray()) }
        var pullHandler: (String, Long) -> JSONObject = { _, _ ->
            JSONObject().put("initialized", true).put("latestRevision", 0)
        }
        var downloadReceiptHandler: (String, File) -> File = { _, dest -> dest }
        var bootstrapCalled = false
        var bootstrapSnapshot: JSONObject? = null
        val uploadedReceipts = HashMap<String, ByteArray>()
        val downloadedHashes = ArrayList<String>()

        override fun pair(code: String, deviceLabel: String): PairingResponse {
            pairCalls++
            return pairHandler?.invoke(code, deviceLabel) ?: pairResponse
        }

        override fun requestPairingCode(token: String): PairingCodeResponse {
            pairingCodeCalls++
            pairingCodeToken = token
            return pairingCodeHandler?.invoke(token) ?: pairingCodeResponse
        }

        override fun bootstrap(token: String, snapshot: JSONObject): JSONObject {
            bootstrapCalled = true
            bootstrapSnapshot = snapshot
            return bootstrapHandler(token, snapshot)
        }

        override fun push(token: String, ops: JSONArray): JSONObject = pushHandler(token, ops)

        override fun pull(token: String, since: Long): JSONObject = pullHandler(token, since)

        override fun uploadReceipt(token: String, sha256: String, mimeType: String, file: File): JSONObject {
            uploadedReceipts[sha256] = file.readBytes()
            return JSONObject().put("sha256", sha256).put("sizeBytes", file.length())
        }

        override fun downloadReceipt(token: String, sha256: String, destination: File): File {
            downloadedHashes.add(sha256)
            return downloadReceiptHandler(sha256, destination)
        }
    }
}
