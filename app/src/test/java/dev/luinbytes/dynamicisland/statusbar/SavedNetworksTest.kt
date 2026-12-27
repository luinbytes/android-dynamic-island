package dev.luinbytes.dynamicisland.statusbar

import org.junit.Assert.assertEquals
import org.junit.Test

/** The names in what `cmd wifi list-networks` prints, in the columns Android's own shell command writes. */
class SavedNetworksTest {
    private fun row(id: Int, name: String, security: String) = String.format("%-12d %-32s %-4s", id, name, security)

    @Test
    fun aNameIsWhatStandsBetweenItsNumberAndItsSecurity() {
        val printed = listOf(
            "Network Id      SSID                         Security type",
            row(0, "Home 5G", "wpa2-psk"),
            row(0, "Home 5G", "wpa3-sae"),
            row(12, "Cafe  Guest 2", "open"),
            row(3, "A name of exactly thirty two chr", "wpa2-psk"),
        ).joinToString("\n")
        assertEquals(setOf("Home 5G", "Cafe  Guest 2", "A name of exactly thirty two chr"), SavedNetworks.names(printed))
    }

    @Test
    fun anythingElseNamesNothing() {
        for (printed in listOf("", "No networks", "cmd: Can't find service: wifi", "Unknown command: list-networks")) {
            assertEquals(printed, emptySet<String>(), SavedNetworks.names(printed))
        }
    }
}
