package dev.luinbytes.dynamicisland.ui.scene

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandUnread
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandSizing

/** What stands for one conversation of the unread stack: its photo, or a letter on a colour. */
internal sealed interface UnreadFace {
    data class Photo(val bitmap: Bitmap) : UnreadFace

    data class Initial(val letter: String, val color: Int) : UnreadFace
}

/**
 * The colours a face without a photo is drawn on, light enough for a dark letter. A name always
 * gets the same one, so a person keeps their colour from one message to the next.
 */
internal val FACE_TONES = intArrayOf(
    0xFF7CC8FF.toInt(),
    0xFFFFB45C.toInt(),
    0xFF62DACF.toInt(),
    0xFFFF8FA3.toInt(),
    0xFFB9A2FF.toInt(),
    0xFFA8E06C.toInt(),
)

/** The letter on a face without a photo. */
private val FaceInk = Color(0xFF06131C)

/**
 * The face of a row, from what may be drawn of it: [content] has already been through
 * [dev.luinbytes.dynamicisland.core.forDisplay], so on a locked phone a private conversation has
 * lost its photo and its name, and its face is the first letter of its app's name.
 */
internal fun unreadFace(content: IslandContent): UnreadFace {
    (content.icon as? IslandIcon.Image)?.let { return UnreadFace.Photo(it.bitmap) }
    val name = content.title.trim()
    val letter = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#"
    return UnreadFace.Initial(letter, FACE_TONES[Math.floorMod(name.hashCode(), FACE_TONES.size)])
}

/** What a screen reader says of the faces on a pill: how many conversations went by unread. */
internal fun unreadSpoken(count: Int): String = "$count unread"

/** Black around each face on a pill, so one that overlaps the next reads as its own circle. */
private val FaceRing = 1.5.dp

@Composable
private fun Face(face: UnreadFace, size: Dp, letterSp: Float) {
    Box(
        Modifier
            .size(size)
            .drawBehind { drawCircle(Color.Black, radius = this.size.minDimension / 2f + FaceRing.toPx()) },
        contentAlignment = Alignment.Center,
    ) {
        when (face) {
            is UnreadFace.Photo -> BitmapImage(face.bitmap, size, CircleShape, SceneColors.Ink)
            is UnreadFace.Initial -> Box(
                Modifier.size(size).background(Color(face.color), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                SceneText(face.letter, SceneType.style(letterSp.sp, FontWeight.Bold, FaceInk, lineHeight = (letterSp * 1.2f).sp))
            }
        }
    }
}

/**
 * The faces of the unread stack on the far side of a pill: the first [IslandSizing.UNREAD_SHOWN]
 * conversations in order, each partly under the next, then "+N" for the rest. Nothing in it
 * moves, so it is the same at every motion setting.
 */
@Composable
internal fun UnreadFaces(rows: List<IslandUnread>, modifier: Modifier = Modifier) {
    val shown = rows.take(IslandSizing.UNREAD_SHOWN)
    val step = IslandSizing.FACE_STEP_DP.dp
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box {
            shown.forEachIndexed { index, row ->
                Box(Modifier.offset(x = step * index)) { Face(unreadFace(row.content), IslandSizing.ICON_DP.dp, 10f) }
            }
            // The stack's own width, so what follows starts after the last face.
            Spacer(Modifier.width(IslandSizing.ICON_DP.dp + step * (shown.size - 1).coerceAtLeast(0)))
        }
        val more = rows.size - shown.size
        if (more > 0) {
            Spacer(Modifier.width(IslandSizing.FACE_COUNT_GAP_DP.dp))
            SceneText("+$more", SceneType.Compact.copy(color = SceneColors.InkSecondary))
        }
    }
}

/** The name on a conversation's row of the unread stack's card. */
private val UnreadName = SceneType.style(IslandSizing.TEXT_SP.sp, FontWeight.Medium, lineHeight = IslandSizing.TEXT_LINE_SP.sp)

/** Its last line, under the name. */
private val UnreadLine = SceneType.style(IslandSizing.HEADER_SP.sp, color = SceneColors.InkSecondary, lineHeight = IslandSizing.HEADER_LINE_SP.sp)

/**
 * One conversation on the unread stack's card: its face, its name and its last line. The whole
 * row is the target, and a tap opens the conversation in its app.
 */
@Composable
internal fun UnreadRow(row: IslandUnread, onOpen: () -> Unit) {
    val content = row.content
    val line = content.subtitle?.trim()?.takeIf { it.isNotEmpty() }
    Row(
        Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "Open",
                onClick = onOpen,
            )
            .semantics { contentDescription = listOfNotNull(content.title.trim(), line).joinToString(", ") },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Face(unreadFace(content), IslandCards.UNREAD_FACE_DP.dp, 14f)
        Spacer(Modifier.width(IslandCards.UNREAD_FACE_GAP_DP.dp))
        Column(Modifier.weight(1f).wrapContentHeight(unbounded = true)) {
            FadingText(content.title.trim(), UnreadName, words = true)
            line?.let { FadingText(it, UnreadLine) }
        }
    }
}
