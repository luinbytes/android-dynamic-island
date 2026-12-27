package dev.luinbytes.dynamicisland.sources.notification

import android.app.Application
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which two icons count as one picture, so a load already running is not started over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LargeIconLoaderTest {
    private val loader = LargeIconLoader(ApplicationProvider.getApplicationContext<Application>(), Handler(Looper.getMainLooper()))

    @Test
    fun theSameLinkOrResourceIsTheSamePicture() {
        val link = "content://maps.example/arrow/1"
        assertTrue(loader.sameIcon(Icon.createWithContentUri(link), Icon.createWithContentUri(Uri.parse(link))))
        assertTrue(loader.sameIcon(Icon.createWithResource("com.example", 7), Icon.createWithResource("com.example", 7)))
        val one = Icon.createWithBitmap(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
        assertTrue(loader.sameIcon(one, one))
    }

    @Test
    fun anotherLinkResourceOrKindIsAnotherPicture() {
        assertFalse(loader.sameIcon(Icon.createWithContentUri("content://maps.example/arrow/1"), Icon.createWithContentUri("content://maps.example/arrow/2")))
        assertFalse(loader.sameIcon(Icon.createWithResource("com.example", 7), Icon.createWithResource("com.example", 8)))
        assertFalse(loader.sameIcon(Icon.createWithResource("com.example", 7), Icon.createWithResource("com.other", 7)))
        assertFalse(loader.sameIcon(Icon.createWithContentUri("content://maps.example/arrow/1"), Icon.createWithResource("com.example", 7)))
        // Pixels are not compared: two bitmaps are two pictures.
        val pixels = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        assertFalse(loader.sameIcon(Icon.createWithBitmap(pixels), Icon.createWithBitmap(pixels)))
    }

    /** Android 8 has the type and the link of an icon, but not in public. */
    @Test
    @Config(sdk = [27])
    fun theSameLinkIsTheSamePictureOnAndroid8Too() {
        val link = "content://maps.example/arrow/1"
        assertTrue(loader.sameIcon(Icon.createWithContentUri(link), Icon.createWithContentUri(link)))
        assertFalse(loader.sameIcon(Icon.createWithContentUri(link), Icon.createWithContentUri("content://maps.example/arrow/2")))
        assertFalse(loader.sameIcon(Icon.createWithContentUri(link), Icon.createWithResource("com.example", 7)))
    }
}
