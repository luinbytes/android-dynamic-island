package dev.luinbytes.dynamicisland.sources.screenshot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Which pictures are screenshots, which are news, and how their size reads. */
class ScreenshotShelfTest {
    private fun shot(id: Long, addedAtSeconds: Long) = Screenshot(id, "image/png", 1_000L, addedAtSeconds)

    @Test
    fun aScreenshotIsAPictureInAScreenshotsFolderOfPicturesOrDcim() {
        for (folder in listOf("Pictures/Screenshots/", "DCIM/Screenshots/", "DCIM/Screenshots", "pictures/screenshots/", "Pictures/Screenshots/Chrome/")) {
            assertNotNull(folder, Screenshot.of(1L, folder, "image/png", 10L, 0L))
        }
        for (folder in listOf("DCIM/Camera/", "Pictures/", "Download/", "Pictures/Screenshots of mine/", "Movies/Screenshots/", null)) {
            assertNull(folder, Screenshot.of(1L, folder, "image/png", 10L, 0L))
        }
        assertNull("a screen recording is no screenshot", Screenshot.of(1L, "Pictures/Screenshots/", "video/mp4", 10L, 0L))
        assertNull(Screenshot.of(1L, "Pictures/Screenshots/", null, 10L, 0L))
    }

    @Test
    fun aScreenshotIsNewsOnceAndOnlyWhenJustTakenAfterWatchingBegan() {
        val watch = ScreenshotWatch(sinceSeconds = 1_000L)
        assertNull("taken before Island watched", watch.next(listOf(shot(1, 999L)), nowSeconds = 1_001L))
        assertEquals(2L, watch.next(listOf(shot(2, 1_002L)), nowSeconds = 1_003L)?.id)
        assertNull("the same file reported again", watch.next(listOf(shot(2, 1_002L)), nowSeconds = 1_004L))
        assertNull("noticed too late to be just taken", watch.next(listOf(shot(3, 1_005L)), nowSeconds = 1_005L + ScreenshotWatch.FRESH_SECONDS + 1L))
    }

    @Test
    fun ofSeveralAtOnceTheNewestIsShownAndNoneComesBack() {
        val watch = ScreenshotWatch(sinceSeconds = 0L)
        val burst = listOf(shot(5, 100L), shot(7, 101L), shot(6, 101L))
        assertEquals(7L, watch.next(burst, nowSeconds = 102L)?.id)
        assertNull(watch.next(burst, nowSeconds = 103L))
    }

    @Test
    fun theSizeReadsTheWayTheFilesAppSaysIt() {
        assertEquals("1 KB", ScreenshotShelf.sizeLabel(12L))
        assertEquals("860 KB", ScreenshotShelf.sizeLabel(860_400L))
        assertEquals("999 KB", ScreenshotShelf.sizeLabel(999_499L))
        assertEquals("1.0 MB", ScreenshotShelf.sizeLabel(999_500L))
        assertEquals("9.9 MB", ScreenshotShelf.sizeLabel(9_949_999L))
        assertEquals("10 MB", ScreenshotShelf.sizeLabel(9_950_000L))
        assertEquals("1.2 MB", ScreenshotShelf.sizeLabel(1_234_567L))
        assertEquals("9.9 MB", ScreenshotShelf.sizeLabel(9_940_000L))
        assertEquals("14 MB", ScreenshotShelf.sizeLabel(14_200_000L))
    }
}
