package br.com.salarycontroller.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import br.com.salarycontroller.data.Installment
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.data.WorkMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.HashSet

class ReminderScheduler(context: Context, private val repository: SalaryRepository) {
    private val context: Context = context.applicationContext
    private val alarms =
        this.context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun scheduleInstallment(installment: Installment, hour: Int, minute: Int) {
        val employee = repository.getEmployee(installment.employeeId)
        if ("UNPAID" != installment.status || employee == null || WorkMode.MONTHLY != employee.workMode) {
            cancelInstallment(installment.id)
            return
        }
        val due = LocalDate.parse(installment.dueDate)
        schedule(installment.id, "DAY_BEFORE", due.minusDays(1), hour, minute)
        schedule(installment.id, "DUE_DATE", due, hour, minute)
    }

    fun cancelInstallment(installmentId: String) {
        for (kind in arrayOf("DAY_BEFORE", "DUE_DATE")) {
            cancelPendingIntent(reminderId(installmentId, kind))
        }
        repository.cancelReminders(installmentId)
    }

    fun restoreEnabledReminders() {
        val handled = HashSet<String>()
        for (record in repository.listEnabledReminders()) {
            if (!handled.add(record.installmentId)) continue
            val installment = repository.getInstallment(record.installmentId)
            val employee = installment?.let { repository.getEmployee(it.employeeId) }
            if (installment == null || "UNPAID" != installment.status || employee == null ||
                WorkMode.MONTHLY != employee.workMode
            ) {
                cancelInstallment(record.installmentId)
                continue
            }
            // Recompute the configured Manaus wall-clock time after reboot or device-zone changes.
            scheduleInstallment(installment, employee.reminderHour, employee.reminderMinute)
        }
    }

    private fun schedule(installmentId: String, kind: String, triggerDate: LocalDate, hour: Int, minute: Int) {
        val instant = LocalDateTime.of(triggerDate, LocalTime.of(hour, minute))
            .atZone(ZoneId.of("America/Manaus")).toInstant()
        val reminderId = reminderId(installmentId, kind)
        cancelPendingIntent(reminderId)
        // Logical reminder state is shared/synced and is not mutated by device-local
        // notification permission or by the device clock passing a trigger time.
        repository.saveReminder(reminderId, installmentId, kind, instant.toString(), true)
        if (!hasNotificationPermission()) return
        if (!instant.isAfter(Instant.now())) return
        val record = repository.getReminder(reminderId)
        if (record != null) scheduleStored(record)
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun scheduleStored(record: SalaryRepository.ReminderRecord) {
        val trigger: Instant = try {
            Instant.parse(record.triggerAt)
        } catch (e: Exception) {
            return
        }
        if (!trigger.isAfter(Instant.now())) {
            cancelPendingIntent(record.id)
            return
        }
        val pending = pendingIntent(record)
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger.toEpochMilli(), pending)
    }

    private fun cancelPendingIntent(id: String) {
        val intent = Intent(context, PaymentReminderReceiver::class.java).setAction(id)
        val pending = PendingIntent.getBroadcast(
            context, id.hashCode(), intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pending != null) {
            alarms.cancel(pending)
            pending.cancel()
        }
    }

    private fun pendingIntent(record: SalaryRepository.ReminderRecord): PendingIntent {
        val intent = Intent(context, PaymentReminderReceiver::class.java)
            .setAction(record.id)
            .putExtra(PaymentReminderReceiver.EXTRA_REMINDER_ID, record.id)
            .putExtra(PaymentReminderReceiver.EXTRA_INSTALLMENT_ID, record.installmentId)
            .putExtra(PaymentReminderReceiver.EXTRA_KIND, record.kind)
        return PendingIntent.getBroadcast(
            context, record.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        @JvmStatic
        fun reminderId(installmentId: String, kind: String): String = "$installmentId:$kind"
    }
}
