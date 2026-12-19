package br.com.salarycontroller.data

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class EmployeeManagementTest {
    private lateinit var context: Context
    private lateinit var repository: SalaryRepository
    private lateinit var planner: InstallmentPlanner

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        context.getSharedPreferences("app_state", Context.MODE_PRIVATE).edit().clear().apply()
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
        context.getSharedPreferences("app_state", Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun addSecondEmployee(mode: String = WorkMode.MONTHLY): String =
        repository.addEmployee("Bia", 50000L, 60000L, 1000L, 8, 30, mode, 15000L)

    @Test
    fun addsSelectsEditsAndPersistsEmployees() {
        assertEquals(1, repository.listEmployees().size)
        val first = repository.getProfile().id
        assertTrue(first.isNotBlank())
        val second = addSecondEmployee(WorkMode.DAILY)
        repository.setActiveEmployee(second)
        assertEquals(2, repository.listEmployees().size)
        assertEquals("Bia", repository.getProfile().personName)
        assertEquals(WorkMode.DAILY, repository.getProfile().workMode)
        assertEquals(15000L, repository.getProfile().dailyRateCents)

        repository.saveEmployeeProfile(second, "Bia Souza", 51000L, 61000L, 1200L, 7, 45, WorkMode.DAILY, 16000L)
        repository.close()
        repository = SalaryRepository(context)
        assertEquals(second, repository.getActiveEmployeeId())
        val stored = repository.getEmployee(second)!!
        assertEquals("Bia Souza", stored.personName)
        assertEquals(1200L, stored.transportDailyCents)
        assertEquals(16000L, stored.dailyRateCents)
        assertEquals("", repository.getEmployee(first)!!.personName)
    }

    @Test
    fun isolatesMonthlyAndDailyDataByEmployee() {
        val first = repository.getActiveEmployeeId()
        val second = addSecondEmployee(WorkMode.DAILY)
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val firstPlans = planner.planMonth(2027, 4, 10000L, 20000L, 1000L, first)
        val secondPlans = planner.planMonth(2027, 4, 50000L, 60000L, 1000L, second)
        repository.syncPlannedInstallments(firstPlans)
        repository.syncPlannedInstallments(secondPlans)
        assertTrue(firstPlans[0].id.contains(first))
        assertTrue(secondPlans[0].id.contains(second))
        assertFalse(firstPlans[0].id == secondPlans[0].id)
        assertEquals(2, repository.listInstallments(first).size)
        assertEquals(2, repository.listInstallments(second).size)
        repository.setActiveEmployee(second)
        assertEquals(2, repository.listInstallments().size)
        assertTrue(repository.listInstallments().all { it.employeeId == second })

        val firstDay = repository.addDailyWorkDay(first, "2027-05-05", DailyWorkDay.WORKED, 10000L, 1000L)
        val secondDay = repository.addDailyWorkDay(second, "2027-05-05", DailyWorkDay.WORKED, 15000L, 1000L)
        assertEquals(listOf(firstDay), repository.listDailyWorkDays(first).map { it.id })
        assertEquals(listOf(secondDay), repository.listDailyWorkDays(second).map { it.id })
        assertEquals(1, repository.listDailyWorkDays().size)
        assertEquals(second, repository.listDailyWorkDays().first().employeeId)

        assertThrows(IllegalArgumentException::class.java) {
            repository.recordDailyPayment(second, listOf(firstDay), 11000L, "2027-05-05")
        }
        val payment = repository.recordDailyPayment(second, listOf(secondDay), 16000L, "2027-05-05")
        assertEquals(second, payment.employeeId)
        assertEquals(second, repository.getDailyPayment(payment.id)!!.employeeId)
        assertNull(repository.getDailyWorkDay(firstDay)!!.paymentId)
    }

    @Test
    fun snapshotsApplyOnlyToSelectedEmployee() {
        val first = repository.getActiveEmployeeId()
        val second = addSecondEmployee(WorkMode.DAILY)
        val firstDay = repository.addDailyWorkDay(first, "2027-06-01", DailyWorkDay.PLANNED, 10000L, 1000L)
        val secondDay = repository.addDailyWorkDay(second, "2027-06-01", DailyWorkDay.PLANNED, 15000L, 1000L)
        repository.updateOpenDailyWorkSnapshots(second, 20000L, 2000L)
        assertEquals(11000L, repository.getDailyWorkDay(firstDay)!!.expectedTotalCents)
        assertEquals(22000L, repository.getDailyWorkDay(secondDay)!!.expectedTotalCents)
    }

    @Test
    fun removesOnlyEmptyEmployeesAndBlocksLastOrHistory() {
        val first = repository.getActiveEmployeeId()
        assertThrows(IllegalArgumentException::class.java) { repository.deleteEmployee(first) }

        val empty = addSecondEmployee()
        repository.setActiveEmployee(empty)
        repository.deleteEmployee(empty)
        assertEquals(1, repository.listEmployees().size)
        assertEquals(first, repository.getActiveEmployeeId())

        val withHistory = addSecondEmployee()
        repository.addDailyWorkDay(withHistory, "2027-07-01", DailyWorkDay.PLANNED, 15000L, 1000L)
        assertThrows(IllegalArgumentException::class.java) { repository.deleteEmployee(withHistory) }
        assertNotNull(repository.getEmployee(withHistory))
    }

    @Test
    fun remindersUseEachInstallmentsEmployeeSettings() {
        val first = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 4, 10000L, 20000L, 1000L, first)[0]
        repository.syncPlannedInstallments(listOf(plan))
        val installment = repository.getInstallment(plan.id)!!
        val second = addSecondEmployee(WorkMode.DAILY)
        repository.setActiveEmployee(second)
        val scheduler = ReminderScheduler(context, repository)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        scheduler.scheduleInstallment(installment, 9, 0)
        assertEquals(2, Shadows.shadowOf(alarmManager).scheduledAlarms.size)
        assertEquals(2, repository.listEnabledReminders().size)
        scheduler.restoreEnabledReminders()
        assertEquals(2, Shadows.shadowOf(alarmManager).scheduledAlarms.size)
    }

    @Test
    fun version3DatabaseMigratesToEmployeeOnePreservingData() {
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
                "calendar_dataset_id TEXT NOT NULL DEFAULT 'manaus-2027', calendar_version INTEGER NOT NULL DEFAULT 1, " +
                "work_mode TEXT NOT NULL DEFAULT 'MONTHLY', daily_rate_cents INTEGER NOT NULL DEFAULT 0)"
        )
        legacy.execSQL(
            "INSERT INTO salary_profile (id, person_name, first_expected_cents, second_expected_cents, " +
                "transport_daily_cents, reminder_hour, reminder_minute, work_mode, daily_rate_cents) " +
                "VALUES (1, 'Ana', 10000, 20000, 1000, 9, 0, 'DAILY', 12000)"
        )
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
            "CREATE TABLE daily_work_day (id TEXT PRIMARY KEY NOT NULL, work_date TEXT NOT NULL UNIQUE, " +
                "status TEXT NOT NULL, daily_rate_cents INTEGER NOT NULL, " +
                "transport_daily_cents INTEGER NOT NULL DEFAULT 0, " +
                "created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)"
        )
        legacy.execSQL(
            "CREATE TABLE daily_payment (id TEXT PRIMARY KEY NOT NULL, actual_cents INTEGER NOT NULL, " +
                "received_date TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)"
        )
        legacy.execSQL(
            "CREATE TABLE daily_payment_day (payment_id TEXT NOT NULL REFERENCES daily_payment(id) ON DELETE CASCADE, " +
                "work_day_id TEXT NOT NULL UNIQUE REFERENCES daily_work_day(id) ON DELETE RESTRICT, " +
                "PRIMARY KEY(payment_id, work_day_id))"
        )
        legacy.execSQL(
            "CREATE TABLE receipt (id TEXT PRIMARY KEY NOT NULL, " +
                "installment_id TEXT REFERENCES installment(id) ON DELETE CASCADE, " +
                "daily_payment_id TEXT REFERENCES daily_payment(id) ON DELETE CASCADE, " +
                "display_name TEXT NOT NULL, mime_type TEXT NOT NULL, relative_path TEXT NOT NULL UNIQUE, " +
                "size_bytes INTEGER NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "CHECK((installment_id IS NULL) != (daily_payment_id IS NULL)))"
        )
        legacy.execSQL(
            "CREATE TABLE reminder (id TEXT PRIMARY KEY NOT NULL, " +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE, " +
                "kind TEXT NOT NULL, trigger_at TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, " +
                "UNIQUE(installment_id, kind))"
        )
        legacy.execSQL(
            "CREATE TABLE installment_absence (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "installment_id TEXT NOT NULL REFERENCES installment(id) ON DELETE CASCADE, " +
                "absence_date TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                "UNIQUE(installment_id, absence_date))"
        )
        legacy.execSQL(
            "INSERT INTO daily_work_day (id, work_date, status, daily_rate_cents, transport_daily_cents) " +
                "VALUES ('day-1', '2027-01-05', 'WORKED', 12000, 1000)"
        )
        legacy.execSQL(
            "INSERT INTO daily_payment (id, actual_cents, received_date) VALUES ('pay-1', 13000, '2027-01-05')"
        )
        legacy.execSQL("INSERT INTO daily_payment_day (payment_id, work_day_id) VALUES ('pay-1', 'day-1')")
        legacy.execSQL(
            "INSERT INTO receipt (id, daily_payment_id, display_name, mime_type, relative_path, size_bytes) " +
                "VALUES ('r-1', 'pay-1', 'daily.pdf', 'application/pdf', 'daily.pdf', 10)"
        )
        legacy.setVersion(3)
        legacy.close()

        repository = SalaryRepository(context)
        val migrated = repository.getProfile()
        assertTrue(migrated.id.isNotBlank())
        assertEquals("Ana", migrated.personName)
        assertEquals(WorkMode.DAILY, migrated.workMode)
        assertEquals(12000L, migrated.dailyRateCents)
        val day = repository.getDailyWorkDay("day-1")!!
        assertEquals(migrated.id, day.employeeId)
        assertTrue(day.isPaid)
        assertEquals("pay-1", day.paymentId)
        val receipt = repository.getReceipt("r-1")!!
        assertEquals("pay-1", receipt.dailyPaymentId)
        assertEquals(migrated.id, repository.getDailyPayment("pay-1")!!.employeeId)

        val second = addSecondEmployee(WorkMode.DAILY)
        val secondDay = repository.addDailyWorkDay(second, "2027-01-05", DailyWorkDay.PLANNED, 15000L, 1000L)
        assertEquals(2, repository.listEmployees().size)
        assertEquals(second, repository.getDailyWorkDay(secondDay)!!.employeeId)
        assertThrows(IllegalArgumentException::class.java) { repository.deleteEmployee(migrated.id) }
    }
}
