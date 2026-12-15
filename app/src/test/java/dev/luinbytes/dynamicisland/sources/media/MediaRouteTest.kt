package dev.luinbytes.dynamicisland.sources.media

import android.media.AudioDeviceInfo
import dev.luinbytes.dynamicisland.core.IslandGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The words and the kind for each audio output, which the pop ups and the music card share. */
class MediaRouteTest {
    private val model = "Pixel 9 Pro XL"

    private fun describe(type: Int, name: String? = null) = MediaRoute.describeOutput(type, name, model)

    @Test
    fun thePhonesOwnSpeakerAndEarpieceSayNothing() {
        assertEquals(OutputRoute.Phone, describe(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, model))
        assertEquals(OutputRoute.Phone, describe(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE))
        assertNull(OutputRoute.Phone.name)
        assertEquals("a type nobody knows is not given a name", OutputRoute.Phone, describe(9_999, "Mystery"))
    }

    @Test
    fun everyKindOfOutputMapsToItsKind() {
        val headphones = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, 23,
        )
        for (type in headphones) assertEquals("type $type", OutputKind.HEADPHONES, describe(type, "Buds").kind)
        assertEquals("a Bluetooth LE speaker", OutputKind.SPEAKER, describe(27, "Kitchen").kind)
        val external = listOf(
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29, AudioDeviceInfo.TYPE_DOCK, 31,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_AUX_LINE,
        )
        for (type in external) assertEquals("type $type", OutputKind.EXTERNAL, describe(type, "Screen").kind)
    }

    @Test
    fun anOutputWithNoNameOfItsOwnGetsAPlainWord() {
        assertEquals(OutputRoute(OutputKind.HEADPHONES, "Headphones"), describe(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertEquals("a jack reports the phone's model", "Headphones", describe(AudioDeviceInfo.TYPE_WIRED_HEADSET, "pixel 9 pro xl").name)
        assertEquals("Bluetooth audio", describe(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "  ").name)
        assertEquals("Hearing aids", describe(23, model).name)
        assertNull("a screen with no name has no word", describe(AudioDeviceInfo.TYPE_HDMI, model).name)
    }

    @Test
    fun aNameIsKeptAndASpeakerIsToldByItsName() {
        assertEquals(OutputRoute(OutputKind.HEADPHONES, "Pixel Buds Pro"), describe(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, " Pixel Buds Pro "))
        assertEquals(OutputKind.SPEAKER, describe(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Living Room Speaker").kind)
        assertEquals(OutputKind.SPEAKER, describe(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Sony SoundBar").kind)
    }

    @Test
    fun olderAndroidNamesAnOutputOnlyWhenItIsTheOnlyOne() {
        val buds = OutputRoute(OutputKind.HEADPHONES, "Pixel Buds Pro")
        val speaker = OutputRoute(OutputKind.SPEAKER, "Kitchen")
        val screen = OutputRoute(OutputKind.EXTERNAL, "TV")
        assertEquals(OutputRoute.Phone, MediaRoute.pickLegacy(emptyList()))
        assertEquals(OutputRoute.Phone, MediaRoute.pickLegacy(listOf(OutputRoute.Phone, OutputRoute.Phone)))
        assertEquals(buds, MediaRoute.pickLegacy(listOf(OutputRoute.Phone, buds)))
        assertEquals("the same headphones listed twice are one thing", buds, MediaRoute.pickLegacy(listOf(buds, OutputRoute.Phone, buds)))
        // Which of two plays cannot be known, so no name is shown: it could be the silent one's.
        assertEquals(OutputRoute(OutputKind.HEADPHONES, null), MediaRoute.pickLegacy(listOf(speaker, buds)))
        assertEquals(OutputRoute(OutputKind.SPEAKER, null), MediaRoute.pickLegacy(listOf(screen, speaker)))
    }

    @Test
    fun eachKindHasItsDrawing() {
        assertEquals(IslandGlyph.PHONE_SPEAKER, MediaRoute.glyph(OutputKind.PHONE))
        assertEquals(IslandGlyph.HEADPHONES, MediaRoute.glyph(OutputKind.HEADPHONES))
        assertEquals(IslandGlyph.SPEAKER, MediaRoute.glyph(OutputKind.SPEAKER))
        assertEquals(IslandGlyph.SPEAKER, MediaRoute.glyph(OutputKind.EXTERNAL))
        assertEquals(IslandGlyph.CAST, MediaRoute.glyph(OutputKind.CAST))
    }
}
