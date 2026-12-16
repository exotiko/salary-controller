package br.com.salarycontroller.updates

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/** Serves only the single verified update APK to Android's package installer. */
class UpdateProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? =
        if (isValidUri(uri)) MIME_TYPE else null

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("Read-only provider")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("Read-only provider")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        throw UnsupportedOperationException("Read-only provider")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (!isValidUri(uri)) throw FileNotFoundException("Atualização não encontrada.")
        if ("r" != mode) throw FileNotFoundException("Read-only provider")
        val file = updateFile(providerContext())
        if (!file.isFile) throw FileNotFoundException("Atualização não encontrada.")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun providerContext(): Context =
        context ?: throw IllegalStateException("Provider not attached")

    companion object {
        const val AUTHORITY = "br.com.salarycontroller.updates"
        const val MIME_TYPE = "application/vnd.android.package-archive"
        const val FILE_NAME = "pending-update.apk"

        fun contentUri(): Uri = Uri.Builder()
            .scheme("content")
            .authority(AUTHORITY)
            .appendPath(FILE_NAME)
            .build()

        fun updateFile(context: Context): File =
            File(File(context.applicationContext.cacheDir, "updates"), FILE_NAME)

        fun isValidUri(uri: Uri): Boolean =
            uri.scheme == "content" &&
                uri.authority == AUTHORITY &&
                uri.path == "/$FILE_NAME" &&
                uri.query == null &&
                uri.fragment == null
    }
}
