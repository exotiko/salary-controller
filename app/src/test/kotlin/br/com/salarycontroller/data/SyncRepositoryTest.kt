package br.com.salarycontroller.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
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

@RunWith(RobolectricTestRunner::class)
class SyncRepositoryTest {
    private lateinit var context: Context
    private lateinit var repository: SalaryRepository
    private lateinit var planner: InstallmentPlanner

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        context.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
        File(context.filesDir, "receipts").listFiles()?.forEach { it.delete() }
        repository = SalaryRepository(context)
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
        File(context.filesDir, "receipts").listFiles()?.forEach { it.delete() }
    }

    private fun createV4Database() {
        repository.close()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        val dbFile = context.getDatabasePath(SalaryDbHelper.DATABASE_NAME)
        dbFile.parentFile.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.execSQL(
            "CREATE TABLE employee (id INTEGER PRIMARY KEY AUTOINCREMENT, person_name TEXT NOT NULL DEFAULT '', " +
                "first_expected_cents INTEGER NOT NULL DEFAULT 0, second_expected_cents INTEGER NOT NULL DEFAULT 0, " +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0, reminder_hour INTEGER NOT NULL DEFAULT 9, " +
                "reminder_minute INTEGER NOT NULL DEFAULT 0, calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027', " +
                "calendar_version INTEGER NOT NULL DEFAULT 1, work_mode TEXT NOT NULL DEFAULT 'MONTHLY', " +
                "daily_rate_cents INTEGER NOT NULL DEFAULT 0, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)"
        )
        db.execSQL(
            "CREATE TABLE installment (id TEXT PRIMARY KEY NOT NULL, employee_id INTEGER NOT NULL, " +
                "year INTEGER NOT NULL, month INTEGER NOT NULL, sequence INTEGER NOT NULL, " +
                "nominal_date TEXT NOT NULL, due_date TEXT NOT NULL, expected_cents INTEGER NOT NULL, " +
                "status TEXT NOT NULL, actual_cents INTEGER, received_date TEXT, calendar_dataset_id TEXT NOT NULL, " +
                "calendar_version INTEGER NOT NULL, transport_week_start TEXT, " +
                "transport_week_business_days INTEGER NOT NULL DEFAULT 0, transport_daily_cents INTEGER NOT NULL DEFAULT 0, " +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "UNIQUE(employee_id, year, month, sequence))"
        )
        db.execSQL(
            "CREATE TABLE receipt (id TEXT PRIMARY KEY NOT NULL, installment_id TEXT, daily_payment_id TEXT, " +
                "display_name TEXT NOT NULL, mime_type TEXT NOT NULL, relative_path TEXT NOT NULL UNIQUE, " +
                "size_bytes INTEGER NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)"
        )
        db.execSQL(
            "CREATE TABLE reminder (id TEXT PRIMARY KEY NOT NULL, installment_id TEXT NOT NULL, kind TEXT NOT NULL, " +
                "trigger_at TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, UNIQUE(installment_id, kind))"
        )
        db.execSQL(
            "CREATE TABLE installment_absence (id INTEGER PRIMARY KEY AUTOINCREMENT, installment_id TEXT NOT NULL, " +
                "absence_date TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "UNIQUE(installment_id, absence_date))"
        )
        db.execSQL(
            "CREATE TABLE daily_work_day (id TEXT PRIMARY KEY NOT NULL, employee_id INTEGER NOT NULL, " +
                "work_date TEXT NOT NULL, status TEXT NOT NULL, daily_rate_cents INTEGER NOT NULL, " +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, UNIQUE(employee_id, work_date))"
        )
        db.execSQL(
            "CREATE TABLE daily_payment (id TEXT PRIMARY KEY NOT NULL, employee_id INTEGER NOT NULL, " +
                "actual_cents INTEGER NOT NULL, received_date TEXT NOT NULL, " +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)"
        )
        db.execSQL(
            "CREATE TABLE daily_payment_day (payment_id TEXT NOT NULL, work_day_id TEXT NOT NULL UNIQUE, " +
                "PRIMARY KEY(payment_id, work_day_id))"
        )
        db.execSQL("INSERT INTO employee (id, person_name) VALUES (1, 'Ana')")
        db.execSQL(
            "INSERT INTO installment (id, employee_id, year, month, sequence, nominal_date, due_date, " +
                "expected_cents, status, calendar_dataset_id, calendar_version, transport_week_start) " +
                "VALUES ('profile-1-2027-04-1', 1, 2027, 4, 1, '2027-04-15', '2027-04-15', 10000, 'UNPAID', " +
                "'manaus-2027', 1, '2027-04-01')"
        )
        db.execSQL(
            "INSERT INTO installment_absence (installment_id, absence_date) " +
                "VALUES ('profile-1-2027-04-1', '2027-04-06')"
        )
        db.execSQL(
            "INSERT INTO reminder (id, installment_id, kind, trigger_at, enabled) " +
                "VALUES ('profile-1-2027-04-1:DUE_DATE', 'profile-1-2027-04-1', 'DUE_DATE', " +
                "'2027-04-15T12:00:00Z', 1)"
        )
        db.execSQL(
            "INSERT INTO daily_work_day (id, employee_id, work_date, status, daily_rate_cents, transport_daily_cents) " +
                "VALUES ('day-1', 1, '2027-04-05', 'WORKED', 12000, 1000)"
        )
        db.execSQL("INSERT INTO daily_payment (id, employee_id, actual_cents, received_date) VALUES ('pay-1', 1, 13000, '2027-04-05')")
        db.execSQL("INSERT INTO daily_payment_day (payment_id, work_day_id) VALUES ('pay-1', 'day-1')")
        val bytes = "%PDF-1.7\nlegacy".toByteArray()
        File(context.filesDir, "receipts").mkdirs()
        File(context.filesDir, "receipts/legacy.pdf").writeBytes(bytes)
        db.execSQL(
            "INSERT INTO receipt (id, daily_payment_id, display_name, mime_type, relative_path, size_bytes) " +
                "VALUES ('legacy-receipt', 'pay-1', 'legacy.pdf', 'application/pdf', 'legacy.pdf', ${bytes.size})"
        )
        context.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE)
            .edit().putInt(SalaryDbHelper.LEGACY_SELECTED_EMPLOYEE_KEY, 1).apply()
        db.setVersion(4)
        db.close()
    }

    @Test
    fun version4DatabaseMigratesToUuidIdentitiesPreservingRecordsAndReceipts() {
        createV4Database()
        repository = SalaryRepository(context)
        val profile = repository.getProfile()
        assertTrue(profile.id.isNotBlank())
        assertEquals("Ana", profile.personName)
        val installment = repository.listInstallments().single()
        assertTrue(installment.id.startsWith("profile-${profile.id}-2027-04-1"))
        assertEquals(profile.id, installment.employeeId)
        assertEquals(listOf("2027-04-06"), repository.listAbsenceDates(installment.id))
        assertEquals(1, repository.listEnabledReminders().size)
        assertEquals(installment.id, repository.listEnabledReminders().single().installmentId)
        val day = repository.getDailyWorkDay("day-1")!!
        assertEquals(profile.id, day.employeeId)
        assertEquals("pay-1", day.paymentId)
        val payment = repository.getDailyPayment("pay-1")!!
        assertEquals(profile.id, payment.employeeId)
        val receipt = repository.getReceipt("legacy-receipt")!!
        assertEquals("pay-1", receipt.dailyPaymentId)
        val bytes = File(context.filesDir, "receipts/legacy.pdf").readBytes()
        assertEquals(ReceiptStore.sha256Hex(bytes), receipt.contentSha256)
        assertEquals("LOCAL", receipt.blobState)
        assertTrue(repository.listPendingOps().isEmpty())
    }

    @Test
    fun mutationsAreCapturedInOutboxAndStartupRecomputeIsQuiet() {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 6, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.addAbsence(plan.id, "2027-06-07")
        repository.markReceived(plan.id, 9500L, "2027-06-15")
        assertTrue(repository.listPendingOps().any { it.entityType == "employee" })
        assertTrue(repository.listPendingOps().count { it.entityType == "installment" } >= 2)
        assertTrue(repository.listPendingOps().any { it.entityType == "absence" })
        assertEquals("upsert", repository.listPendingOps().first { it.entityType == "absence" }.operation)

        val dailyId = repository.addDailyWorkDay(employeeId, "2027-06-01", DailyWorkDay.PLANNED, 12000L, 1000L)
        repository.rescheduleDailyWorkDay(dailyId, "2027-06-02")
        repository.markDailyWorkDayWorked(dailyId)
        assertEquals(DailyWorkDay.WORKED, repository.getDailyWorkDay(dailyId)!!.status)
        val workedId = repository.addDailyWorkDay(employeeId, "2027-06-03", DailyWorkDay.WORKED, 12000L, 1000L)
        repository.recordDailyPayment(employeeId, listOf(workedId), 13000L, "2027-06-03")
        assertTrue(repository.listPendingOps().any { it.entityType == "daily_payment" })
    }

    @Test
    fun outboxCoversDailyReceiptReminderAndDeletePaths() {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        repository.resetSyncQueueAfterBootstrap()
        val plan = planner.planMonth(2027, 7, 10000L, 20000L, 1000L, employeeId)
        repository.syncPlannedInstallments(plan)
        val opsAfterPlan = repository.listPendingOps().size
        repository.syncPlannedInstallments(plan)
        assertEquals(opsAfterPlan, repository.listPendingOps().size)
        repository.markUnpaid(plan[0].id) // already unpaid: no payment field change, but updated_at payload only -> no op
        repository.syncPlannedInstallments(planner.planMonth(2027, 7, 15000L, 25000L, 1200L, employeeId))
        assertTrue(repository.listPendingOps().count { it.entityType == "installment" && it.entityId == plan[0].id } >= 2)

        // Reminders
        repository.saveReminder(plan[0].id + ":DUE_DATE", plan[0].id, "DUE_DATE", "2027-07-15T12:00:00Z", true)
        repository.cancelReminders(plan[0].id)
        assertTrue(repository.listPendingOps().count { it.entityType == "reminder" } >= 2)

        // Daily
        val planned = repository.addDailyWorkDay(employeeId, "2027-07-01", DailyWorkDay.PLANNED, 12000L, 1000L)
        repository.rescheduleDailyWorkDay(planned, "2027-07-02")
        repository.cancelDailyWorkDay(planned)
        repository.rescheduleDailyWorkDay(planned, "2027-07-03")
        repository.markDailyWorkDayWorked(planned)
        val worked2 = repository.addDailyWorkDay(employeeId, "2027-07-04", DailyWorkDay.WORKED, 12000L, 1000L)
        repository.updateOpenDailyWorkSnapshots(employeeId, 15000L, 2000L)
        val payment = repository.recordDailyPayment(employeeId, listOf(worked2), 17000L, "2027-07-04")
        assertTrue(repository.listPendingOps().any { it.entityType == "daily_work_day" && it.entityId == worked2 && it.payload.has("daily_rate_cents") })
        assertTrue(repository.listPendingOps().any { it.entityType == "daily_payment" && it.entityId == payment.id && it.payload.has("day_ids") })
        repository.deleteDailyPayment(payment.id)
        assertTrue(repository.listPendingOps().any { it.entityType == "daily_payment" && it.entityId == payment.id && it.operation == "delete" })

        // Receipt
        val receiptStore = ReceiptStore(context, repository)
        val pdf = "%PDF-1.7\nreceipt".toByteArray()
        val receipt = receiptStore.importReceipt(plan[0].id, "r.pdf", "application/pdf", ByteArrayInputStream(pdf))
        val upsert = repository.listPendingOps().last { it.entityType == "receipt" && it.entityId == receipt.id }
        assertEquals("upsert", upsert.operation)
        assertEquals(ReceiptStore.sha256Hex(pdf), upsert.payload.getString("content_sha256"))
        receiptStore.remove(receipt)
        assertTrue(repository.listPendingOps().any { it.entityType == "receipt" && it.entityId == receipt.id && it.operation == "delete" })

        // Employee add/delete
        val extra = repository.addEmployee("Bia", 0, 0, 0, 9, 0)
        repository.deleteEmployee(extra)
        assertTrue(repository.listPendingOps().any { it.entityType == "employee" && it.entityId == extra && it.operation == "delete" })
    }

    @Test
    fun remoteApplyUpdatesDataTombstonesAndCursorWithoutQueueingLocalOps() {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 8, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.addAbsence(plan.id, "2027-08-06")
        val snapshot = repository.exportSnapshotJson()
        snapshot.put("latestRevision", 9)
        repository.resetSyncQueueAfterBootstrap()

        val receiptStore = ReceiptStore(context, repository)
        val pdf = "%PDF-1.7\nremote".toByteArray()
        receiptStore.importReceipt(plan.id, "remote.pdf", "application/pdf", ByteArrayInputStream(pdf))
        repository.resetSyncQueueAfterBootstrap()
        val receiptRow = JSONObject()
            .put("id", "remote-receipt")
            .put("installment_id", plan.id)
            .put("daily_payment_id", JSONObject.NULL)
            .put("display_name", "remote.pdf")
            .put("mime_type", "application/pdf")
            .put("relative_path", "remote-receipt.pdf")
            .put("size_bytes", pdf.size)
            .put("content_sha256", ReceiptStore.sha256Hex(pdf))
            .put("created_at", "2026-01-01 00:00:00")
            .put("revision", 10L)
        val pull = JSONObject()
        pull.put("latestRevision", 10)
        pull.put("employees", JSONArray())
        pull.put("installments", JSONArray())
        pull.put("absences", JSONArray())
        pull.put("dailyWorkDays", JSONArray())
        pull.put("dailyPayments", JSONArray())
        pull.put("reminders", JSONArray())
        pull.put("receipts", JSONArray().put(receiptRow))
        pull.put("tombstones", JSONArray())
        repository.applyPulled(pull)
        val remote = repository.getReceipt("remote-receipt")
        assertNotNull(remote)
        assertEquals("MISSING", remote!!.blobState)
        assertEquals("10", repository.getSyncMeta("pull_cursor"))
        assertTrue(repository.listPendingOps().isEmpty())

        File(context.filesDir, "receipts").mkdirs()
        File(context.filesDir, "receipts/remote-receipt.pdf").writeBytes(pdf)
        val tombstonePull = JSONObject()
        tombstonePull.put("latestRevision", 11)
        tombstonePull.put("tombstones", JSONArray().put(
            JSONObject().put("entity_type", "receipt").put("entity_id", "remote-receipt").put("revision", 11L)
        ))
        repository.applyPulled(tombstonePull)
        assertNull(repository.getReceipt("remote-receipt"))
        assertFalse(File(context.filesDir, "receipts/remote-receipt.pdf").exists())
        assertEquals("11", repository.getSyncMeta("pull_cursor"))

        val badPull = JSONObject()
        badPull.put("latestRevision", 12)
        badPull.put("receipts", JSONArray().put(JSONObject().put("id", "broken")))
        assertThrows(Exception::class.java) { repository.applyPulled(badPull) }
        assertEquals("11", repository.getSyncMeta("pull_cursor"))
    }

    @Test
    fun conflictCanKeepLocalOrKeepRemoteAndBlocksOnlyUntilResolved() {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 9, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.resetSyncQueueAfterBootstrap()
        repository.markReceived(plan.id, 9500L, "2027-09-15")
        val op = repository.listPendingOps().last { it.entityType == "installment" && it.operation == "upsert" }
        val serverRow = JSONObject()
            .put("id", plan.id)
            .put("employee_id", employeeId)
            .put("year", 2027)
            .put("month", 9)
            .put("sequence", 1)
            .put("nominal_date", "2027-09-15")
            .put("due_date", "2027-09-15")
            .put("expected_cents", 10000)
            .put("status", "UNPAID")
            .put("actual_cents", JSONObject.NULL)
            .put("received_date", JSONObject.NULL)
            .put("calendar_dataset_id", "manaus-2027")
            .put("calendar_version", 1)
            .put("transport_week_start", "2027-09-01")
            .put("transport_week_business_days", 11)
            .put("transport_daily_cents", 1000)
            .put("created_at", "2026-01-01")
            .put("updated_at", "2026-01-01")
            .put("revision", 7L)
        val conflict = JSONObject()
            .put("status", "conflict")
            .put("op_id", op.opId)
            .put("entity_type", "installment")
            .put("entity_id", op.entityId)
            .put("conflict", JSONObject()
                .put("kind", "overlap")
                .put("message", "Alterado nos dois celulares")
                .put("server_revision", 7L)
                .put("server_row", serverRow)
                .put("server_deleted", false)
                .put("conflicting_fields", JSONArray().put("status").put("actual_cents").put("received_date"))
            )
        repository.markOpConflict(op, conflict.toString())
        val conflicted = repository.listConflicts().single()
        val info = repository.parseConflict(conflicted)!!
        assertEquals("overlap", info.kind)
        assertEquals(7L, info.serverRevision)
        assertEquals("UNPAID", info.serverRow!!.getString("status"))
        assertTrue(repository.listPushableOps().none { it.entityId == plan.id })

        assertTrue(repository.resolveConflictKeepLocal(conflicted))
        val rebased = repository.listPendingOps().first { it.seq == conflicted.seq }
        assertEquals("PENDING", rebased.status)
        assertEquals(7L, rebased.baseRevision)

        repository.markOpConflict(rebased, conflict.toString())
        assertTrue(repository.resolveConflictKeepRemote(repository.listConflicts().single()))
        assertTrue(repository.listPendingOps().none { it.seq == conflicted.seq })
        assertEquals("UNPAID", repository.getInstallment(plan.id)!!.status)
        assertNull(repository.getInstallment(plan.id)!!.actualCents)
    }
}
