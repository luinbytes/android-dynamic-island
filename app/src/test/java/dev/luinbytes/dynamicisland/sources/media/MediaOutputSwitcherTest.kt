package dev.luinbytes.dynamicisland.sources.media

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.media.session.MediaSession
import android.os.UserHandle
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.sources.media.MediaOutputSwitcher.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Which way into the phone's output switcher is taken. The Android version is passed in, so one
 * test phone stands for all of them; what the package manager knows is set up for each case.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaOutputSwitcherTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val packages get() = shadowOf(context.packageManager)
    private val player = "com.example.player"

    @Before
    fun setUp() = MediaOutputSwitcher.clear()

    @After
    fun tearDown() = MediaOutputSwitcher.clear()

    private fun install(packageName: String, system: Boolean) {
        packages.installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                applicationInfo = ApplicationInfo().apply {
                    this.packageName = packageName
                    flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
                }
            },
        )
    }

    private fun addDialogReceiver(packageName: String, system: Boolean) {
        install(packageName, system)
        val component = ComponentName(packageName, "$packageName.Receiver")
        packages.addOrUpdateReceiver(
            ActivityInfo().apply {
                this.packageName = packageName
                name = component.className
                exported = true
                applicationInfo = context.packageManager.getApplicationInfo(packageName, 0)
            },
        )
        packages.addIntentFilterForReceiver(component, IntentFilter(MediaOutputSwitcher.ACTION_DIALOG))
    }

    private fun addPanel(packageName: String, system: Boolean) {
        install(packageName, system)
        val component = ComponentName(packageName, "$packageName.Panel")
        packages.addOrUpdateActivity(
            ActivityInfo().apply {
                this.packageName = packageName
                name = component.className
                exported = true
                applicationInfo = context.packageManager.getApplicationInfo(packageName, 0)
            },
        )
        packages.addIntentFilterForActivity(component, IntentFilter(MediaOutputSwitcher.ACTION_PANEL).apply { addCategory(Intent.CATEGORY_DEFAULT) })
    }

    private fun lastBroadcast(): Intent? = shadowOf(context).broadcastIntents.lastOrNull()

    @Test
    fun thePhonesOwnSheetIsAskedForWithEverythingItReads() {
        addDialogReceiver(MediaOutputSwitcher.SYSTEM_UI, system = true)
        assertEquals(Route.DIALOG, MediaOutputSwitcher.route(context, sdk = 33))
        val token = MediaSession(context, "test").sessionToken

        assertTrue(MediaOutputSwitcher.show(context, player, token, sdk = 33))

        val sent = lastBroadcast()!!
        assertEquals("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG", sent.action)
        assertEquals("com.android.systemui", sent.`package`)
        assertEquals(player, sent.getStringExtra("package_name"))
        assertNotNull("Android 17 wants the user", sent.getParcelableExtra("user_handle", UserHandle::class.java))
        assertEquals(token, sent.getParcelableExtra("key_media_session_token", MediaSession.Token::class.java))
        assertTrue(sent.flags and Intent.FLAG_RECEIVER_FOREGROUND != 0)
        assertNull("no activity is started on this route", shadowOf(context).nextStartedActivity)
    }

    @Test
    fun aReceiverThatIsNotPartOfThePhoneIsIgnored() {
        // The request is addressed to the phone's own interface; this one only pretends by its package.
        addDialogReceiver(MediaOutputSwitcher.SYSTEM_UI, system = false)
        addPanel("com.android.settings", system = true)
        assertEquals(Route.PANEL, MediaOutputSwitcher.route(context, sdk = 33))
    }

    @Test
    fun withoutTheSheetTheSettingsPanelOpensForThePlayer() {
        addPanel("com.android.settings", system = true)
        assertEquals(Route.PANEL, MediaOutputSwitcher.route(context, sdk = 33))

        assertTrue(MediaOutputSwitcher.show(context, player, null, sdk = 33))

        val started = shadowOf(context).nextStartedActivity
        assertEquals("com.android.settings.panel.action.MEDIA_OUTPUT", started.action)
        assertEquals("com.android.settings", started.`package`)
        assertEquals(player, started.getStringExtra("com.android.settings.panel.extra.PACKAGE_NAME"))
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertNull(lastBroadcast())
    }

    @Test
    fun android10And11NeverUseTheSheet() {
        addDialogReceiver(MediaOutputSwitcher.SYSTEM_UI, system = true)
        addPanel("com.android.settings", system = true)
        assertEquals(Route.PANEL, MediaOutputSwitcher.route(context, sdk = 30))
        MediaOutputSwitcher.clear()
        assertEquals(Route.PANEL, MediaOutputSwitcher.route(context, sdk = 29))
    }

    @Test
    fun aPanelFromAnAppThatIsNotPartOfThePhoneIsNotOpened() {
        addPanel("com.example.imposter", system = false)
        assertEquals(Route.VOLUME_PANEL, MediaOutputSwitcher.route(context, sdk = 33))
        assertTrue(MediaOutputSwitcher.show(context, player, null, sdk = 33))
        assertEquals(Settings.Panel.ACTION_VOLUME, shadowOf(context).nextStartedActivity.action)
    }

    @Test
    fun android8And9HaveNoWayIn() {
        addDialogReceiver(MediaOutputSwitcher.SYSTEM_UI, system = true)
        assertEquals(Route.NONE, MediaOutputSwitcher.route(context, sdk = 28))
        assertFalse(MediaOutputSwitcher.show(context, player, null, sdk = 28))
        assertNull(lastBroadcast())
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun theWayInIsFoundOnceAndForgottenWhenAsked() {
        assertEquals(Route.VOLUME_PANEL, MediaOutputSwitcher.route(context, sdk = 33))
        addDialogReceiver(MediaOutputSwitcher.SYSTEM_UI, system = true)
        assertEquals("kept", Route.VOLUME_PANEL, MediaOutputSwitcher.route(context, sdk = 33))
        MediaOutputSwitcher.clear()
        assertEquals(Route.DIALOG, MediaOutputSwitcher.route(context, sdk = 33))
    }

    @Test
    fun aStartThatThrowsIsAPlainNo() {
        addPanel("com.android.settings", system = true)
        addDialogReceiver(MediaOutputSwitcher.SYSTEM_UI, system = true)
        val refusing = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent?) = throw SecurityException("not from the background")
            override fun sendBroadcast(intent: Intent?) = throw IllegalStateException("no")
            override fun getApplicationContext(): Context = this
        }
        assertFalse(MediaOutputSwitcher.show(refusing, player, null, sdk = 33))
        MediaOutputSwitcher.clear()
        assertFalse(MediaOutputSwitcher.show(refusing, player, null, sdk = 30))
    }
}
