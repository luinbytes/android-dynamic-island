package dev.luinbytes.dynamicisland.sources

import android.content.Context
import dev.luinbytes.dynamicisland.core.IslandAdapter

/** Placeholder: replaced by the device work package. */
object DeviceSource : IslandAdapter {
    override val idPrefix = "system"
    override fun start(context: Context) = Unit
    override fun performAction(sourceId: String, actionId: String) = false
    override fun open(sourceId: String) = false
}
