package dev.luinbytes.dynamicisland.core

import android.app.Application
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.sources.DeviceSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A level set on the card finds its owner, and only while the card really shows that level. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandLevelRoutingTest {
    private val engine = IslandStateEngine

    /** An adapter that only notes the levels it is given and answers as told. */
    private class Levels(override val idPrefix: String) : IslandAdapter {
        val seen = ArrayList<String>()
        var answer = true
        override fun start(context: android.content.Context) = Unit
        override fun performAction(sourceId: String, actionId: String) = false
        override fun open(sourceId: String) = false
        override fun setLevel(sourceId: String, value: Int): Boolean {
            seen += "$sourceId=$value"
            return answer
        }
    }

    private val owner = Levels("app")

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        IslandRuntime.adaptersForTest = listOf(owner)
    }

    @After
    fun tearDown() {
        IslandInteractor.touch(false)
        IslandRuntime.adaptersForTest = null
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
    }

    private fun show(id: String, level: IslandLevel?, sensitive: Boolean = false) = engine.upsert(
        IslandSource(
            id, IslandSourceKind.OTHER, IslandLifecycle.ACTIVE, 1L, "test", 0L, 0L,
            IslandContent(
                template = IslandTemplate.STATUS,
                icon = IslandIcon.Glyph(IslandGlyph.APP),
                accent = IslandPalette.WHITE,
                title = id,
                level = level,
                sensitive = sensitive,
            ),
        ),
    )

    @Test
    fun aLevelGoesToTheOwnerOfTheActivityAndItsAnswerComesBack() {
        show("app:a", IslandLevel(2, 10))
        assertTrue(IslandInteractor.level("app:a", 7))
        assertEquals(listOf("app:a=7"), owner.seen)
        owner.answer = false
        assertFalse("the owner refused", IslandInteractor.level("app:a", 8))
        assertEquals(listOf("app:a=7", "app:a=8"), owner.seen)
    }

    @Test
    fun nothingIsSetOnAnActivityThatIsGoneOrShowsNoLevel() {
        assertFalse(IslandInteractor.level("app:gone", 3))
        show("app:plain", level = null)
        assertFalse(IslandInteractor.level("app:plain", 3))
        show("other:a", IslandLevel(2, 10))
        assertFalse("nobody owns it", IslandInteractor.level("other:a", 3))
        assertEquals(emptyList<String>(), owner.seen)
    }

    @Test
    fun aLockedPhoneSetsNoLevelBecauseItShowsNone() {
        show("app:a", IslandLevel(2, 10))
        assertFalse(IslandRuntime.setLevel("app:a", 7, locked = true))
        assertEquals(emptyList<String>(), owner.seen)
        assertTrue(IslandRuntime.setLevel("app:a", 7, locked = false))
        assertEquals(listOf("app:a=7"), owner.seen)
    }

    @Test
    fun aDragIsOneLineInTheDebugLog() {
        show("app:a", IslandLevel(2, 10))
        IslandLog.clear()
        for (value in 1..9) IslandInteractor.level("app:a", value)
        val lines = IslandLog.lines().map { it.toString() }.filter { " level " in it }
        assertEquals("one line for nine steps: $lines", 1, lines.size)
    }

    @Test
    fun theOwnerInterfaceRefusesALevelByDefault() {
        val plain = object : IslandAdapter {
            override val idPrefix = "plain"
            override fun start(context: android.content.Context) = Unit
            override fun performAction(sourceId: String, actionId: String) = false
            override fun open(sourceId: String) = false
        }
        assertFalse(plain.setLevel("plain:a", 1))
    }

    // region The flashlight's content

    @Test
    fun aFlashlightWithLevelsCarriesTheLevelAndSaysNothingAfterItsIcon() {
        val content = DeviceSource.torchContent(27, 45)
        assertEquals(IslandLevel(27, 45), content.level)
        assertEquals("the pill has no number and no second flashlight", IslandAccessory.None, content.accessory)
        assertNull(content.subtitle)
        assertEquals(listOf(DeviceSource.ACTION_TORCH_OFF), content.actions.map { it.id })
        assertFalse("it works from the lock screen like the phone's own tile", content.sensitive)
        assertEquals("a level past the top is held to it", IslandLevel(45, 45), DeviceSource.torchContent(90, 45).level)
        assertEquals(IslandLevel(1, 45), DeviceSource.torchContent(0, 45).level)
    }

    @Test
    fun aFlashlightThatIsOnlyOnOrOffIsWhatItAlwaysWas() {
        for (content in listOf(DeviceSource.torchContent(), DeviceSource.torchContent(null, 45), DeviceSource.torchContent(1, 1))) {
            assertNull(content.level)
            assertEquals("On", content.subtitle)
            assertEquals(IslandAccessory.Glyph(IslandGlyph.FLASHLIGHT), content.accessory)
            assertEquals(1, content.actions.size)
        }
    }

    // endregion
}
