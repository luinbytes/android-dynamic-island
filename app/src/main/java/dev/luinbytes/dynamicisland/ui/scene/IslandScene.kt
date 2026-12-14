package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.IslandLayout

/** Gestures reported by the scene. Called on the main thread. */
interface IslandSceneActions {
    fun onTap()
    fun onLongPress()
    fun onBubbleTap(sourceId: String)
    fun onSwipe(direction: IslandSwipe)
    fun onAction(sourceId: String, actionId: String)
    fun onSeek(sourceId: String, positionMs: Long)
}

/**
 * Draws the Island and animates it towards [target].
 *
 * The scene works in display pixels. [origin] is the display position of this composable's top
 * left corner, so the same scene can run inside a tightly sized overlay window or inside a scaled
 * phone preview. It calls [onSettled] once the body has stopped moving at [target], which is when
 * the host may shrink its window.
 *
 * Placeholder: replaced by the scene work package.
 */
@Composable
fun IslandScene(
    snapshot: IslandSnapshot,
    target: IslandLayout,
    home: IslandLayout,
    settings: IslandSettings,
    origin: Offset,
    locked: Boolean,
    actions: IslandSceneActions,
    modifier: Modifier = Modifier,
    onSettled: (IslandLayout) -> Unit = {},
) {
}
