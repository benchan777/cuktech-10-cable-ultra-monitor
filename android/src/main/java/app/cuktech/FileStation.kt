package app.cuktech

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.UUID
import javax.net.ssl.*
import org.json.JSONArray
import org.json.JSONObject

internal class NasError(val detail: String, val authFailure: Boolean = false) : Exception(detail)

internal data class NasTarget(
    val ip: String,
    val port: String,
    val user: String,
    val folder: String,
    val pin: String,
) {
    fun endpoint(): java.net.InetSocketAddress {
        val host = ip.trim()
        val parts = host.split('.')
        if (
            parts.size != 4 ||
                parts.any { it.toIntOrNull() !in 0..255 || it.toIntOrNull().toString() != it } ||
                parts.first().toInt() !in 1..223
        )
            throw NasError("Enter the NAS IPv4 address without https:// or a port.")
        val p =
            port.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw NasError("Enter a port from 1 to 65535.")
        return java.net.InetSocketAddress(host, p)
    }

    fun validated(): NasTarget {
        val address = endpoint()
        if (user.isBlank()) throw NasError("Enter the DSM account name.")
        val path = folder.trim().trimEnd('/')
        if (
            !path.startsWith("/") ||
                path.drop(1).split('/').any { it.isEmpty() || it == "." || it == ".." } ||
                path.any { it.isISOControl() || it in "\\,\"[]*?" }
        )
            throw NasError("Use an existing folder such as /Cuktech/Recordings.")
        val hash = pin.trim().replace(":", "").replace(" ", "").lowercase()
        if (pin.isNotBlank() && !Regex("[a-f0-9]{64}").matches(hash))
            throw NasError("Enter the complete SHA-256 certificate fingerprint or leave it blank.")
        return NasTarget(address.hostString, address.port.toString(), user.trim(), path, hash)
    }
}

internal data class CertificatePreview(
    val address: java.net.InetSocketAddress,
    val hash: String,
    val expires: String,
)

// Observe only the leaf and abort verification unconditionally. Never create an HTTP session here.
internal fun retrieveCertificate(address: java.net.InetSocketAddress): CertificatePreview {
    var leaf: X509Certificate? = null
    val observer =
        object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()

            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit =
                throw CertificateException()

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                leaf = chain.firstOrNull()
                throw CertificateException("Certificate inspection only")
            }
        }
    val context =
        SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(observer), null) }
    try {
        (context.socketFactory.createSocket() as SSLSocket).use {
            it.soTimeout = 10000
            it.connect(address, 10000)
            it.startHandshake()
            throw NasError("Unexpected TLS handshake.")
        }
    } catch (e: IOException) {
        if (leaf == null) throw e
    }
    val cert = leaf ?: throw NasError("No certificate received.")
    cert.checkValidity()
    return CertificatePreview(
        address,
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).hex().lowercase(),
        java.text.DateFormat.getDateInstance().format(cert.notAfter),
    )
}

internal fun interface NasTransport {
    fun send(path: String, fields: Map<String, String>, file: Pair<String, ByteArray>?): ByteArray
}

internal fun form(fields: Map<String, String>) =
    fields.entries.joinToString("&") { it.key + "=" + URLEncoder.encode(it.value, "UTF-8") }

internal fun multipart(
    fields: Map<String, String>,
    file: Pair<String, ByteArray>,
    boundary: String,
): ByteArray {
    val output = ByteArrayOutputStream()
    fun line(value: String) = output.write((value + "\r\n").toByteArray())
    for ((k, v) in fields) {
        line("--$boundary")
        line("Content-Disposition: form-data; name=\"$k\"")
        line("")
        line(v)
    }
    line("--$boundary")
    line("Content-Disposition: form-data; name=\"file\"; filename=\"${file.first}\"")
    line("Content-Type: application/octet-stream")
    line("")
    output.write(file.second)
    line("")
    line("--$boundary--")
    return output.toByteArray()
}

// An operator-supplied leaf fingerprint is an explicit trust anchor for this NAS only.
internal class NasPin(private val expected: String) : X509TrustManager {
    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit =
        throw CertificateException()

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val cert = chain.firstOrNull() ?: throw CertificateException()
        cert.checkValidity()
        val actual = MessageDigest.getInstance("SHA-256").digest(cert.encoded).hex()
        if (expected.isEmpty() || !actual.equals(expected, true))
            throw CertificateException("Certificate mismatch")
    }
}

internal class NasHttps(private val target: NasTarget) : NasTransport {
    private val pin = target.pin.takeIf { it.isNotEmpty() }?.let { NasPin(it) }
    private val factory =
        pin?.let {
            SSLContext.getInstance("TLS")
                .apply { init(null, arrayOf<TrustManager>(it), null) }
                .socketFactory
        }

    override fun send(
        path: String,
        fields: Map<String, String>,
        file: Pair<String, ByteArray>?,
    ): ByteArray {
        require(path.matches(Regex("[a-zA-Z0-9_-]+[.]cgi")))
        val query = fields["api"] == "SYNO.API.Info"
        val suffix = if (query) "?" + form(fields) else ""
        val connection =
            URL("https://${target.ip}:${target.port}/webapi/$path$suffix").openConnection()
                as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-store")
            // DSM accepts its id cookie before parsing multipart parts. Keep it scoped to this
            // request.
            fields["_sid"]?.let { sid ->
                require(sid.matches(Regex("[A-Za-z0-9._~+/=-]+")))
                connection.setRequestProperty("Cookie", "id=$sid")
            }
            fields["SynoToken"]?.let { token ->
                require(token.all { it.code in 33..126 })
                connection.setRequestProperty("X-SYNO-TOKEN", token)
            }
            val pinned = pin
            if (pinned != null && factory != null) {
                connection.sslSocketFactory = factory
                connection.hostnameVerifier = HostnameVerifier { host, session ->
                    host == target.ip &&
                        runCatching {
                                pinned.checkServerTrusted(
                                    arrayOf(session.peerCertificates.first() as X509Certificate),
                                    "TLS",
                                )
                            }
                            .isSuccess
                }
            }
            if (!query) {
                val boundary = "Cuktech" + UUID.randomUUID()
                val body =
                    if (file == null) form(fields - "_sid").toByteArray()
                    else multipart(fields - "_sid", file, boundary)
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.setRequestProperty(
                    "Content-Type",
                    if (file == null) "application/x-www-form-urlencoded"
                    else "multipart/form-data; boundary=$boundary",
                )
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            if (code in 300..399)
                throw NasError("Redirect refused. Check the DSM HTTPS address and port.")
            if (code != 200) throw NasError("DSM returned HTTP $code.")
            return connection.inputStream.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    if (
                        output.size() + n >
                            (if (fields["method"] == "download") MAX_SYNC_BYTES else 262144)
                    )
                        throw NasError("Response exceeds the transfer limit.")
                    output.write(buffer, 0, n)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal class NasResult(val success: Boolean, val message: String)

internal class FileStation(val target: NasTarget, private val http: NasTransport) :
    SyncFolder {
    private val auth = "SYNO.API.Auth"
    private val list = "SYNO.FileStation.List"
    private val upload = "SYNO.FileStation.Upload"
    private val download = "SYNO.FileStation.Download"
    private val delete = "SYNO.FileStation.Delete"
    private val apis = listOf(auth, list, upload, download, delete)
    private val paths = mutableMapOf<String, String>()
    private var session = emptyMap<String, String>()

    private fun parse(bytes: ByteArray, login: Boolean = false): JSONObject {
        val reply = JSONObject(bytes.decodeToString())
        if (!reply.getBoolean("success")) {
            val code = reply.optJSONObject("error")?.optInt("code") ?: -1
            throw NasError(
                when {
                    code == 106 -> "DSM session timed out (106). Start a new test."
                    code == 107 ->
                        "Another login interrupted this session (107). Close other File Station sessions and retry."
                    code == 119 ->
                        "DSM did not recognize the session ID (119). Check that the address points directly to DSM."
                    code == 150 ->
                        "The network address changed during sign-in (150). Stay on one network during the test."
                    login && code in listOf(403, 404, 406) ->
                        "DSM requires a fresh six-digit authenticator code. Check the phone clock."
                    login && code == 400 -> "Check the DSM account and password."
                    login && code == 407 ->
                        "DSM blocked this source address. Check DSM security settings."
                    login -> "DSM rejected sign-in (code $code). Check account permissions and 2FA."
                    code == 408 -> "Folder or file missing. Check the shared folder path."
                    code in listOf(105, 407) ->
                        "Check File Station and folder permissions (code $code)."
                    else -> "File Station error $code."
                },
                login && requiresNasSignIn(code),
            )
        }
        return reply.optJSONObject("data") ?: JSONObject()
    }

    private fun request(
        api: String,
        method: String,
        args: Map<String, String> = emptyMap(),
        file: Pair<String, ByteArray>? = null,
    ) =
        http.send(
            paths.getValue(api),
            mapOf("api" to api, "version" to if (api == auth) "6" else "2", "method" to method) +
                session +
                args,
            file,
        )

    fun open(
        password: String,
        otp: String,
        device: String?,
        enroll: Boolean,
        progress: (String) -> Unit,
    ): String? {
        val info =
            parse(
                http.send(
                    "query.cgi",
                    mapOf(
                        "api" to "SYNO.API.Info",
                        "version" to "1",
                        "method" to "query",
                        "query" to apis.joinToString(","),
                    ),
                    null,
                )
            )
        for (api in apis) {
            val description =
                info.optJSONObject(api) ?: throw NasError("DSM did not advertise $api.")
            val version = if (api == auth) 6 else 2
            val endpoint = description.getString("path")
            if (
                version !in description.getInt("minVersion")..description.getInt("maxVersion") ||
                    !endpoint.matches(Regex("[A-Za-z0-9_-]+[.]cgi"))
            )
                throw NasError("Unsupported $api endpoint or version.")
            paths[api] = endpoint
        }
        progress("DSM sign-in")
        val login =
            parse(
                request(
                    auth,
                    "login",
                    mapOf(
                        "account" to target.user,
                        "passwd" to password,
                        "session" to "FileStation",
                        "format" to "sid",
                        "enable_syno_token" to "yes",
                    ) +
                        when {
                            device != null ->
                                mapOf("device_name" to "Cuktech Android", "device_id" to device)
                            enroll ->
                                mapOf(
                                    "otp_code" to otp,
                                    "enable_device_token" to "yes",
                                    "device_name" to "Cuktech Android",
                                )
                            else -> mapOf("otp_code" to otp)
                        },
                ),
                true,
            )
        val sid = login.getString("sid")
        if (sid.isBlank()) throw NasError("DSM returned an empty session.")
        session = mapOf("_sid" to sid)
        login
            .optString("synotoken")
            .takeIf { it.isNotBlank() }
            ?.let { session += "SynoToken" to it }

        return login.optString("did").takeIf { it.isNotBlank() && it != "null" }
    }

    fun synchronize(
        password: String,
        otp: String,
        device: String?,
        enrolled: (String?) -> Unit,
        run: (SyncFolder) -> Unit,
    ) {
        try {
            val did = open(password, otp, device, device == null) {}
            enrolled(did)
            run(this)
        } finally {
            close()
        }
    }

    fun close() {
        if (session.isEmpty()) return
        try {
            parse(request(auth, "logout", mapOf("session" to "FileStation")))
        } finally {
            session = emptyMap()
        }
    }

    // Only this app-owned hint may be overwritten. Data and deletion records
    // still go through the immutable, verified sync protocol.
    private val marker = "$METADATA_DIR/cuktech-revision-v1.rev"
    private var baseline: String? = null
    private var changed = false
    private var listedMarker = false

    fun revision(): String {
        val text = fetch(marker).decodeToString()
        if (text.length != 36 || runCatching { UUID.fromString(text).toString() }.getOrNull() != text)
            throw NasError("Invalid recording revision marker.")
        return text
    }

    fun needsSync() = baseline == null || revision() != baseline

    fun exchange(block: (SyncFolder) -> Unit) {
        // Consume only a revision observed before listing. A concurrent writer
        // can publish while we transfer, so never acknowledge an unseen snapshot.
        val before = try { revision() } catch (_: NasError) { null }
        changed = false
        listedMarker = false
        block(this)
        if (changed || !listedMarker) {
            val token = UUID.randomUUID().toString()
            put(marker, token.toByteArray())
        }
        baseline = before
    }

    override fun names(): Set<String> {
        val result = mutableSetOf<String>()
        if (listFiles(target.folder, "", result))
            listFiles(target.folder + "/" + METADATA_DIR, METADATA_DIR + "/", result)
        listedMarker = result.remove(marker)
        return result
    }

    private fun listFiles(folder: String, prefix: String, result: MutableSet<String>): Boolean {
        var metadata = false
        var offset = 0
        do {
            val data =
                parse(
                    request(
                        list,
                        "list",
                        mapOf(
                            "folder_path" to JSONObject.quote(folder),
                            "limit" to "100",
                            "offset" to offset.toString(),
                            "sort_by" to "name",
                            "sort_direction" to "asc",
                        ),
                    )
                )
            val items = data.getJSONArray("files")
            val total = data.getInt("total")
            require(total in 0..100000 && data.optInt("offset", offset) == offset)
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val name = item.getString("name")
                if (item.getBoolean("isdir")) {
                    if (name == METADATA_DIR) metadata = true
                } else {
                    if (prefix.isEmpty() && name == METADATA_DIR)
                        throw NasError("A file is blocking the Cuktech Metadata folder.")
                    require('/' !in name)
                    result.add(prefix + name)
                }
            }
            offset += items.length()
            if (offset >= total) break
            require(items.length() > 0)
        } while (true)
        return metadata
    }

    private fun remotePath(name: String) = JSONArray().put(target.folder + "/" + name).toString()

    override fun fetch(name: String): ByteArray {
        val bytes =
            request(download, "download", mapOf("path" to remotePath(name), "mode" to "download"))
        if (bytes.firstOrNull() == 123.toByte() && bytes.size < 4096) {
            val error = runCatching { JSONObject(bytes.decodeToString()) }.getOrNull()
            if (error?.opt("success") == false) parse(bytes)
        }
        return bytes
    }

    override fun put(name: String, bytes: ByteArray) {
        val helper = name.startsWith("$METADATA_DIR/")
        val folder = if (helper) target.folder + "/" + METADATA_DIR else target.folder
        val leaf = if (helper) name.substringAfter('/') else name
        require('/' !in leaf && leaf != "." && leaf != "..")
        parse(
            request(
                upload,
                "upload",
                mapOf("path" to folder, "create_parents" to helper.toString()) +
                    if (name == marker) mapOf("overwrite" to "true") else emptyMap(),
                leaf to bytes,
            )
        )
        if (name != marker) changed = true
    }

    override fun remove(name: String) {
        parse(request(delete, "delete", mapOf("path" to remotePath(name), "recursive" to "false")))
        changed = true
    }

    fun test(password: String, otp: String, progress: (String) -> Unit): NasResult {
        var stage = "HTTPS and API discovery"
        val file = "cuktech-test-${UUID.randomUUID()}.txt"
        val path = JSONArray().put(target.folder + "/" + file).toString()
        var pending = false
        var uploaded = false
        var error: String? = null
        var logoutError = ""
        try {
            progress(stage)
            open(password, otp, null, false, progress)
            stage = "Folder access"
            progress(stage)
            val listing =
                parse(
                    request(
                        list,
                        "list",
                        mapOf("folder_path" to JSONObject.quote(target.folder), "limit" to "1"),
                    )
                )
            listing.getJSONArray("files")
            stage = "Temporary upload"
            progress(stage)
            val payload = "Cuktech connectivity test ${UUID.randomUUID()}".toByteArray()
            pending = true
            val response =
                request(
                    upload,
                    "upload",
                    mapOf("path" to target.folder, "create_parents" to "false"),
                    file to payload,
                )
            parse(response)
            uploaded = true
            stage = "Download verification"
            progress(stage)
            val received =
                request(download, "download", mapOf("path" to path, "mode" to "download"))
            if (!payload.contentEquals(received)) {
                if (received.firstOrNull() == '{'.code.toByte()) parse(received)
                throw NasError("Downloaded bytes did not match.")
            }
        } catch (e: Exception) {
            val reason =
                when (e) {
                    is NasError -> e.detail
                    is SSLException,
                    is CertificateException ->
                        "TLS verification failed. Check the certificate, fingerprint and expiration."
                    is SocketTimeoutException -> "Timed out. Check the network and HTTPS port."
                    is IOException -> "Could not reach DSM over HTTPS. Check the address and port."
                    else -> "Unexpected DSM response. Check the address and API version."
                }
            error = "$stage · $reason"
        } finally {
            if (uploaded) {
                progress("Removing test file")
                try {
                    parse(request(delete, "delete", mapOf("path" to path, "recursive" to "false")))
                    pending = false
                } catch (e: Exception) {
                    error =
                        (error ?: "Transfer verified.") +
                            " Cleanup · " +
                            ((e as? NasError)?.detail ?: "Could not remove test file.")
                }
            }
            if (session.isNotEmpty()) {
                try {
                    parse(request(auth, "logout", mapOf("session" to "FileStation")))
                } catch (e: Exception) {
                    logoutError =
                        " Logout · " + ((e as? NasError)?.detail ?: "Could not confirm logout.")
                }
                session = emptyMap()
            }
        }
        return NasResult(
            error == null && !pending && logoutError.isEmpty(),
            (error ?: "Folder access, upload, download and cleanup verified.") +
                (if (pending) " Check for $file in the selected folder." else "") +
                logoutError,
        )
    }
}
