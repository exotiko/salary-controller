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
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SalaryRepositoryTest {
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

    @Test
    fun profileStoresIntegerCentavosAndReminderTime() {
        repository.saveProfile("Ana", 123456L, 98765L, 1000L, 8, 30)
        val profile = repository.getProfile()
        assertEquals("Ana", profile.personName)
        assertEquals(123456L, profile.firstExpectedCents)
        assertEquals(98765L, profile.secondExpectedCents)
        assertEquals(1000L, profile.transportDailyCents)
        assertEquals(8, profile.reminderHour)
        assertEquals(30, profile.reminderMinute)
        assertEquals("manaus-2027", profile.calendarDatasetId)
    }

    @Test
    fun profileAndPaymentPersistAcrossRepositoryReopen() {
        repository.saveProfile("Ana", 12345L, 67890L, 1000L, 8, 15)
        val plan = planMonth(2027, 4, 12345L, 67890L, 1000L)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.close()
        repository = SalaryRepository(context)
        assertEquals("Ana", repository.getProfile().personName)
        assertEquals(12345L, repository.getInstallment(plan.id)!!.expectedCents)
    }

    @Test
    fun installmentGenerationIsIdempotentAndReceivedHistoryIsPreserved() {
        val april = planMonth(2027, 4, 10000L, 20000L, 1000L)
        repository.syncPlannedInstallments(april)
        repository.syncPlannedInstallments(april)
        assertEquals(2, repository.listInstallments().size)

        val first = repository.getInstallment(april[0].id)
        assertNotNull(first)
        val firstId = first!!.id
        repository.markReceived(firstId, 9500L, "2027-04-15")
        repository.syncPlannedInstallments(planMonth(2027, 4, 50000L, 70000L, 1000L))

        val preserved = repository.getInstallment(firstId)!!
        assertEquals("RECEIVED", preserved.status)
        assertEquals(9500L, preserved.actualCents)
        assertEquals(10000L, preserved.expectedCents)
        assertEquals("2027-04-15", preserved.receivedDate)

        val unpaidSecond = repository.getInstallment(april[1].id)!!
        assertEquals("UNPAID", unpaidSecond.status)
        assertEquals(70000L, unpaidSecond.expectedCents)
    }

    @Test
    fun changedExpectedAmountsUpdateOnlyUnpaidSnapshots() {
        val april = planMonth(2027, 4, 10000L, 20000L, 1000L)
        repository.syncPlannedInstallments(april)
        repository.markReceived(april[0].id, 11000L, "2027-04-15")
        repository.syncPlannedInstallments(planMonth(2027, 4, 30000L, 40000L, 1000L))
        assertEquals(10000L, repository.getInstallment(april[0].id)!!.expectedCents)
        assertEquals(40000L, repository.getInstallment(april[1].id)!!.expectedCents)
    }

    @Test
    fun profileChangeDoesNotCreateMissingPastInstallments() {
        val april = planMonth(2027, 4, 10000L, 20000L, 1000L)
        repository.syncPlannedInstallments(listOf(april[1]))
        repository.syncPlannedInstallments(planMonth(2027, 4, 30000L, 40000L, 1000L), LocalDate.of(2027, 4, 20))
        assertNull(repository.getInstallment(april[0].id))
        assertEquals(40000L, repository.getInstallment(april[1].id)!!.expectedCents)
    }

    @Test
    fun paymentReceiptStateCanBeCorrected() {
        val plan = planMonth(2027, 4, 10000L, 20000L, 1000L)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.markReceived(plan.id, 9000L, "2027-04-16")
        repository.markUnpaid(plan.id)
        val corrected = repository.getInstallment(plan.id)!!
        assertEquals("UNPAID", corrected.status)
        assertNull(corrected.actualCents)
        assertNull(corrected.receivedDate)
    }

    @Test
    fun remindersAreUniquePerInstallmentAndCanBeCancelled() {
        val plan = planMonth(2027, 4, 10000L, 20000L, 1000L)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.saveReminder(plan.id + ":DUE_DATE", plan.id, "DUE_DATE", "2027-04-15T12:00:00Z", true)
        repository.saveReminder(plan.id + ":DUE_DATE", plan.id, "DUE_DATE", "2027-04-15T13:00:00Z", true)
        assertEquals(1, repository.listEnabledReminders().size)
        repository.markReceived(plan.id, 10000L, "2027-04-15")
        assertTrue(repository.listEnabledReminders().isEmpty())
    }

    @Test
    fun reminderIdentityIsStablePerInstallmentAndKind() {
        val plan = planMonth(2027, 4, 10000L, 20000L, 1000L)[0]
        val first = ReminderScheduler.reminderId(plan.id, "DAY_BEFORE")
        val second = ReminderScheduler.reminderId(plan.id, "DUE_DATE")
        assertEquals(first, ReminderScheduler.reminderId(plan.id, "DAY_BEFORE"))
        assertFalse(first == second)
    }

    @Test
    fun schedulerReplacesDuplicateAlarmsAndCancelsAfterPayment() {
        repository.saveProfile("", 10000L, 20000L, 1000L, 10, 30)
        val plan = planMonth(2027, 4, 10000L, 20000L, 1000L)[0]
        repository.syncPlannedInstallments(listOf(plan))
        val installment = repository.getInstallment(plan.id)!!
        val scheduler = ReminderScheduler(context, repository)
        scheduler.scheduleInstallment(installment, 9, 0)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val firstCount = Shadows.shadowOf(alarmManager).scheduledAlarms.size
        scheduler.scheduleInstallment(installment, 10, 30)
        val secondCount = Shadows.shadowOf(alarmManager).scheduledAlarms.size
        assertEquals(2, firstCount)
        assertEquals(2, secondCount)
        val dayBeforeId = ReminderScheduler.reminderId(installment.id, "DAY_BEFORE")
        val dueDateId = ReminderScheduler.reminderId(installment.id, "DUE_DATE")
        val dayBeforeTrigger = repository.getReminder(dayBeforeId)!!.triggerAt
        val dueDateTrigger = repository.getReminder(dueDateId)!!.triggerAt
        val originalZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            scheduler.restoreEnabledReminders()
            assertEquals(2, Shadows.shadowOf(alarmManager).scheduledAlarms.size)
            assertEquals(dayBeforeTrigger, repository.getReminder(dayBeforeId)!!.triggerAt)
            assertEquals(dueDateTrigger, repository.getReminder(dueDateId)!!.triggerAt)
            assertTrue(dayBeforeTrigger.contains("T14:30:00Z"))
            assertTrue(dueDateTrigger.contains("T14:30:00Z"))
        } finally {
            TimeZone.setDefault(originalZone)
        }
        repository.markReceived(installment.id, 10000L, "2027-04-15")
        scheduler.cancelInstallment(installment.id)
        assertTrue(Shadows.shadowOf(alarmManager).scheduledAlarms.isEmpty())
    }

    @Test
    @Config(sdk = [26])
    fun reminderSchedulingWorksAtMinimumSupportedAndroidApi() {
        val plan = planMonth(2027, 4, 10000L, 20000L, 1000L)[0]
        repository.syncPlannedInstallments(listOf(plan))
        val installment = repository.getInstallment(plan.id)!!
        ReminderScheduler(context, repository).scheduleInstallment(installment, 9, 0)
        assertEquals(
            2,
            Shadows.shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).scheduledAlarms.size
        )
        assertEquals(2, repository.listEnabledReminders().size)
    }

    @Test
    fun deniedNotificationPermissionDoesNotScheduleAlarms() {
        Shadows.shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val plan = planMonth(2027, 4, 10000L, 20000L, 1000L)[0]
        repository.syncPlannedInstallments(listOf(plan))
        val installment = repository.getInstallment(plan.id)!!
        ReminderScheduler(context, repository).scheduleInstallment(installment, 9, 0)
        assertTrue(
            Shadows.shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .scheduledAlarms.isEmpty()
        )
        // Logical reminder state is shared/synced; local notification permission does not cancel it.
        assertEquals(2, repository.listEnabledReminders().size)
    }

    @Test
    fun activityStartsWhenNotificationPermissionIsDenied() {
        Shadows.shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val controller: ActivityController<MainActivity> =
            Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            assertNotNull(controller.get())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun invalidAmountsAreRejected() {
        try {
            repository.saveProfile("", -1L, 200L, 0L, 9, 0)
            assertFalse("Expected negative amount rejection", true)
        } catch (expected: IllegalArgumentException) {
        }
        assertThrows(IllegalArgumentException::class.java) {
            repository.saveProfile("", 100L, 200L, -1L, 9, 0)
        }
    }

    @Test
    fun transportSnapshotAndAbsencesReduceTransportOnly() {
        val plan = planMonth(2027, 5, 10000L, 20000L, 1000L)[1]
        repository.syncPlannedInstallments(listOf(plan))
        val stored = repository.getInstallment(plan.id)!!
        assertEquals("2027-05-16", stored.transportWeekStart)
        assertEquals(9, stored.transportWeekBusinessDays)
        assertEquals(1000L, stored.transportDailyCents)
        assertEquals(0, stored.absenceCount)
        assertEquals(
            9000L,
            InstallmentPlanner.transportCents(
                stored.transportWeekBusinessDays, stored.absenceCount, stored.transportDailyCents
            )
        )

        repository.addAbsence(plan.id, "2027-05-25")
        val withAbsence = repository.getInstallment(plan.id)!!
        assertEquals(1, withAbsence.absenceCount)
        assertEquals(20000L, withAbsence.expectedCents)
        assertEquals(
            8000L,
            InstallmentPlanner.transportCents(
                withAbsence.transportWeekBusinessDays, withAbsence.absenceCount, withAbsence.transportDailyCents
            )
        )
        assertEquals(listOf("2027-05-25"), repository.listAbsenceDates(plan.id))

        repository.removeAbsence(plan.id, "2027-05-25")
        assertEquals(0, repository.getInstallment(plan.id)!!.absenceCount)
    }

    @Test
    fun absencesAreLimitedToUnpaidInstallmentsAndPaymentPeriod() {
        val plan = planMonth(2027, 5, 10000L, 20000L, 1000L)[1]
        repository.syncPlannedInstallments(listOf(plan))

        assertThrows(IllegalArgumentException::class.java) { repository.addAbsence(plan.id, "2027-06-01") }
        assertThrows(IllegalArgumentException::class.java) { repository.addAbsence(plan.id, "2027-05-15") }
        assertEquals(0, repository.getInstallment(plan.id)!!.absenceCount)

        repository.addAbsence(plan.id, "2027-05-24")
        assertThrows(RuntimeException::class.java) { repository.addAbsence(plan.id, "2027-05-24") }

        repository.markReceived(plan.id, 20000L, "2027-05-26")
        assertThrows(IllegalStateException::class.java) { repository.addAbsence(plan.id, "2027-05-25") }
        assertThrows(IllegalStateException::class.java) { repository.removeAbsence(plan.id, "2027-05-24") }
    }

    @Test
    fun transportSnapshotKeepsReceivedValueWhileUnpaidInstallmentsFollowProfile() {
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val april = planMonth(2027, 4, 10000L, 20000L, 1000L)
        repository.syncPlannedInstallments(april)
        repository.markReceived(april[0].id, 10000L, "2027-04-15")
        repository.syncPlannedInstallments(planMonth(2027, 4, 10000L, 20000L, 1200L))
        assertEquals(1000L, repository.getInstallment(april[0].id)!!.transportDailyCents)
        assertEquals(1200L, repository.getInstallment(april[1].id)!!.transportDailyCents)
    }

    @Test
    fun version1DatabaseMigratesAdditively() {
        repository.close()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        val dbFile = context.getDatabasePath(SalaryDbHelper.DATABASE_NAME)
        dbFile.parentFile.mkdirs()
        val legacy = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        legacy.execSQL(
            "CREATE TABLE salary_profile (id INTEGER PRIMARY KEY CHECK(id = 1), " +
                "person_name TEXT NOT NULL DEFAULT '', first_expected_cents INTEGER NOT NULL DEFAULT 0, " +
                "second_expected_cents INTEGER NOT NULL DEFAULT 0, reminder_hour INTEGER NOT NULL DEFAULT 9, " +
                "reminder_minute INTEGER NOT NULL DEFAULT 0, calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027', " +
                "calendar_version INTEGER NOT NULL DEFAULT 1)"
        )
        legacy.execSQL("INSERT INTO salary_profile (id) VALUES (1)")
        legacy.execSQL(
            "CREATE TABLE installment (id TEXT PRIMARY KEY NOT NULL, year INTEGER NOT NULL, " +
                "month INTEGER NOT NULL, sequence INTEGER NOT NULL, nominal_date TEXT NOT NULL, " +
                "due_date TEXT NOT NULL, expected_cents INTEGER NOT NULL, status TEXT NOT NULL, " +
                "actual_cents INTEGER, received_date TEXT, calendar_dataset_id TEXT NOT NULL, " +
                "calendar_version INTEGER NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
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
            "INSERT INTO installment (id, year, month, sequence, nominal_date, due_date, expected_cents, " +
                "status, calendar_dataset_id, calendar_version) VALUES " +
                "('profile-1-2027-01-1', 2027, 1, 1, '2027-01-15', '2027-01-15', 123456, 'RECEIVED', 'manaus-2027', 1)"
        )
        legacy.setVersion(1)
        legacy.close()

        repository = SalaryRepository(context)
        assertEquals(0L, repository.getProfile().transportDailyCents)
        val migrated = repository.listInstallments().single()
        val migratedInstallment = migrated
        assertEquals(123456L, migratedInstallment.expectedCents)
        assertEquals(0, migratedInstallment.transportWeekBusinessDays)
        assertEquals(0L, migratedInstallment.transportDailyCents)
        assertEquals(0, migratedInstallment.absenceCount)
    }
}
