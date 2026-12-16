package br.com.salarycontroller.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import br.com.salarycontroller.data.SalaryRepository

class RestoreRemindersReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val repository = SalaryRepository(context)
        try {
            ReminderScheduler(context, repository).restoreEnabledReminders()
        } finally {
            repository.close()
        }
    }
}
