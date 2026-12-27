package dev.luinbytes.dynamicisland.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

sealed interface UploadResult {
    data class Uploaded(val url: String) : UploadResult

    /** [summary] is short enough for a button. [reason] adds what the host said. */
    data class Failed(val summary: String, val reason: String) : UploadResult
}

/** Where the Diagnostics page's debug report stands: shared as a link, or copied whole. */
sealed interface ReportShare {
    data object Idle : ReportShare
    data object Uploading : ReportShare
    data class Linked(val url: String) : ReportShare
    data class UploadFailed(val summary: String, val reason: String) : ReportShare
    data object Copied : ReportShare
    data object CopyFailed : ReportShare
}

/** A temporary host the report can go to: what to post to it, and how to find the link in its reply. */
internal data class ReportHost(
    val name: String,
    val endpoint: String,
    val fields: List<Pair<String, String>>,
    val fileField: String,
    val linkPrefix: String,
    val link: (reply: String) -> String? = String::trim,
)

/**
 * Sends the debug report to a temporary host that deletes it after an hour: Litterbox, catbox.moe's,
 * or tmpfiles.org when Litterbox does not take it. These are the only connections Island makes, and
 * only when the user asks for it.
 */
object ReportUpload {
    internal val LITTERBOX = ReportHost(
        name = "Litterbox",
        endpoint = "https://litterbox.catbox.moe/resources/internals/api.php",
        fields = listOf("reqtype" to "fileupload", "time" to "1h"),
        fileField = "fileToUpload",
        linkPrefix = "https://litter.catbox.moe/",
    )

    internal val TMPFILES = ReportHost(
        name = "tmpfiles.org",
        endpoint = "https://tmpfiles.org/api/v1/upload",
        fields = listOf("expire" to "3600"),
        fileField = "file",
        linkPrefix = "https://tmpfiles.org/",
        link = ::tmpfilesLink,
    )

    private val HOSTS = listOf(LITTERBOX, TMPFILES)

    private const val FILE_NAME = "island-report.txt"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val SNIPPET_CHARS = 80

    internal class Multipart(val contentType: String, val body: ByteArray)

    /** Lives with the process, so an upload still lands after a tab switch or a rotation. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var state by mutableStateOf<ReportShare>(ReportShare.Idle)
        private set

    /** Uploads the report and puts its link on the clipboard. Does nothing while an upload runs. */
    fun share(context: Context) = share(context, HOSTS)

    internal fun share(context: Context, hosts: List<ReportHost>) {
        if (state == ReportShare.Uploading) return
        state = ReportShare.Uploading
        val app = context.applicationContext
        scope.launch {
            val userAgent = "Island/${IslandLog.versionName(app)} (Android)"
            state = when (val result = upload(IslandLog.report(app), userAgent, hosts)) {
                is UploadResult.Uploaded -> {
                    val clipboard = app.getSystemService(ClipboardManager::class.java)
                    clipboard.setPrimaryClip(ClipData.newPlainText("Island debug report link", result.url))
                    IslandLog.log("app", "debug report uploaded, link copied")
                    ReportShare.Linked(result.url)
                }
                is UploadResult.Failed -> {
                    IslandLog.log("app", "debug report upload failed: ${result.reason}")
                    ReportShare.UploadFailed(result.summary, result.reason)
                }
            }
        }
    }

    /** Puts the whole report on the clipboard instead of a link. */
    fun copy(context: Context) {
        state = if (IslandLog.copyReport(context)) ReportShare.Copied else ReportShare.CopyFailed
    }

    /** The first host that answers with a link wins. When none does, the failure says why for each. */
    internal suspend fun upload(
        report: String,
        userAgent: String,
        hosts: List<ReportHost> = HOSTS,
    ): UploadResult = withContext(Dispatchers.IO) {
        val failures = mutableListOf<UploadResult.Failed>()
        for (host in hosts) {
            when (val result = post(host, report, userAgent)) {
                is UploadResult.Uploaded -> return@withContext result
                is UploadResult.Failed -> failures += result
            }
        }
        UploadResult.Failed(
            summary = failures.joinToString { it.summary },
            reason = failures.joinToString("; ") { it.reason },
        )
    }

    private fun post(host: ReportHost, report: String, userAgent: String): UploadResult {
        val form = multipart(host, report)
        val connection = URL(host.endpoint).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", form.contentType)
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setFixedLengthStreamingMode(form.body.size)
            connection.outputStream.use { it.write(form.body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            parse(host, status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } catch (error: IOException) {
            // The class alone: an exception's message can carry the address it was talking to.
            val failure = "${host.name} ${error.javaClass.simpleName}"
            UploadResult.Failed(failure, failure)
        } finally {
            connection.disconnect()
        }
    }

    internal fun multipart(host: ReportHost, report: String): Multipart {
        val boundary = "island-${UUID.randomUUID()}"
        val body = buildString {
            for ((name, value) in host.fields) {
                append("--$boundary\r\n")
                append("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                append("$value\r\n")
            }
            append("--$boundary\r\n")
            append("Content-Disposition: form-data; name=\"${host.fileField}\"; filename=\"$FILE_NAME\"\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n\r\n")
            append(report).append("\r\n")
            append("--$boundary--\r\n")
        }
        return Multipart("multipart/form-data; boundary=$boundary", body.toByteArray(Charsets.UTF_8))
    }

    /** Only a 2xx reply holding a link on the host counts. Anything else, its error text included, is a failure. */
    internal fun parse(host: ReportHost, status: Int, reply: String): UploadResult {
        val link = if (status in 200..299) host.link(reply) else null
        if (link != null && link.startsWith(host.linkPrefix) && link.length > host.linkPrefix.length &&
            link.none(Char::isWhitespace)
        ) {
            return UploadResult.Uploaded(link)
        }
        val summary = "${host.name} HTTP $status"
        val said = snippet(reply)
        return UploadResult.Failed(summary, if (said.isEmpty()) summary else "$summary: $said")
    }

    /** The start of a host's reply on one line, without any link: this goes into the log. */
    private fun snippet(reply: String): String = reply
        .replace(Regex("https?:\\S+"), "<link>")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(SNIPPET_CHARS)

    /** tmpfiles.org answers in JSON, and may name its own page over plain http. */
    private fun tmpfilesLink(reply: String): String? = try {
        JSONObject(reply).getJSONObject("data").getString("url").replaceFirst("http://", "https://")
    } catch (_: JSONException) {
        null
    }
}
