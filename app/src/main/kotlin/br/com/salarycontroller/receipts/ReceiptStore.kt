package br.com.salarycontroller.receipts

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import br.com.salarycontroller.data.SalaryRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

class ReceiptStore(context: Context, private val repository: SalaryRepository) {
    private val context: Context = context.applicationContext
    private val directory: File = File(this.context.filesDir, "receipts")

    @Throws(Exception::class)
    fun importReceipt(installmentId: String, source: Uri): Receipt =
        importReceipt(installmentId, null, source)

    @Throws(Exception::class)
    fun importDailyPaymentReceipt(paymentId: String, source: Uri): Receipt =
        importReceipt(null, paymentId, source)

    @Throws(Exception::class)
    private fun importReceipt(installmentId: String?, dailyPaymentId: String?, source: Uri): Receipt {
        val resolver = context.contentResolver
        val mime = resolver.getType(source)
        if (mime == null || !isSupportedMime(mime)) throw IllegalArgumentException("Escolha uma imagem ou um PDF.")
        val displayName = queryDisplayName(resolver, source)
        val input = resolver.openInputStream(source)
            ?: throw IllegalArgumentException("O arquivo selecionado não está disponível.")
        return input.use { importForOwner(installmentId, dailyPaymentId, displayName, mime, it) }
    }

    @Throws(Exception::class)
    fun importReceipt(installmentId: String, displayName: String, mime: String, source: InputStream): Receipt =
        importForOwner(installmentId, null, displayName, mime, source)

    @Throws(Exception::class)
    fun importDailyPaymentReceipt(
        paymentId: String,
        displayName: String,
        mime: String,
        source: InputStream
    ): Receipt = importForOwner(null, paymentId, displayName, mime, source)

    @Throws(Exception::class)
    private fun importForOwner(
        installmentId: String?,
        dailyPaymentId: String?,
        displayName: String,
        mime: String,
        source: InputStream
    ): Receipt {
        if (!isSupportedMime(mime)) throw IllegalArgumentException("Escolha uma imagem ou um PDF.")
        val extension = extensionFor(mime)
        val relative = UUID.randomUUID().toString() + extension
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Não foi possível criar a pasta privada de comprovantes.")
        }
        val destination = File(directory, relative)
        var copied = 0L
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            source.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(8192)
                    val signature = ByteArray(8)
                    var signatureLength = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        copied += read
                        if (copied > MAX_BYTES) throw IllegalArgumentException("O comprovante deve ter até 15 MB.")
                        if (signatureLength < signature.size) {
                            val take = minOf(read, signature.size - signatureLength)
                            System.arraycopy(buffer, 0, signature, signatureLength, take)
                            signatureLength += take
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                    if (copied == 0L || !matchesSignature(mime, signature, signatureLength)) {
                        throw IllegalArgumentException("O conteúdo não corresponde ao formato de imagem/PDF declarado.")
                    }
                }
            }
        } catch (e: Exception) {
            if (destination.exists()) destination.delete()
            throw e
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val id = try {
            if (installmentId != null) {
                repository.insertReceipt(installmentId, displayName, mime, relative, copied, hash)
            } else {
                repository.insertDailyPaymentReceipt(
                    dailyPaymentId ?: throw IllegalArgumentException("Pagamento inválido."),
                    displayName, mime, relative, copied, hash
                )
            }
        } catch (e: Exception) {
            destination.delete()
            throw e
        }
        return Receipt(id, installmentId, dailyPaymentId, displayName, mime, relative, copied, hash, "LOCAL")
    }

    fun list(installmentId: String): List<Receipt> {
        val result = ArrayList<Receipt>()
        for (r in repository.listReceipts(installmentId)) result.add(fromRecord(r))
        return result
    }

    fun listForDailyPayment(paymentId: String): List<Receipt> {
        val result = ArrayList<Receipt>()
        for (r in repository.listDailyPaymentReceipts(paymentId)) result.add(fromRecord(r))
        return result
    }

    fun contentUri(receipt: Receipt): Uri =
        Uri.parse("content://br.com.salarycontroller.receipts/" + receipt.id)

    fun remove(receipt: Receipt) {
        val removed = repository.deleteReceipt(receipt.id) ?: return
        val file = File(directory, removed.relativePath)
        if (file.parentFile == directory) file.delete()
    }

    fun fileForId(id: String): File? {
        val record = repository.getReceipt(id) ?: return null
        val file = File(directory, record.relativePath)
        return if (file.parentFile == directory && file.isFile) file else null
    }

    internal fun recordForId(id: String): SalaryRepository.ReceiptRecord? = repository.getReceipt(id)

    class Receipt internal constructor(
        @JvmField val id: String,
        @JvmField val installmentId: String?,
        @JvmField val dailyPaymentId: String?,
        @JvmField val displayName: String,
        @JvmField val mimeType: String,
        @JvmField val relativePath: String,
        @JvmField val sizeBytes: Long,
        @JvmField val contentSha256: String = "",
        @JvmField val blobState: String = "LOCAL"
    )

    companion object {
        private const val MAX_BYTES = 15L * 1024L * 1024L

        @JvmStatic
        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        @JvmStatic
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(bytes).joinToString("") { "%02x".format(it) }
        }

        private fun fromRecord(r: SalaryRepository.ReceiptRecord): Receipt =
            Receipt(
                r.id, r.installmentId, r.dailyPaymentId, r.displayName, r.mimeType,
                r.relativePath, r.sizeBytes, r.contentSha256, r.blobState
            )

        @JvmStatic
        fun isSupportedMime(mime: String?): Boolean {
            if (mime == null) return false
            val normalized = mime.lowercase(Locale.ROOT)
            return "application/pdf" == normalized ||
                "image/jpeg" == normalized ||
                "image/png" == normalized ||
                "image/gif" == normalized ||
                "image/webp" == normalized
        }

        private fun extensionFor(mime: String): String {
            if ("application/pdf".equals(mime, ignoreCase = true)) return ".pdf"
            val lower = mime.lowercase(Locale.ROOT)
            if (lower.contains("png")) return ".png"
            if (lower.contains("webp")) return ".webp"
            if (lower.contains("gif")) return ".gif"
            return ".jpg"
        }

        @JvmStatic
        fun matchesSignature(mime: String?, bytes: ByteArray, length: Int): Boolean {
            if ("application/pdf".equals(mime, ignoreCase = true)) {
                return length >= 5 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
                    bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte() && bytes[4] == '-'.code.toByte()
            }
            if (mime == null || !mime.lowercase(Locale.ROOT).startsWith("image/")) return false
            val png = length >= 8 && (bytes[0].toInt() and 0xFF) == 0x89 && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
            val jpeg = length >= 3 && (bytes[0].toInt() and 0xFF) == 0xFF &&
                (bytes[1].toInt() and 0xFF) == 0xD8 && (bytes[2].toInt() and 0xFF) == 0xFF
            val gif = length >= 6 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte()
            val webp = length >= 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            return png || jpeg || gif || webp
        }

        private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String {
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) return cursor.getString(index) ?: "Comprovante"
                    }
                }
            } catch (ignored: Exception) {
            }
            return "Comprovante"
        }
    }
}
