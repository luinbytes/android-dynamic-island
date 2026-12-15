package dev.luinbytes.dynamicisland.sources.media

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaArtworkLoaderTest {
    private val release = CountDownLatch(1)
    private val picture: Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    private val loaded = ArrayList<String>()

    @After
    fun letStuckLoadsGo() {
        release.countDown()
    }

    /** A loader whose links starting with the stuck prefix never answer until the test ends. */
    private fun loader(answered: CountDownLatch? = null) = MediaArtworkLoader(
        ApplicationProvider.getApplicationContext<Application>(),
        decoder = { uri ->
            if (uri.startsWith(STUCK)) release.await(30, TimeUnit.SECONDS)
            answered?.countDown()
            picture
        },
    ) { loaded += it }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** The answer is handed to the main thread just after the decoder returns, so wait for it. */
    private fun awaitArtwork(loader: MediaArtworkLoader, uri: String): Bitmap? {
        repeat(500) {
            idle()
            loader.get(uri)?.let { return it }
            Thread.sleep(10)
        }
        return null
    }

    @Test
    fun aPlayerThatNeverAnswersDoesNotHoldUpAnotherPlayersArtwork() {
        val answered = CountDownLatch(1)
        val loader = loader(answered)

        assertNull(loader.get(STUCK + "1"))
        assertNull(loader.get(GOOD))
        assertTrue(answered.await(5, TimeUnit.SECONDS))

        assertNotNull(awaitArtwork(loader, GOOD))
        assertEquals(listOf(GOOD), loaded)
    }

    @Test
    fun withEveryThreadStuckALoadIsRefusedInsteadOfQueued() {
        val loader = loader()
        repeat(MediaArtworkLoader.MAX_LOADS) { assertNull(loader.get(STUCK + it)) }

        assertNull(loader.get(GOOD))
        idle()

        // Refused, and not asked again until the wait is over.
        assertNull(loader.get(GOOD))
        assertTrue(loaded.isEmpty())
    }

    @Test
    fun aLoadPastItsDeadlineIsGivenUpOnAndALateAnswerIsStillTaken() {
        val answered = CountDownLatch(1)
        val loader = loader(answered)
        assertNull(loader.get(STUCK + "1"))

        shadowOf(Looper.getMainLooper()).idleFor(MediaArtworkLoader.LOAD_TIMEOUT_MS + 1, TimeUnit.MILLISECONDS)
        // Given up on: asking again does not start a second load of the same link.
        assertNull(loader.get(STUCK + "1"))

        release.countDown()
        assertTrue(answered.await(5, TimeUnit.SECONDS))
        assertNotNull(awaitArtwork(loader, STUCK + "1"))
    }

    private companion object {
        const val STUCK = "content://stuck.player/art/"
        const val GOOD = "content://good.player/art/1"
    }
}
