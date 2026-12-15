package dev.luinbytes.dynamicisland.sources.media

import android.graphics.drawable.Icon
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.sources.MediaCustomAction

/** One place on the music card's row of buttons. */
internal sealed interface MediaButton {
    data object Toggle : MediaButton
    data object Previous : MediaButton
    data object Next : MediaButton
    data object Rewind : MediaButton
    data object FastForward : MediaButton
    data class Custom(val extra: MediaCustomAction) : MediaButton
}

/**
 * Which buttons the music card shows and in what order. Nothing here is invented: every button
 * is a command the player offers right now. The places are filled the way the phone's own media
 * player fills them, so a podcast app gets its skip buttons where it expects them.
 */
internal object MediaButtons {
    const val ID_PREVIOUS = "previous"
    const val ID_TOGGLE = "toggle"
    const val ID_NEXT = "next"
    const val ID_REWIND = "rewind"
    const val ID_FORWARD = "forward"

    /**
     * Custom button ids are this followed by a number [MediaCustomButtons] hands out. The
     * player's own action string stays out of the id, because ids are written to the debug log.
     */
    const val CUSTOM_PREFIX = "custom:"

    /** The most buttons the row ever holds: five 48 dp targets fit the narrowest card. */
    const val MAX = 5

    /**
     * The row from left to right.
     *
     * 1. Middle: play or pause, when the player offers it.
     * 2. Left of it: Previous. Without one, the player's next own button, unless it asked for
     *    the place to be kept free (a track with nothing before it).
     * 3. Right of it: Next, by the same rule.
     * 4. Far right, then far left: the player's remaining own buttons.
     *
     * Rewind and fast forward take a side place only when the player has neither previous or next
     * for it nor any button of its own. Podcast apps offer both and also publish skip buttons
     * with the real number of seconds on them; drawing both pairs would be worse than either.
     *
     * @param custom the player's own buttons, in the order it publishes them
     * @param extras false when "Extra player buttons" is off, which leaves the standard three
     */
    fun layout(
        hasPrevious: Boolean,
        hasNext: Boolean,
        hasRewind: Boolean,
        hasFastForward: Boolean,
        custom: List<MediaCustomAction>,
        reservePrevious: Boolean,
        reserveNext: Boolean,
        toggle: Boolean,
        extras: Boolean = true,
    ): List<MediaButton> {
        // A button with no picture cannot be drawn in a round place, and two with the same
        // action could not be told apart when pressed.
        val usable = if (extras) custom.filter { it.iconResource != 0 && it.action.isNotEmpty() }.distinctBy { it.action } else emptyList()
        val queue = ArrayDeque(usable)
        fun own(): MediaButton? = queue.removeFirstOrNull()?.let(MediaButton::Custom)
        val bare = extras && usable.isEmpty()

        val left = when {
            hasPrevious -> MediaButton.Previous
            reservePrevious -> null
            bare -> MediaButton.Rewind.takeIf { hasRewind }
            else -> own()
        }
        val right = when {
            hasNext -> MediaButton.Next
            reserveNext -> null
            bare -> MediaButton.FastForward.takeIf { hasFastForward }
            else -> own()
        }
        val farRight = own()
        val farLeft = own()
        return listOfNotNull(farLeft, left, MediaButton.Toggle.takeIf { toggle }, right, farRight)
    }

    /**
     * The buttons as the card draws them. [own] gives the id and the picture for a player's own
     * button, or null when it cannot be shown, in which case the button is left out: a stand in
     * picture on a button that likes a song would mislead.
     */
    fun actions(
        buttons: List<MediaButton>,
        playing: Boolean,
        own: (MediaCustomAction) -> Pair<String, IslandIcon>?,
    ): List<IslandAction> = buttons.mapNotNull { button ->
        when (button) {
            MediaButton.Toggle -> if (playing) {
                IslandAction(ID_TOGGLE, "Pause", IslandGlyph.PAUSE, IslandActionRole.PRIMARY)
            } else {
                IslandAction(ID_TOGGLE, "Play", IslandGlyph.PLAY, IslandActionRole.PRIMARY)
            }
            MediaButton.Previous -> IslandAction(ID_PREVIOUS, "Previous", IslandGlyph.PREVIOUS)
            MediaButton.Next -> IslandAction(ID_NEXT, "Next", IslandGlyph.NEXT)
            MediaButton.Rewind -> IslandAction(ID_REWIND, "Rewind", IslandGlyph.REWIND)
            MediaButton.FastForward -> IslandAction(ID_FORWARD, "Fast forward", IslandGlyph.FAST_FORWARD)
            is MediaButton.Custom -> own(button.extra)?.let { (id, icon) ->
                IslandAction(
                    id = id,
                    label = button.extra.name?.trim()?.takeIf { it.isNotEmpty() } ?: "More",
                    icon = icon,
                )
            }
        }
    }

    fun isCustom(actionId: String): Boolean = actionId.startsWith(CUSTOM_PREFIX)
}

/**
 * The ids and pictures of one player's own buttons, kept for as long as its session is.
 *
 * A platform [Icon] has no equals, so a new one made for every position report would make each
 * card look different from the last and publish it again, several times a second. Handing back
 * the same instance for the same drawable keeps an unchanged card equal to itself.
 */
internal class MediaCustomButtons(private val packageName: String) {
    private val icons = HashMap<Int, IslandIcon.Platform>()
    private val ids = HashMap<String, String>()
    private val actions = HashMap<String, String>()
    private var issued = 0

    /** The id and picture to publish for [extra], or null when its picture cannot be made. */
    fun button(extra: MediaCustomAction): Pair<String, IslandIcon>? {
        val icon = iconFor(extra) ?: return null
        return idFor(extra.action) to icon
    }

    /** The player's action string behind a button id this session handed out, or null. */
    fun actionFor(actionId: String): String? = actions[actionId]

    private fun idFor(action: String): String = ids.getOrPut(action) {
        // A player that renames its actions on every track must not grow this without end. The
        // numbers never start over, so a press on an id from before the clear matches nothing.
        if (ids.size >= LIMIT) {
            ids.clear()
            actions.clear()
        }
        (MediaButtons.CUSTOM_PREFIX + issued++).also { actions[it] = action }
    }

    private fun iconFor(extra: MediaCustomAction): IslandIcon.Platform? {
        if (extra.iconResource == 0) return null
        icons[extra.iconResource]?.let { return it }
        if (icons.size >= LIMIT) icons.clear()
        val icon = try {
            IslandIcon.Platform(Icon.createWithResource(packageName, extra.iconResource), packageName)
        } catch (_: RuntimeException) {
            return null
        }
        icons[extra.iconResource] = icon
        return icon
    }

    private companion object {
        const val LIMIT = 24
    }
}
