package br.com.salarycontroller.sync

import br.com.salarycontroller.receipts.ReceiptStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class PairingResponse(
    @JvmField val token: String,
    @JvmField val deviceId: String,
    @JvmField val initialized: Boolean,
    @JvmField val serverId: String = ""
)

data class PairingCodeResponse(
    @JvmField val code: String,
    @JvmField val expiresInSeconds: Int
)

class SyncHttpException(
    @JvmField val statusCode: Int,
    message: String
) : IOException(message)

interface SyncApi {
    @Throws(IOException::class)
    fun pair(code: String, deviceLabel: String): PairingResponse

    @Throws(IOException::class)
    fun requestPairingCode(token: String): PairingCodeResponse

    @Throws(IOException::class)
    fun bootstrap(token: String, snapshot: JSONObject): JSONObject

    @Throws(IOException::class)
    fun push(token: String, ops: JSONArray): JSONObject

    @Throws(IOException::class)
    fun pull(token: String, since: Long): JSONObject

    @Throws(IOException::class)
    fun uploadReceipt(token: String, sha256: String, mimeType: String, file: File): JSONObject

    @Throws(IOException::class)
    fun downloadReceipt(token: String, sha256: String, destination: File): File
}

class SyncClient(private val baseUrl: String) : SyncApi {
    override fun pair(code: String, deviceLabel: String): PairingResponse {
        val body = JSONObject()
            .put("code", code)
            .put("device_label", deviceLabel)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val response = JSONObject(
            execute(
                "POST",
                "/sync/pair",
                body,
                emptyMap(),
                connectTimeoutMs = PAIR_CONNECT_TIMEOUT_MS,
                readTimeoutMs = PAIR_READ_TIMEOUT_MS
            ).toString(Charsets.UTF_8)
        )
        return PairingResponse(
            response.getString("token"),
            response.getString("deviceId"),
            response.optBoolean("initialized", false),
            response.optString("serverId", "").trim()
        )
    }

    override fun requestPairingCode(token: String): PairingCodeResponse {
        val response = JSONObject(
            execute(
                "POST",
                "/sync/pairing-code",
                ByteArray(0),
                mapOf("Authorization" to "Bearer $token")
            ).toString(Charsets.UTF_8)
        )
        return PairingCodeResponse(
            response.getString("code"),
            response.optInt("expiresInSeconds", 600)
        )
    }

    override fun bootstrap(token: String, snapshot: JSONObject): JSONObject {
        val response = execute(
            "POST", "/sync/bootstrap",
            snapshot.toString().toByteArray(Charsets.UTF_8),
            mapOf("Authorization" to "Bearer $token")
        )
        return JSONObject(response.toString(Charsets.UTF_8))
    }

    override fun push(token: String, ops: JSONArray): JSONObject {
        val body = JSONObject().put("ops", ops).toString().toByteArray(Charsets.UTF_8)
        val response = execute(
            "POST", "/sync/push", body,
            mapOf("Authorization" to "Bearer $token")
        )
        return JSONObject(response.toString(Charsets.UTF_8))
    }

    override fun pull(token: String, since: Long): JSONObject {
        val response = execute(
            "GET", "/sync/pull?since=$since", null,
            mapOf("Authorization" to "Bearer $token")
        )
        return JSONObject(response.toString(Charsets.UTF_8))
    }

    override fun uploadReceipt(token: String, sha256: String, mimeType: String, file: File): JSONObject {
        if (!file.isFile) throw IOException("Comprovante local não encontrado.")
        val length = file.length()
        if (length <= 0 || length > MAX_RECEIPT_BYTES) throw IOException("Comprovante inválido.")
        val connection = open("/sync/receipts/$sha256")
        try {
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setRequestProperty("X-Receipt-Mime", mimeType)
            connection.setFixedLengthStreamingMode(length)
            FileInputStream(file).use { input ->
                connection.outputStream.use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            return readJsonResponse(connection)
        } finally {
            connection.disconnect()
        }
    }

    override fun downloadReceipt(token: String, sha256: String, destination: File): File {
        val parent = destination.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Não foi possível criar a pasta de comprovantes.")
        }
        val temp = File(destination.parentFile, destination.name + ".part")
        if (temp.exists()) temp.delete()
        val connection = open("/sync/receipts/$sha256")
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Authorization", "Bearer $token")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw httpError(connection, code)
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            try {
                connection.inputStream.use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > MAX_RECEIPT_BYTES) throw IOException("Comprovante grande demais.")
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                        output.fd.sync()
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(sha256, ignoreCase = true)) {
                    throw IOException("O SHA-256 do comprovante não corresponde ao esperado.")
                }
                if (destination.exists()) destination.delete()
                if (!temp.renameTo(destination)) {
                    temp.copyTo(destination, overwrite = true)
                    temp.delete()
                }
                return destination
            } catch (e: Exception) {
                if (temp.exists()) temp.delete()
                throw e
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun execute(
        method: String,
        path: String,
        body: ByteArray?,
        headers: Map<String, String>,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS
    ): ByteArray {
        val connection = open(path, connectTimeoutMs, readTimeoutMs)
        try {
            connection.requestMethod = method
            connection.setRequestProperty("Accept", "application/json")
            for ((key, value) in headers) connection.setRequestProperty(key, value)
            if (body != null) {
                if (body.size > MAX_JSON_REQUEST_BYTES) throw IOException("Requisição grande demais.")
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw httpError(connection, code)
            return readLimited(connection.inputStream, MAX_JSON_RESPONSE_BYTES)
        } finally {
            connection.disconnect()
        }
    }

    private fun readJsonResponse(connection: HttpURLConnection): JSONObject {
        val code = connection.responseCode
        if (code !in 200..299) throw httpError(connection, code)
        val bytes = readLimited(connection.inputStream, MAX_JSON_RESPONSE_BYTES)
        if (bytes.isEmpty()) return JSONObject()
        return JSONObject(String(bytes, Charsets.UTF_8))
    }

    private fun open(
        path: String,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS
    ): HttpURLConnection {
        val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        return connection
    }

    private fun httpError(connection: HttpURLConnection, code: Int): SyncHttpException {
        var detail = "HTTP $code"
        try {
            val err = connection.errorStream
            if (err != null) {
                val bytes = readLimited(err, MAX_ERROR_BYTES)
                if (bytes.isNotEmpty()) {
                    val text = String(bytes, Charsets.UTF_8)
                    val json = try {
                        JSONObject(text)
                    } catch (e: Exception) {
                        null
                    }
                    detail = json?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: json?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: text.trim()
                }
            }
        } catch (ignored: Exception) {
        }
        return SyncHttpException(code, detail)
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer)
                if (read == -1) break
                if (output.size() + read > limit) throw IOException("Resposta do servidor grande demais.")
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }

    companion object {
        const val MAX_RECEIPT_BYTES = 15L * 1024L * 1024L
        private const val MAX_JSON_RESPONSE_BYTES = 16 * 1024 * 1024
        private const val MAX_JSON_REQUEST_BYTES = 16 * 1024 * 1024
        private const val MAX_ERROR_BYTES = 64 * 1024
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val PAIR_CONNECT_TIMEOUT_MS = 2_000
        private const val PAIR_READ_TIMEOUT_MS = 5_000
    }
}
