package dev.luinbytes.dynamicisland.core

import android.app.Application
import android.content.ClipboardManager
import android.os.Looper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What Litterbox is sent for a debug report, which of its answers count as a link, and where the link ends up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReportUploadTest {

    @Test
    fun asksLitterboxToKeepTheFileForAnHour() {
        val form = ReportUpload.multipart(REPORT)
        val fields = parts(form.contentType, form.body)

        assertEquals("fileupload", fields.getValue("reqtype").content)
        assertEquals("1h", fields.getValue("time").content)
    }

    @Test
    fun sendsTheReportAsATextFileWordForWord() {
        val form = ReportUpload.multipart(REPORT)
        val file = parts(form.contentType, form.body).getValue("fileToUpload")

        assertTrue(file.headers.any { it.startsWith("Content-Disposition:") && it.contains("filename=\"island-report.txt\"") })
        assertTrue(file.headers.any { it.startsWith("Content-Type: text/plain") })
        assertEquals(REPORT, file.content)
    }

    @Test
    fun postsTheFormAndReturnsTheLinkItGetsBack() {
        OneShotServer(200, "$LINK\n").use { server ->
            val result = runBlocking { ReportUpload.upload(REPORT, server.endpoint) }
            val request = server.received()

            assertEquals(UploadResult.Uploaded(LINK), result)
            assertTrue(request.line, request.line.startsWith("POST "))
            assertEquals(REPORT, parts(request.contentType, request.body).getValue("fileToUpload").content)
        }
    }

    @Test
    fun aServerErrorIsAFailureEvenWhenItsReplyLooksLikeALink() {
        OneShotServer(500, LINK).use { server ->
            val result = runBlocking { ReportUpload.upload(REPORT, server.endpoint) }

            assertTrue("$result", result is UploadResult.Failed)
        }
    }

    @Test
    fun aSharedReportEndsUpLinkedAndOnTheClipboardWithNoScreenWatching() {
        val app = RuntimeEnvironment.getApplication()
        val secondTapDone = CountDownLatch(1)
        OneShotServer(200, "$LINK\n", replyAfter = secondTapDone).use { server ->
            // An upload that is answered at once can finish inside share(), and then a second
            // tap is a new upload. Hold the reply until both taps are in.
            ReportUpload.share(app, server.endpoint)
            ReportUpload.share(app, server.endpoint)
            assertEquals(ReportShare.Uploading, ReportUpload.state)
            secondTapDone.countDown()

            val deadline = System.currentTimeMillis() + 10_000
            while (ReportUpload.state == ReportShare.Uploading && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }

            assertEquals(ReportShare.Linked(LINK), ReportUpload.state)
            val clip = app.getSystemService(ClipboardManager::class.java).primaryClip!!
            assertEquals(LINK, clip.getItemAt(0).text.toString())
            server.assertNobodyElseConnected()
        }
    }

    @Test
    fun noConnectionIsAFailure() {
        val closedPort = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        val result = runBlocking { ReportUpload.upload(REPORT, "http://127.0.0.1:$closedPort/api.php") }

        assertTrue("$result", result is UploadResult.Failed)
    }

    @Test
    fun aLinkOnLitterboxIsAccepted() {
        assertEquals(UploadResult.Uploaded(LINK), ReportUpload.parse(200, LINK))
        assertEquals(UploadResult.Uploaded(LINK), ReportUpload.parse(200, "  $LINK\r\n"))
    }

    @Test
    fun anythingElseIsAFailure() {
        val replies = listOf(
            "",
            "No file provided",
            "https://litter.catbox.moe/",
            "http://litter.catbox.moe/ab12cd.txt",
            "https://litter.catbox.moe.example.com/ab12cd.txt",
            "https://example.com/ab12cd.txt",
            "https://litter.catbox.moe/ab12cd.txt and more",
            "<html><body>https://litter.catbox.moe/ab12cd.txt</body></html>",
        )
        for (reply in replies) {
            assertTrue("'$reply'", ReportUpload.parse(200, reply) is UploadResult.Failed)
        }
        assertTrue(ReportUpload.parse(412, LINK) is UploadResult.Failed)
    }

    private class Part(val headers: List<String>, val content: String)

    private fun parts(contentType: String, body: ByteArray): Map<String, Part> {
        assertTrue(contentType, contentType.startsWith("multipart/form-data; boundary="))
        val boundary = contentType.substringAfter("boundary=")
        val pieces = ("\r\n" + String(body, Charsets.UTF_8)).split("\r\n--$boundary")
        assertEquals("", pieces.first())
        assertEquals("--\r\n", pieces.last())
        return pieces.subList(1, pieces.size - 1).associate { piece ->
            val head = piece.removePrefix("\r\n").substringBefore("\r\n\r\n").split("\r\n")
            val name = Regex("name=\"([^\"]*)\"").find(head.first())!!.groupValues[1]
            name to Part(head, piece.substringAfter("\r\n\r\n"))
        }
    }

    private class Request(val line: String, val contentType: String, val body: ByteArray)

    private class OneShotServer(status: Int, reply: String, replyAfter: CountDownLatch? = null) : AutoCloseable {
        private val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val endpoint = "http://127.0.0.1:${socket.localPort}/api.php"

        @Volatile
        private var request: Request? = null

        private val worker = thread {
            socket.accept().use { client ->
                val input = DataInputStream(BufferedInputStream(client.getInputStream()))
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) head.append(input.readUnsignedByte().toChar())
                val lines = head.trimEnd().split("\r\n")
                fun header(name: String) = lines.first { it.startsWith("$name:", ignoreCase = true) }.substringAfter(':').trim()
                val body = ByteArray(header("Content-Length").toInt()).also(input::readFully)
                request = Request(lines.first(), header("Content-Type"), body)
                replyAfter?.await(10, TimeUnit.SECONDS)
                val bytes = reply.toByteArray()
                client.getOutputStream().run {
                    write("HTTP/1.1 $status Status\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(bytes)
                    flush()
                }
            }
        }

        fun received(): Request {
            worker.join(5_000)
            return request!!
        }

        fun assertNobodyElseConnected() {
            worker.join(5_000)
            socket.soTimeout = 500
            assertThrows(SocketTimeoutException::class.java) { socket.accept().close() }
        }

        override fun close() {
            worker.join(5_000)
            socket.close()
        }
    }

    private companion object {
        const val LINK = "https://litter.catbox.moe/ab12cd.txt"

        val REPORT = listOf(
            "Island debug report",
            "App 1.0, Google Pixel 9 Pro, Android 17 (API 37)",
            "Screen 1280 × 2856, café ✓",
            "--island-not-the-boundary",
            "",
            "== Log, oldest first (2 lines, at most 3000 kept) ==",
            "12:00:00.000 +100 [app] process started\r",
        ).joinToString("\n")
    }
}
