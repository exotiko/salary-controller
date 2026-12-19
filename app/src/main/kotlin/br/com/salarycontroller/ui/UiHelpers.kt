package br.com.salarycontroller.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import br.com.salarycontroller.R
import br.com.salarycontroller.data.WorkMode

@Composable
fun workModeLabel(workMode: String): String =
    stringResource(if (WorkMode.DAILY == workMode) R.string.work_mode_daily else R.string.work_mode_monthly)

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
