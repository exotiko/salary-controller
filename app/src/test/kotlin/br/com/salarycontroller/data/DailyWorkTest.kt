package br.com.salarycontroller.data

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import br.com.salarycontroller.MainActivity
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.notifications.ReminderScheduler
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.android.controller.ActivityController

@RunWith(RobolectricTestRunner::class)
class DailyWorkTest {
    private lateinit var context: Context
    private lateinit var repository: SalaryRepository
    private lateinit var planner: InstallmentPlanner

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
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
    }

    private fun planMonth(
        year: Int,
        month: Int,
        first: Long,
        second: Long,
        transport: Long
    ): List<InstallmentPlanner.PlannedInstallment> =
        planner.planMonth(year, month, first, second, transport, repository.getActiveEmployeeId())

    private fun saveDaily(dailyRate: Long = 12000L, transport: Long = 1000L) {
        repository.saveProfile("Ana", 10000L, 20000L, transport, 9, 0, WorkMode.DAILY, dailyRate)
    }

    @Test
    fun dailyProfilePersistsModeRateAndTransport() {
        saveDaily(12000L, 1000L)
        val profile = repository.getProfile()
        assertEquals(WorkMode.DAILY, profile.workMode)
        assertEquals(12000L, profile.dailyRateCents)
        assertEquals(1000L, profile.transportDailyCents)
    }

    @Test
    fun plannedDaysRescheduleCancelAndWork() {
        saveDaily()
        val id = repository.addDailyWorkDay("2027-01-05", DailyWorkDay.PLANNED, 12000L, 1000L)
        val planned = repository.getDailyWorkDay(id)!!
        assertEquals(DailyWorkDay.PLANNED, planned.status)
        assertEquals(13000L, planned.expectedTotalCents)
        assertFalse(planned.isPaid)

        assertThrows(IllegalArgumentException::class.java) {
            repository.addDailyWorkDay("2027-01-05", DailyWorkDay.WORKED, 12000L, 1000L)
        }

        repository.rescheduleDailyWorkDay(id, "2027-01-06")
        assertEquals("2027-01-06", repository.getDailyWorkDay(id)!!.workDate)

        repository.cancelDailyWorkDay(id)
        assertEquals(DailyWorkDay.CANCELLED, repository.getDailyWorkDay(id)!!.status)

        repository.rescheduleDailyWorkDay(id, "2027-01-07")
        assertEquals(DailyWorkDay.PLANNED, repository.getDailyWorkDay(id)!!.status)
        assertEquals("2027-01-07", repository.getDailyWorkDay(id)!!.workDate)

        repository.markDailyWorkDayWorked(id)
        assertEquals(DailyWorkDay.WORKED, repository.getDailyWorkDay(id)!!.status)
        assertThrows(IllegalStateException::class.java) {
            repository.rescheduleDailyWorkDay(id, "2027-01-08")
        }
        assertThrows(IllegalStateException::class.java) {
            repository.cancelDailyWorkDay(id)
        }

        val direct = repository.addDailyWorkDay("2027-01-08", DailyWorkDay.WORKED, 12000L, 1000L)
        assertEquals(DailyWorkDay.WORKED, repository.getDailyWorkDay(direct)!!.status)
    }

    @Test
    fun snapshotsUpdatePlannedAndUnpaidButPreservePaidDays() {
        saveDaily()
        val plannedId = repository.addDailyWorkDay("2027-02-01", DailyWorkDay.PLANNED, 12000L, 1000L)
        val unpaidId = repository.addDailyWorkDay("2027-02-02", DailyWorkDay.WORKED, 12000L, 1000L)
        val paidId = repository.addDailyWorkDay("2027-02-03", DailyWorkDay.WORKED, 12000L, 1000L)
        repository.recordDailyPayment(listOf(paidId), 13000L, "2027-02-03")

        repository.updateOpenDailyWorkSnapshots(15000L, 2000L)
        assertEquals(17000L, repository.getDailyWorkDay(plannedId)!!.expectedTotalCents)
        assertEquals(17000L, repository.getDailyWorkDay(unpaidId)!!.expectedTotalCents)
        assertEquals(13000L, repository.getDailyWorkDay(paidId)!!.expectedTotalCents)
    }

    @Test
    fun recordsIndividualAndGroupedPaymentsAndReopensGroups() {
        saveDaily()
        val first = repository.addDailyWorkDay("2027-03-01", DailyWorkDay.WORKED, 12000L, 1000L)
        val second = repository.addDailyWorkDay("2027-03-02", DailyWorkDay.WORKED, 12000L, 1000L)
        val third = repository.addDailyWorkDay("2027-03-03", DailyWorkDay.WORKED, 12000L, 1000L)
        val planned = repository.addDailyWorkDay("2027-03-04", DailyWorkDay.PLANNED, 12000L, 1000L)

        val single = repository.recordDailyPayment(listOf(first), 12000L, "2027-03-01")
        val firstDay = repository.getDailyWorkDay(first)!!
        assertTrue(firstDay.isPaid)
        assertEquals(single.id, firstDay.paymentId)
        assertEquals("2027-03-01", firstDay.paymentReceivedDate)
        assertEquals(12000L, firstDay.paymentActualCents)
        assertEquals(1, firstDay.paymentDayCount)

        val group = repository.recordDailyPayment(listOf(second, third), 25000L, "2027-03-03")
        val storedGroup = repository.getDailyPayment(group.id)!!
        assertEquals(25000L, storedGroup.actualCents)
        assertEquals("2027-03-03", storedGroup.receivedDate)
        assertEquals(setOf(second, third), storedGroup.dayIds.toSet())
        assertEquals(2, repository.getDailyWorkDay(second)!!.paymentDayCount)
        assertEquals(2, repository.getDailyWorkDay(third)!!.paymentDayCount)
        assertEquals(25000L, repository.getDailyWorkDay(second)!!.paymentActualCents)

        assertThrows(IllegalStateException::class.java) {
            repository.recordDailyPayment(listOf(first, second), 1000L, "2027-03-04")
        }
        assertThrows(IllegalStateException::class.java) {
            repository.recordDailyPayment(listOf(planned), 1000L, "2027-03-04")
        }
        assertThrows(IllegalArgumentException::class.java) {
            repository.recordDailyPayment(emptyList(), 1000L, "2027-03-04")
        }

        assertTrue(repository.deleteDailyPayment(group.id))
        assertNull(repository.getDailyPayment(group.id))
        val secondAfter = repository.getDailyWorkDay(second)!!
        val thirdAfter = repository.getDailyWorkDay(third)!!
        assertFalse(secondAfter.isPaid)
        assertFalse(thirdAfter.isPaid)
        assertTrue(repository.getDailyWorkDay(first)!!.isPaid)
    }

    @Test
    fun switchingModesPreservesMonthlyAndDailyDatasets() {
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val april = planMonth(2027, 4, 10000L, 20000L, 1000L)
        repository.syncPlannedInstallments(april)
        val receiptId = repository.insertReceipt(april[0].id, "a.pdf", "application/pdf", "a.pdf", 10L)

        saveDaily()
        assertNotNull(repository.getInstallment(april[0].id))
        assertNotNull(repository.getReceipt(receiptId))
        val dailyId = repository.addDailyWorkDay("2027-01-05", DailyWorkDay.PLANNED, 12000L, 1000L)

        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0, WorkMode.MONTHLY, 12000L)
        assertEquals(WorkMode.MONTHLY, repository.getProfile().workMode)
        assertNotNull(repository.getDailyWorkDay(dailyId))
        assertNotNull(repository.getReceipt(receiptId))
    }

    @Test
    fun dailyModePausesMonthlyRemindersAndMonthlyRestoresThem() {
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planMonth(2027, 4, 10000L, 20000L, 1000L)[0]
        repository.syncPlannedInstallments(listOf(plan))
        val installment = repository.getInstallment(plan.id)!!
        val scheduler = ReminderScheduler(context, repository)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        scheduler.scheduleInstallment(installment, 9, 0)
        assertEquals(2, Shadows.shadowOf(alarmManager).scheduledAlarms.size)

        saveDaily()
        scheduler.scheduleInstallment(installment, 9, 0)
        assertTrue(Shadows.shadowOf(alarmManager).scheduledAlarms.isEmpty())
        assertTrue(repository.listEnabledReminders().isEmpty())

        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0, WorkMode.MONTHLY, 12000L)
        scheduler.scheduleInstallment(installment, 9, 0)
        assertEquals(2, Shadows.shadowOf(alarmManager).scheduledAlarms.size)
        assertEquals(2, repository.listEnabledReminders().size)
    }

    @Test
    fun activityStartsInDailyModeWithSavedScheduleAndPayments() {
        saveDaily()
        val planned = repository.addDailyWorkDay("2027-01-05", DailyWorkDay.PLANNED, 12000L, 1000L)
        val worked = repository.addDailyWorkDay("2027-01-06", DailyWorkDay.WORKED, 12000L, 1000L)
        repository.recordDailyPayment(listOf(worked), 13000L, "2027-01-06")
        val controller: ActivityController<MainActivity> =
            Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            assertNotNull(controller.get())
            assertNotNull(repository.getDailyWorkDay(planned))
            assertTrue(repository.getDailyWorkDay(worked)!!.isPaid)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun version2DatabaseMigratesPreservingMonthlyDataAndReceipts() {
        repository.close()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        val dbFile = context.getDatabasePath(SalaryDbHelper.DATABASE_NAME)
        dbFile.parentFile.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        legacy.execSQL(
            "CREATE TABLE salary_profile (id INTEGER PRIMARY KEY CHECK(id = 1), " +
                "person_name TEXT NOT NULL DEFAULT '', first_expected_cents INTEGER NOT NULL DEFAULT 0, " +
                "second_expected_cents INTEGER NOT NULL DEFAULT 0, transport_daily_cents INTEGER NOT NULL DEFAULT 0, " +
                "reminder_hour INTEGER NOT NULL DEFAULT 9, reminder_minute INTEGER NOT NULL DEFAULT 0, " +
                "calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027', calendar_version INTEGER NOT NULL DEFAULT 1)"
        )
        legacy.execSQL("INSERT INTO salary_profile (id, person_name, transport_daily_cents) VALUES (1, 'Ana', 1000)")
        legacy.execSQL(
            "CREATE TABLE installment (id TEXT PRIMARY KEY NOT NULL, year INTEGER NOT NULL, " +
                "month INTEGER NOT NULL, sequence INTEGER NOT NULL, nominal_date TEXT NOT NULL, " +
                "due_date TEXT NOT NULL, expected_cents INTEGER NOT NULL, status TEXT NOT NULL, " +
                "actual_cents INTEGER, received_date TEXT, calendar_dataset_id TEXT NOT NULL, " +
                "calendar_version INTEGER NOT NULL, transport_week_start TEXT, " +
                "transport_week_business_days INTEGER NOT NULL DEFAULT 0, " +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0, " +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, UNIQUE(year, month, sequence))"
        )
        legacy.execSQL("CREATE INDEX installment_due_idx ON installment(status, due_date)")
        legacy.execSQL(
            "CREATE TABLE receipt (id TEXT PRIMARY KEY NOT NULL, installment_id TEXT NOT NULL " +
                "REFERENCES installment(id) ON DELETE CASCADE, display_name TEXT NOT NULL, mime_type TEXT NOT NULL, " +
                "relative_path TEXT NOT NULL UNIQUE, size_bytes INTEGER NOT NULL, " +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)"
        )
        legacy.execSQL(
            "CREATE TABLE reminder (id TEXT PRIMARY KEY NOT NULL, installment_id TEXT NOT NULL " +
                "REFERENCES installment(id) ON DELETE CASCADE, kind TEXT NOT NULL, trigger_at TEXT NOT NULL, " +
                "enabled INTEGER NOT NULL DEFAULT 1, UNIQUE(installment_id, kind))"
        )
        legacy.execSQL(
            "CREATE TABLE installment_absence (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE, " +
                "absence_date TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "UNIQUE(installment_id, absence_date))"
        )
        legacy.execSQL(
            "INSERT INTO installment (id, year, month, sequence, nominal_date, due_date, expected_cents, " +
                "status, calendar_dataset_id, calendar_version) VALUES " +
                "('profile-1-2027-01-1', 2027, 1, 1, '2027-01-15', '2027-01-15', 123456, 'RECEIVED', 'manaus-2027', 1)"
        )
        legacy.execSQL(
            "INSERT INTO receipt (id, installment_id, display_name, mime_type, relative_path, size_bytes) VALUES " +
                "('receipt-1', 'profile-1-2027-01-1', 'legacy.pdf', 'application/pdf', 'legacy.pdf', 10)"
        )
        legacy.setVersion(2)
        legacy.close()

        repository = SalaryRepository(context)
        val profile = repository.getProfile()
        assertEquals(WorkMode.MONTHLY, profile.workMode)
        assertEquals(0L, profile.dailyRateCents)
        assertEquals(1000L, profile.transportDailyCents)
        val legacyReceipt = repository.getReceipt("receipt-1")
        assertNotNull(legacyReceipt)
        assertEquals(repository.listInstallments().single().id, legacyReceipt!!.installmentId)
        assertNull(legacyReceipt.dailyPaymentId)
        assertEquals("legacy.pdf", legacyReceipt.relativePath)
        val dailyId = repository.addDailyWorkDay("2027-01-05", DailyWorkDay.PLANNED, 12000L, 1000L)
        assertEquals(DailyWorkDay.PLANNED, repository.getDailyWorkDay(dailyId)!!.status)
    }
}
