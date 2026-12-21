package br.com.salarycontroller.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files

class SyncClientTest {
    private var server: TestSyncServer? = null
    private val tempFiles = ArrayList<File>()

    @After
    fun tearDown() {
        server?.close()
        tempFiles.forEach { it.delete() }
    }

    @Test
    fun pairPushPullBootstrapAndAuthHeadersUseExpectedContract() {
        val requests = ArrayList<RecordedRequest>()
        val local = TestSyncServer { request ->
            requests.add(request)
            when {
                request.method == "POST" && request.path == "/sync/pair" -> {
                    val body = JSONObject(String(request.body, Charsets.UTF_8))
                    assertEquals("123456", body.getString("code"))
                    assertEquals("Celular A", body.getString("device_label"))
                    Response(200, """{"token":"tok","deviceId":"dev-1","initialized":false,"serverId":"server-1"}""".toByteArray())
                }
                request.method == "POST" && request.path == "/sync/pairing-code" -> {
                    assertEquals("Bearer tok", request.headers["authorization"])
                    Response(200, """{"code":"654321","expiresInSeconds":600}""".toByteArray())
                }
                request.method == "POST" && request.path == "/sync/bootstrap" -> {
                    assertEquals("Bearer tok", request.headers["authorization"])
                    Response(200, """{"initialized":true,"latestRevision":3}""".toByteArray())
                }
                request.method == "POST" && request.path == "/sync/push" -> {
                    assertEquals("Bearer tok", request.headers["authorization"])
                    val ops = JSONObject(String(request.body, Charsets.UTF_8)).getJSONArray("ops")
                    assertEquals("op-1", ops.getJSONObject(0).getString("op_id"))
                    Response(200, """{"results":[{"op_id":"op-1","status":"accepted","revision":4}]}""".toByteArray())
                }
                request.method == "GET" && request.path.startsWith("/sync/pull?since=") -> {
                    assertEquals("Bearer tok", request.headers["authorization"])
                    assertTrue(request.path.endsWith("since=3"))
                    Response(200, """{"initialized":true,"latestRevision":5,"employees":[]}""".toByteArray())
                }
                else -> Response(404, "not found".toByteArray())
            }
        }
        server = local
        val client = SyncClient("http://127.0.0.1:${local.port}")

        val pairing = client.pair("123456", "Celular A")
        assertEquals("tok", pairing.token)
        assertEquals("dev-1", pairing.deviceId)
        assertFalse(pairing.initialized)
        assertEquals("server-1", pairing.serverId)

        val pairingCode = client.requestPairingCode("tok")
        assertEquals("654321", pairingCode.code)
        assertEquals(600, pairingCode.expiresInSeconds)

        val bootstrap = client.bootstrap("tok", JSONObject().put("employees", JSONArray()))
        assertEquals(3L, bootstrap.getLong("latestRevision"))

        val ops = JSONArray().put(
            JSONObject().put("op_id", "op-1").put("entity_type", "employee").put("entity_id", "e1")
                .put("operation", "upsert").put("base_revision", 0).put("field_keys", JSONArray())
                .put("payload", JSONObject())
        )
        val push = client.push("tok", ops)
        assertEquals("accepted", push.getJSONArray("results").getJSONObject(0).getString("status"))

        val pull = client.pull("tok", 3)
        assertEquals(5L, pull.getLong("latestRevision"))
        assertEquals(5, requests.size)
    }

    @Test
    fun receiptUploadAndDownloadVerifyAuthMimeBytesAndHash() {
        val pdf = "%PDF-1.7\nx".toByteArray()
        val hash = br.com.salarycontroller.receipts.ReceiptStore.sha256Hex(pdf)
        var uploadedBody: ByteArray? = null
        var uploadedMime: String? = null
        var uploadedAuth: String? = null
        val local = TestSyncServer { request ->
            when {
                request.method == "PUT" && request.path == "/sync/receipts/$hash" -> {
                    uploadedAuth = request.headers["authorization"]
                    uploadedMime = request.headers["x-receipt-mime"]
                    uploadedBody = request.body
                    Response(200, """{"sha256":"$hash","sizeBytes":${pdf.size}}""".toByteArray())
                }
                request.method == "GET" && request.path == "/sync/receipts/$hash" -> {
                    assertEquals("Bearer tok", request.headers["authorization"])
                    Response(200, pdf)
                }
                request.method == "GET" && request.path == "/sync/receipts/${"0".repeat(64)}" -> {
                    Response(200, "corrupt".toByteArray())
                }
                else -> Response(404, "not found".toByteArray())
            }
        }
        server = local
        val file = File(Files.createTempDirectory("sync-client").toFile(), "r.pdf")
        file.writeBytes(pdf)
        tempFiles.add(file)
        val client = SyncClient("http://127.0.0.1:${local.port}")

        client.uploadReceipt("tok", hash, "application/pdf", file)
        assertEquals("Bearer tok", uploadedAuth)
        assertEquals("application/pdf", uploadedMime)
        assertArrayEquals(pdf, uploadedBody)

        val destination = File(file.parentFile, "downloaded.pdf")
        tempFiles.add(destination)
        client.downloadReceipt("tok", hash, destination)
        assertArrayEquals(pdf, destination.readBytes())

        val invalid = File(file.parentFile, "bad.pdf")
        tempFiles.add(invalid)
        assertThrows(IOException::class.java) {
            client.downloadReceipt("tok", "0".repeat(64), invalid)
        }
        assertFalse(invalid.exists())
    }

    @Test
    fun httpErrorsAndOversizedReceiptsAreRejected() {
        val local = TestSyncServer { request ->
            if (request.path == "/sync/pull?since=0" || request.path == "/sync/pairing-code") {
                Response(401, """{"error":"unauthorized","message":"Token inválido"}""".toByteArray())
            } else {
                Response(404, "not found".toByteArray())
            }
        }
        server = local
        val client = SyncClient("http://127.0.0.1:${local.port}")
        val error = assertThrows(SyncHttpException::class.java) { client.pull("bad", 0) }
        assertEquals(401, error.statusCode)
        assertTrue(error.message!!.contains("Token inválido"))
        val codeError = assertThrows(SyncHttpException::class.java) { client.requestPairingCode("bad") }
        assertEquals(401, codeError.statusCode)

        val huge = File(Files.createTempDirectory("sync-client").toFile(), "huge.pdf")
        huge.writeBytes(ByteArray((SyncClient.MAX_RECEIPT_BYTES + 1).toInt()))
        tempFiles.add(huge)
        assertThrows(IOException::class.java) {
            client.uploadReceipt("tok", "a".repeat(64), "application/pdf", huge)
        }
    }

    data class RecordedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    data class Response(val status: Int, val body: ByteArray)

    private class TestSyncServer(private val handler: (RecordedRequest) -> Response) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val thread: Thread
        @Volatile
        private var closed = false
        val port: Int get() = socket.localPort

        init {
            thread = Thread {
                while (!closed) {
                    try {
                        socket.accept().use { client ->
                            val input = client.getInputStream()
                            val headerBytes = ByteArrayOutputStream()
                            var state = 0
                            while (state < 4) {
                                val b = input.read()
                                if (b == -1) break
                                headerBytes.write(b)
                                state = when {
                                    b == '\r'.code && (state == 0 || state == 2) -> state + 1
                                    b == '\n'.code && (state == 1 || state == 3) -> state + 1
                                    else -> if (b == '\r'.code) 1 else 0
                                }
                            }
                            val headerText = headerBytes.toString(Charsets.ISO_8859_1.name())
                            val lines = headerText.split("\r\n")
                            val requestLine = lines.firstOrNull() ?: return@use
                            val parts = requestLine.split(" ")
                            val method = parts.getOrElse(0) { "" }
                            val path = parts.getOrElse(1) { "/" }
                            val headers = HashMap<String, String>()
                            for (line in lines.drop(1)) {
                                val idx = line.indexOf(':')
                                if (idx > 0) {
                                    headers[line.substring(0, idx).trim().lowercase()] =
                                        line.substring(idx + 1).trim()
                                }
                            }
                            val length = headers["content-length"]?.toIntOrNull() ?: 0
                            val body = ByteArray(length)
                            var read = 0
                            while (read < length) {
                                val r = input.read(body, read, length - read)
                                if (r == -1) break
                                read += r
                            }
                            val response = handler(RecordedRequest(method, path, headers, body.copyOf(read)))
                            val output = client.getOutputStream()
                            val header = "HTTP/1.1 ${response.status} ${if (response.status == 200) "OK" else "Error"}\r\n" +
                                "Content-Type: application/json\r\nContent-Length: ${response.body.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            output.write(header.toByteArray(Charsets.ISO_8859_1))
                            output.write(response.body)
                            output.flush()
                        }
                    } catch (e: Exception) {
                        if (!closed) continue
                    }
                }
            }
            thread.isDaemon = true
            thread.start()
        }

        override fun close() {
            closed = true
            try {
                socket.close()
            } catch (ignored: Exception) {
            }
            thread.join(1000)
        }
    }
}
