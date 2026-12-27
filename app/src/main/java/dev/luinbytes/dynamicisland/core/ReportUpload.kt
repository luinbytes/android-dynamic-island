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
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

sealed interface UploadResult {
    data class Uploaded(val url: String) : UploadResult
    data class Failed(val reason: String) : UploadResult
}

/** Where the Diagnostics page's debug report stands: shared as a link, or copied whole. */
sealed interface ReportShare {
    data object Idle : ReportShare
    data object Uploading : ReportShare
    data class Linked(val url: String) : ReportShare
    data object UploadFailed : ReportShare
    data object Copied : ReportShare
    data object CopyFailed : ReportShare
}

/**
 * Sends the debug report to Litterbox, catbox.moe's temporary host, which deletes it after an
 * hour. This is the only connection Island makes, and only when the user asks for it.
 */
object ReportUpload {
    private const val ENDPOINT = "https://litterbox.catbox.moe/resources/internals/api.php"
    private const val LINK_PREFIX = "https://litter.catbox.moe/"
    private const val EXPIRY = "1h"
    private const val FILE_NAME = "island-report.txt"
    private const val TIMEOUT_MS = 15_000

    internal class Multipart(val contentType: String, val body: ByteArray)

    /** Lives with the process, so an upload still lands after a tab switch or a rotation. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var state by mutableStateOf<ReportShare>(ReportShare.Idle)
        private set

    /** Uploads the report and puts its link on the clipboard. Does nothing while an upload runs. */
    fun share(context: Context, endpoint: String = ENDPOINT) {
        if (state == ReportShare.Uploading) return
        state = ReportShare.Uploading
        val app = context.applicationContext
        scope.launch {
            state = when (val result = upload(IslandLog.report(app), endpoint)) {
                is UploadResult.Uploaded -> {
                    val clipboard = app.getSystemService(ClipboardManager::class.java)
                    clipboard.setPrimaryClip(ClipData.newPlainText("Island debug report link", result.url))
                    IslandLog.log("app", "debug report uploaded, link copied")
                    ReportShare.Linked(result.url)
                }
                is UploadResult.Failed -> {
                    IslandLog.log("app", "debug report upload failed: ${result.reason}")
                    ReportShare.UploadFailed
                }
            }
        }
    }

    /** Puts the whole report on the clipboard instead of a link. */
    fun copy(context: Context) {
        state = if (IslandLog.copyReport(context)) ReportShare.Copied else ReportShare.CopyFailed
    }

    internal suspend fun upload(report: String, endpoint: String = ENDPOINT): UploadResult = withContext(Dispatchers.IO) {
        val form = multipart(report)
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", form.contentType)
            connection.setFixedLengthStreamingMode(form.body.size)
            connection.outputStream.use { it.write(form.body) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            parse(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } catch (error: IOException) {
            UploadResult.Failed(IslandLog.failure(error))
        } finally {
            connection.disconnect()
        }
    }

    internal fun multipart(report: String): Multipart {
        val boundary = "island-${UUID.randomUUID()}"
        val body = buildString {
            for ((name, value) in listOf("reqtype" to "fileupload", "time" to EXPIRY)) {
                append("--$boundary\r\n")
                append("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                append("$value\r\n")
            }
            append("--$boundary\r\n")
            append("Content-Disposition: form-data; name=\"fileToUpload\"; filename=\"$FILE_NAME\"\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n\r\n")
            append(report).append("\r\n")
            append("--$boundary--\r\n")
        }
        return Multipart("multipart/form-data; boundary=$boundary", body.toByteArray(Charsets.UTF_8))
    }

    /** Litterbox answers with the bare link. Anything else, its error text included, is a failure. */
    internal fun parse(status: Int, reply: String): UploadResult {
        if (status !in 200..299) return UploadResult.Failed("HTTP $status")
        val link = reply.trim()
        val valid = link.startsWith(LINK_PREFIX) && link.length > LINK_PREFIX.length && link.none(Char::isWhitespace)
        return if (valid) UploadResult.Uploaded(link) else UploadResult.Failed("reply was not a link")
    }
}
