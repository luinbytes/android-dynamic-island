package dev.luinbytes.dynamicisland.statusbar

/** The networks the phone has saved. Only the shell may list them, see [StatusBarControlService]. */
internal object SavedNetworks {
    val COMMAND = listOf("/system/bin/cmd", "wifi", "list-networks")

    /** A row is the network's number, its name and its kind of security. The heading and "No networks" have no number. */
    private val ROW = Regex("""\d+\s+(\S.*?)\s+\S+\s*""")

    fun names(printed: String): Set<String> = printed.lines().mapNotNullTo(LinkedHashSet()) { ROW.matchEntire(it)?.groupValues?.get(1) }
}
