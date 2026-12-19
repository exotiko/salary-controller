package br.com.salarycontroller.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class ReminderSyncTest {
    private lateinit var context: Context
    private lateinit var repository: SalaryRepository
    private lateinit var planner: InstallmentPlanner

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        context.getSharedPreferences(SalaryDbHelper.STATE_PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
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

    private fun setupPlan(): String {
        val employeeId = repository.getActiveEmployeeId()
        repository.saveProfile("Ana", 10000L, 20000L, 1000L, 9, 0)
        val plan = planner.planMonth(2027, 4, 10000L, 20000L, 1000L, employeeId)[0]
        repository.syncPlannedInstallments(listOf(plan))
        repository.resetSyncQueueAfterBootstrap()
        return plan.id
    }

    @Test
    fun reminderScheduleIsQueuedAndRemoteReminderChangeRebuildsAlarmsQuietly() {
        val installmentId = setupPlan()
        val installment = repository.getInstallment(installmentId)!!
        val scheduler = ReminderScheduler(context, repository)
        scheduler.scheduleInstallment(installment, 9, 0)
        assertEquals(2, repository.listEnabledReminders().size)
        assertEquals(2, repository.listPendingOps().count { it.entityType == "reminder" })
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertEquals(2, Shadows.shadowOf(alarmManager).scheduledAlarms.size)

        repository.resetSyncQueueAfterBootstrap()
        val employeeId = repository.getActiveEmployeeId()
        val employeeRow = JSONObject()
            .put("id", employeeId).put("person_name", "Ana")
            .put("first_expected_cents", 10000).put("second_expected_cents", 20000)
            .put("transport_daily_cents", 1000).put("reminder_hour", 10).put("reminder_minute", 30)
            .put("calendar_dataset_id", "manaus-2027").put("calendar_version", 1)
            .put("work_mode", "MONTHLY").put("daily_rate_cents", 0)
            .put("created_at", "2026-01-01").put("updated_at", "2026-01-01").put("revision", 2)
        val dueRow = JSONObject()
            .put("id", "$installmentId:DUE_DATE").put("installment_id", installmentId)
            .put("kind", "DUE_DATE").put("trigger_at", "2027-04-15T14:30:00Z")
            .put("enabled", 1).put("revision", 3)
        val beforeRow = JSONObject()
            .put("id", "$installmentId:DAY_BEFORE").put("installment_id", installmentId)
            .put("kind", "DAY_BEFORE").put("trigger_at", "2027-04-14T14:30:00Z")
            .put("enabled", 1).put("revision", 4)
        val pull = JSONObject()
            .put("initialized", true).put("latestRevision", 4)
            .put("employees", JSONArray().put(employeeRow))
            .put("reminders", JSONArray().put(dueRow).put(beforeRow))
        repository.applyPulled(pull)
        assertEquals(10, repository.getEmployee(employeeId)!!.reminderHour)
        assertEquals(30, repository.getEmployee(employeeId)!!.reminderMinute)
        assertEquals("2027-04-15T14:30:00Z", repository.getReminder("$installmentId:DUE_DATE")!!.triggerAt)
        assertTrue(repository.listPendingOps().isEmpty())

        repository.withoutChangeCapture { scheduler.restoreEnabledReminders() }
        assertEquals(2, Shadows.shadowOf(alarmManager).scheduledAlarms.size)
        assertTrue(repository.listPendingOps().isEmpty())
    }

    @Test
    fun deniedNotificationPermissionKeepsLogicalReminderStateForSync() {
        Shadows.shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val installmentId = setupPlan()
        val installment = repository.getInstallment(installmentId)!!
        ReminderScheduler(context, repository).scheduleInstallment(installment, 9, 0)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(Shadows.shadowOf(alarmManager).scheduledAlarms.isEmpty())
        assertEquals(2, repository.listEnabledReminders().size)
        assertEquals(2, repository.listPendingOps().count { it.entityType == "reminder" })
    }

    @Test
    fun paymentCancellationDisablesLogicalRemindersAndQueuesCancellation() {
        val installmentId = setupPlan()
        val installment = repository.getInstallment(installmentId)!!
        val scheduler = ReminderScheduler(context, repository)
        scheduler.scheduleInstallment(installment, 9, 0)
        repository.resetSyncQueueAfterBootstrap()
        repository.markReceived(installmentId, 9500L, "2027-04-15")
        scheduler.cancelInstallment(installmentId)
        assertTrue(repository.listEnabledReminders().isEmpty())
        val reminderOps = repository.listPendingOps().filter { it.entityType == "reminder" }
        assertEquals(2, reminderOps.size)
        assertTrue(reminderOps.all { it.payload.optInt("enabled", -1) == 0 })
        assertFalse(
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .let { Shadows.shadowOf(it).scheduledAlarms.isNotEmpty() }
        )
    }
}
