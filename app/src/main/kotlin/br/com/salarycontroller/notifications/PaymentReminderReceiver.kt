package br.com.salarycontroller.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import br.com.salarycontroller.MainActivity
import br.com.salarycontroller.data.SalaryRepository

class PaymentReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(EXTRA_REMINDER_ID) ?: return
        val installmentId = intent.getStringExtra(EXTRA_INSTALLMENT_ID) ?: return
        val kind = intent.getStringExtra(EXTRA_KIND) ?: return

        val repository = SalaryRepository(context)
        try {
            val reminder = repository.getReminder(reminderId)
            val installment = repository.getInstallment(installmentId)
            if (reminder == null || installment == null || "UNPAID" != installment.status) return
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Lembretes de salário",
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val content = PendingIntent.getActivity(
                context, installmentId.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = "Pagamento de salário"
            val body = if ("DUE_DATE" == kind) {
                "Parcela prevista para hoje (${installment.dueDate})"
            } else {
                "A parcela vence amanhã (${installment.dueDate})"
            }
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                Notification.Builder(context)
            }
            manager.notify(
                reminderId.hashCode(),
                builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title).setContentText(body).setAutoCancel(true).setContentIntent(content).build()
            )
            repository.disableReminder(reminderId)
        } finally {
            repository.close()
        }
    }

    companion object {
        internal const val EXTRA_REMINDER_ID = "reminder_id"
        internal const val EXTRA_INSTALLMENT_ID = "installment_id"
        internal const val EXTRA_KIND = "kind"
        private const val CHANNEL_ID = "salary-payment-reminders"
    }
}
