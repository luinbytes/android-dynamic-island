package dev.luinbytes.dynamicisland.sources

import android.content.Context
import dev.luinbytes.dynamicisland.core.IslandAdapter

/** Placeholder: replaced by the media work package. */
object MediaSource : IslandAdapter {
    override val idPrefix = "media"
    override fun start(context: Context) = Unit
    override fun performAction(sourceId: String, actionId: String) = false
    override fun open(sourceId: String) = false
}
