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
        if ("UNPAID" != installment.status) {
            cancelInstallment(installment.id)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            cancelInstallment(installment.id)
            return
        }
        val due = LocalDate.parse(installment.dueDate)
        schedule(installment.id, "DAY_BEFORE", due.minusDays(1), hour, minute)
        schedule(installment.id, "DUE_DATE", due, hour, minute)
    }

    fun cancelInstallment(installmentId: String) {
        for (kind in arrayOf("DAY_BEFORE", "DUE_DATE")) {
            val id = reminderId(installmentId, kind)
            cancelPendingIntent(id)
            repository.disableReminder(id)
        }
        repository.cancelReminders(installmentId)
    }

    fun restoreEnabledReminders() {
        val profile = repository.getProfile()
        val handled = HashSet<String>()
        for (record in repository.listEnabledReminders()) {
            if (!handled.add(record.installmentId)) continue
            val installment = repository.getInstallment(record.installmentId)
            if (installment == null || "UNPAID" != installment.status) {
                cancelInstallment(record.installmentId)
                continue
            }
            // Recompute the configured Manaus wall-clock time after reboot or device-zone changes.
            scheduleInstallment(installment, profile.reminderHour, profile.reminderMinute)
        }
    }

    private fun schedule(installmentId: String, kind: String, triggerDate: LocalDate, hour: Int, minute: Int) {
        val instant = LocalDateTime.of(triggerDate, LocalTime.of(hour, minute))
            .atZone(ZoneId.of("America/Manaus")).toInstant()
        val reminderId = reminderId(installmentId, kind)
        cancelPendingIntent(reminderId)
        if (!instant.isAfter(Instant.now())) {
            cancelPendingIntent(reminderId)
            repository.disableReminder(reminderId)
            return
        }
        repository.saveReminder(reminderId, installmentId, kind, instant.toString(), true)
        val record = repository.getReminder(reminderId)
        if (record != null) scheduleStored(record)
    }

    private fun scheduleStored(record: SalaryRepository.ReminderRecord) {
        val trigger: Instant = try {
            Instant.parse(record.triggerAt)
        } catch (e: Exception) {
            repository.disableReminder(record.id)
            return
        }
        if (!trigger.isAfter(Instant.now())) {
            cancelPendingIntent(record.id)
            repository.disableReminder(record.id)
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
