package br.com.salarycontroller.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

sealed class UpdateInstallAction {
    data class OpenInstaller(val intent: Intent) : UpdateInstallAction()
    data class RequestInstallPermission(val intent: Intent) : UpdateInstallAction()
}

object UpdateInstaller {
    fun installerIntent(): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(UpdateProvider.contentUri(), UpdateProvider.MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun unknownSourcesSettingsIntent(packageName: String): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))

    fun resolveInstallAction(context: Context): UpdateInstallAction =
        resolveInstallAction(context.packageManager.canRequestPackageInstalls(), context.packageName)

    fun resolveInstallAction(
        canRequestPackageInstalls: Boolean,
        packageName: String
    ): UpdateInstallAction =
        if (canRequestPackageInstalls) {
            UpdateInstallAction.OpenInstaller(installerIntent())
        } else {
            UpdateInstallAction.RequestInstallPermission(unknownSourcesSettingsIntent(packageName))
        }
}
