package app.cuktech

import javax.net.ssl.SSLHandshakeException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileStationTest {
    private val target = NasTarget("192.0.2.4", "5001", "tester", "/Cuktech/My tests", "")
    private val calls = mutableListOf<String>()
    private val password = "mock + & = %"

    private fun probe(fail: String = ""): NasResult {
        var uploaded: Pair<String, ByteArray>? = null
        val transport = NasTransport { path, fields, file ->
            val method = fields.getValue("method")
            calls.add(method)
            assertEquals(if (method == "query") "query.cgi" else "entry.cgi", path)
            if (method !in listOf("query", "login")) {
                assertEquals("testsid", fields["_sid"])
                assertEquals("token", fields["SynoToken"])
                assertFalse("passwd" in fields)
            }
            val ok = """{"success":true}""".toByteArray()
            when (method) {
                "query" -> {
                    if (fail == "tls") throw SSLHandshakeException(password)
                    val apis = JSONObject()
                    for (api in fields.getValue("query").split(",")) apis.put(
                        api,
                        JSONObject()
                            .put("minVersion", 1)
                            .put("maxVersion", 7)
                            .put("path", if (fail == "path") "../auth.cgi" else "entry.cgi"),
                    )
                    JSONObject().put("success", true).put("data", apis).toString().toByteArray()
                }
                "login" -> {
                    assertEquals("001234", fields["otp_code"])
                    assertEquals(password, fields["passwd"])
                    assertFalse(fields.containsKey("enable_device_token"))
                    if (fail == "otp") """{"success":false,"error":{"code":404}}""".toByteArray()
                    else
                        """{"success":true,"data":{"sid":"testsid","synotoken":"token"}}"""
                            .toByteArray()
                }
                "list" -> {
                    assertEquals(JSONObject.quote(target.folder), fields["folder_path"])
                    if (fail.startsWith("session"))
                        """{"success":false,"error":{"code":${fail.takeLast(3)}}}""".toByteArray()
                    else if (fail == "folder")
                        """{"success":false,"error":{"code":407}}""".toByteArray()
                    else """{"success":true,"data":{"files":[]}}""".toByteArray()
                }
                "upload" -> {
                    assertEquals(target.folder, fields["path"])
                    assertFalse(fields.containsKey("overwrite"))
                    assertEquals("false", fields["create_parents"])
                    uploaded = file!!
                    val body = multipart(fields, file, "test").decodeToString()
                    assertTrue(body.endsWith(file.second.decodeToString() + "\r\n--test--\r\n"))
                    if (fail == "upload") throw java.io.IOException()
                    ok
                }
                "download",
                "delete" -> {
                    assertEquals(
                        target.folder + "/" + uploaded!!.first,
                        JSONArray(fields.getValue("path")).getString(0),
                    )
                    if (method == "download") {
                        if (fail == "corrupt") byteArrayOf(3) else uploaded!!.second
                    } else {
                        assertEquals("false", fields["recursive"])
                        if (fail == "delete") throw java.io.IOException()
                        ok
                    }
                }
                "logout" -> ok
                else -> error("Unexpected request")
            }
        }
        return FileStation(target, transport).test(password, "001234") {}
    }

    @Test
    fun transfer() {
        assertTrue(probe().success)
        assertEquals(
            listOf("query", "login", "list", "upload", "download", "delete", "logout"),
            calls,
        )
        assertEquals("passwd=mock+%2B+%26+%3D+%25", form(mapOf("passwd" to password)))
    }

    @Test
    fun failurePaths() {
        for (failure in listOf("tls", "path", "otp", "folder", "upload", "corrupt", "delete")) {
            calls.clear()
            val result = probe(failure)
            assertFalse(result.success)
            assertFalse(result.message.contains(password))
            assertFalse(result.message.contains("001234"))
            assertEquals(
                failure in listOf("upload", "delete"),
                result.message.contains("cuktech-test-"),
            )
            assertEquals(failure in listOf("corrupt", "delete"), "delete" in calls)
            if (failure in listOf("tls", "path")) assertEquals(listOf("query"), calls)
            else if (failure == "otp") assertEquals(listOf("query", "login"), calls)
            else assertEquals("logout", calls.last())
        }
    }

    @Test
    fun sessionErrors() {
        for (code in listOf(106, 107, 119, 150)) {
            calls.clear()
            val result = probe("session$code")
            assertFalse(result.success)
            assertTrue(result.message.startsWith("Folder access"))
            assertTrue(result.message.contains("($code)"))
            assertFalse(result.message.contains("testsid"))
            assertEquals(listOf("query", "login", "list", "logout"), calls)
        }
    }

    @Test
    fun targetValidation() {
        assertEquals(target, target.validated())
        for (invalid in
            listOf(
                target.copy(ip = "http://example.com"),
                target.copy(ip = "192.000.2.4"),
                target.copy(ip = "999.0.0.0"),
                target.copy(folder = "/data/../test"),
                target.copy(folder = "/"),
                target.copy(port = "65536"),
                target.copy(pin = "invalid"),
            )) assertThrows(NasError::class.java) { invalid.validated() }
        assertEquals(
            "ab".repeat(32),
            target.copy(pin = List(32) { "AB" }.joinToString(":")).validated().pin,
        )
    }

    @Test
    fun syncUsesTrustedDeviceAndPaginates() {
        for (device in listOf(null, "mock-device")) {
            val transport = NasTransport { _, fields, _ ->
                val data = JSONObject()
                when (fields["method"]) {
                    "query" ->
                        for (api in fields.getValue("query").split(",")) data.put(
                            api,
                            JSONObject("""{"minVersion":1,"maxVersion":7,"path":"entry.cgi"}"""),
                        )
                    "login" -> {
                        assertEquals("Cuktech Android", fields["device_name"])
                        if (device == null) {
                            assertEquals("yes", fields["enable_device_token"])
                            assertEquals("001234", fields["otp_code"])
                            data.put("did", "mock-device")
                        } else {
                            assertFalse("otp_code" in fields)
                            assertEquals(device, fields["device_id"])
                        }
                        data.put("sid", "sid")
                    }
                    "list" -> {
                        val n = fields.getValue("offset").toInt()
                        assertTrue(n in 0..1)
                        data
                            .put("total", 2)
                            .put("offset", n)
                            .put(
                                "files",
                                JSONArray()
                                    .put(JSONObject().put("name", "file$n").put("isdir", false)),
                            )
                    }
                    "logout" -> assertEquals("sid", fields["_sid"])
                    else -> error("unexpected")
                }
                JSONObject().put("success", true).put("data", data).toString().toByteArray()
            }
            FileStation(target, transport).synchronize(
                password,
                if (device == null) "001234" else "",
                device,
                { assertEquals(if (device == null) "mock-device" else null, it) },
            ) {
                assertEquals(setOf("file0", "file1"), it.names())
            }
        }
    }

    @Test
    fun metadataFolderListingAndUpload() {
        val sub = target.folder + "/" + METADATA_DIR
        val transport = NasTransport { _, fields, file ->
            val data = JSONObject()
            when (fields["method"]) {
                "query" ->
                    for (api in fields.getValue("query").split(",")) data.put(
                        api,
                        JSONObject("""{"minVersion":1,"maxVersion":7,"path":"entry.cgi"}"""),
                    )
                "login" -> data.put("sid", "sid")
                "list" -> {
                    val root = fields["folder_path"] == JSONObject.quote(target.folder)
                    if (!root) assertEquals(JSONObject.quote(sub), fields["folder_path"])
                    data
                        .put("total", 1)
                        .put(
                            "files",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put("name", if (root) METADATA_DIR else "test.idx")
                                        .put("isdir", root)
                                ),
                        )
                }
                "upload" -> {
                    assertEquals("true", fields["create_parents"])
                    assertEquals(sub, fields["path"])
                    assertEquals("test.name", file!!.first)
                }
                "delete" ->
                    assertEquals(JSONArray().put(sub + "/test.idx").toString(), fields["path"])
                "logout" -> Unit
                else -> error("Unexpected request")
            }
            JSONObject().put("success", true).put("data", data).toString().toByteArray()
        }
        FileStation(target, transport).synchronize(password, "", "mock-device", {}) {
            assertEquals(setOf("$METADATA_DIR/test.idx"), it.names())
            it.put("$METADATA_DIR/test.name", byteArrayOf(1))
            it.remove("$METADATA_DIR/test.idx")
        }
    }
    @Test
    fun revisionChecksReuseSessionAndOnlyPublishAfterWrites() {
        val sub = target.folder + "/" + METADATA_DIR
        val key = "cuktech-revision-v1.rev"
        var token: ByteArray? = null
        var writes = 0
        val transport = NasTransport { _, fields, file ->
            val data = JSONObject()
            val method = fields.getValue("method")
            calls.add(method)
            when (method) {
                "query" -> for (api in fields.getValue("query").split(",")) data.put(
                    api, JSONObject("""{"minVersion":1,"maxVersion":7,"path":"entry.cgi"}"""))
                "login" -> data.put("sid","sid")
                "download" -> {
                    assertEquals("sid", fields["_sid"])
                    assertEquals(JSONArray().put("$sub/$key").toString(), fields["path"])
                    return@NasTransport token ?: """{"success":false,"error":{"code":408}}""".toByteArray()
                }
                "list" -> {
                    val root = fields["folder_path"] == JSONObject.quote(target.folder)
                    val items = JSONArray()
                    if (root || token != null) items.put(JSONObject().put("name",if (root) METADATA_DIR else key).put("isdir",root))
                    data.put("total",items.length()).put("files",items)
                }
                "upload" -> if (file!!.first == key) {
                    assertEquals(sub, fields["path"])
                    assertEquals("true", fields["overwrite"])
                    token = file.second
                    writes++
                } else assertFalse("overwrite" in fields)
                "logout" -> Unit
                else -> error(method)
            }
            JSONObject().put("success",true).put("data",data).toString().toByteArray()
        }
        val client = FileStation(target,transport)
        client.open(password,"","device",false) {}
        client.exchange { it.names() }
        assertEquals(1,writes)
        client.exchange { it.names() }
        val count = calls.size
        assertFalse(client.needsSync())
        assertEquals(count+1,calls.size)
        token = java.util.UUID.randomUUID().toString().toByteArray()
        assertTrue(client.needsSync())
        client.exchange { it.names() }
        assertEquals(1,writes)
        assertFalse(client.needsSync())
        client.exchange { it.names(); it.put("test.bin",byteArrayOf(1)) }
        assertEquals(2,writes)
        assertTrue(client.needsSync())
        client.exchange { it.names() }
        assertFalse(client.needsSync())
        assertEquals(2,writes)
        assertEquals(1,calls.count { it == "login" })
        client.close()
        assertEquals("logout",calls.last())
    }
}
