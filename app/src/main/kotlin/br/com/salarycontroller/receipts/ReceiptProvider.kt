package br.com.salarycontroller.receipts

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import br.com.salarycontroller.data.SalaryRepository
import java.io.FileNotFoundException

class ReceiptProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? {
        val repository = SalaryRepository(providerContext())
        return try {
            repository.getReceipt(lastPath(uri))?.mimeType
        } finally {
            repository.close()
        }
    }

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
        if ("r" != mode) throw FileNotFoundException("Read-only provider")
        val repository = SalaryRepository(providerContext())
        try {
            val file = ReceiptStore(providerContext(), repository).fileForId(lastPath(uri))
                ?: throw FileNotFoundException("Comprovante não encontrado.")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            repository.close()
        }
    }

    private fun providerContext(): Context =
        context ?: throw IllegalStateException("Provider not attached")

    private fun lastPath(uri: Uri): String {
        val id = uri.lastPathSegment
        if (id == null || !Regex("[0-9a-fA-F-]{36}").matches(id)) {
            throw IllegalArgumentException("Invalid receipt id")
        }
        return id
    }
}
