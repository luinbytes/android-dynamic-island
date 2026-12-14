package dev.luinbytes.dynamicisland.ui.scene

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.CutoutSide
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.RectPx
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The strip of body beside the camera, above the card content. It only exists when the camera
 * pushes the content down far enough to leave a usable row.
 */
internal class Band(val left: RectPx, val right: RectPx) {
    companion object {
        private const val MIN_DROP_DP = 26f
        private const val ROW_DP = 20f

        fun of(layout: IslandLayout): Band? {
            val d = layout.density
            val sensor = layout.sensor ?: return null
            val pill = layout.pill
            val body = layout.body
            if (body.isEmpty || body.top - pill.top < MIN_DROP_DP * d) return null
            if (sensor.right <= pill.left || sensor.left >= pill.right) return null
            val rowHeight = ROW_DP * d
            val minTop = pill.top + 3f * d
            val maxTop = body.top - 3f * d - rowHeight
            if (maxTop < minTop) return null
            val centre = if (layout.cutout.attachedToTop) (pill.top + sensor.bottom) / 2f else sensor.centerY
            val top = (centre - rowHeight / 2f).coerceIn(minTop, maxTop)
            // Line up with the card content, unless the rounded corner cuts in further than that.
            val radius = layout.topRadiusPx
            val depth = top - pill.top
            val corner = if (depth < radius) radius - sqrt(radius * radius - (radius - depth) * (radius - depth)) + 4f * d else 0f
            val edge = max(body.left - pill.left + 2f * d, corner)
            val gap = 10f * d
            return Band(
                left = RectPx(pill.left + edge, top, sensor.left - gap, top + rowHeight),
                right = RectPx(sensor.right + gap, top, pill.right - edge, top + rowHeight),
            )
        }
    }
}

/** What the band shows for a card, so the card can leave the same thing out. */
internal class BandPlan(val band: Band?, val icon: IslandIcon?, val label: String?, val accessory: IslandAccessory) {
    val showsAccessory: Boolean get() = band != null && accessory != IslandAccessory.None

    companion object {
        fun of(stage: Stage): BandPlan {
            val content = stage.content
            val band = Band.of(stage.layout)
            if (band == null || stage.redacted) return BandPlan(null, null, null, IslandAccessory.None)
            // Only repeat the icon up here on cards that do not already show it large.
            val icon = when (content.template) {
                IslandTemplate.TIMER -> content.icon
                IslandTemplate.MEDIA -> content.icon.takeIf { it !is IslandIcon.Image && content.artwork != null }
                else -> null
            }
            val label = content.appLabel?.takeIf { it.isNotBlank() && content.template != IslandTemplate.MESSAGE }
            val accessory = when (content.template) {
                IslandTemplate.MEDIA, IslandTemplate.CALL, IslandTemplate.STATUS -> content.accessory
                else -> IslandAccessory.None
            }
            return BandPlan(band, icon, label, accessory)
        }
    }
}

@Composable
private fun BandContent(plan: BandPlan, accent: Color, origin: Offset, sensorSide: CutoutSide) {
    val band = plan.band ?: return
    val density = LocalDensity.current.density
    val minUsable = 24f * density
    val leftOk = band.left.width >= minUsable
    val rightOk = band.right.width >= minUsable
    val hasLabel = plan.icon != null || plan.label != null
    val hasAccessory = plan.accessory != IslandAccessory.None

    @Composable
    fun Label(room: RectPx) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            plan.icon?.let { IslandIconView(it, accent, 16.dp) }
            // A name squeezed into a sliver reads worse than no name at all.
            if (plan.label != null && room.width >= 64f * density) {
                if (plan.icon != null) Spacer(Modifier.width(6.dp))
                SceneText(
                    plan.label,
                    SceneType.style(12.sp, FontWeight.Medium, SceneColors.InkSecondary),
                    Modifier.widthIn(max = (room.width / density).dp - 24.dp),
                )
            }
        }
    }

    @Composable
    fun Accessory() = AccessoryView(plan.accessory, accent, style = SceneType.style(12.sp, FontWeight.SemiBold))

    if (leftOk && rightOk && sensorSide == CutoutSide.CENTER) {
        if (hasLabel) FitBox(Modifier.placeAt(band.left, origin), Alignment.CenterStart) { Label(band.left) }
        if (hasAccessory) FitBox(Modifier.placeAt(band.right, origin), Alignment.CenterEnd) { Accessory() }
    } else {
        // A corner camera leaves one long strip: name at its start, live detail at its end.
        val strip = if (band.left.width >= band.right.width) band.left else band.right
        if (strip.width < minUsable) return
        val half = RectPx(strip.left, strip.top, strip.left + strip.width * 0.6f, strip.bottom)
        if (hasLabel) FitBox(Modifier.placeAt(half, origin), Alignment.CenterStart) { Label(half) }
        if (hasAccessory) {
            val end = RectPx(strip.right - strip.width * 0.36f, strip.top, strip.right, strip.bottom)
            FitBox(Modifier.placeAt(end, origin), Alignment.CenterEnd) { Accessory() }
        }
    }
}

/** The full card for one activity. */
@Composable
internal fun ExpandedContent(
    stage: Stage,
    origin: Offset,
    onAction: (String) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val content = stage.content
    val accent = Color(content.accent)
    val plan = BandPlan.of(stage)
    val widthDp = stage.layout.body.width / LocalDensity.current.density
    Box(Modifier.fillMaxSize()) {
        BandContent(plan, accent, origin, stage.layout.cutout.side)
        Box(Modifier.placeAt(stage.layout.body, origin)) {
            when (content.template) {
                IslandTemplate.MEDIA -> MediaCard(content, accent, widthDp, plan.showsAccessory, onAction, onSeek)
                IslandTemplate.TIMER -> TimerCard(content, accent, onAction)
                IslandTemplate.CALL -> CallCard(content, accent, plan.showsAccessory, onAction)
                IslandTemplate.PROGRESS -> HeaderCard(content, accent, onAction) { ProgressHeader(content, accent) }
                IslandTemplate.STATUS -> HeaderCard(content, accent, onAction) {
                    StatusHeader(content, accent, plan.showsAccessory)
                }
                IslandTemplate.MESSAGE -> HeaderCard(content, accent, onAction) { MessageHeader(content, accent) }
            }
        }
    }
}

@Composable
private fun TitleBlock(
    content: IslandContent,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    subtitleLines: Int = 1,
) {
    Column(modifier) {
        FadingText(content.title, if (large) SceneType.Title else SceneType.TitleSmall)
        content.subtitle?.takeIf { it.isNotBlank() }?.let {
            FadingText(it, SceneType.Body, maxLines = subtitleLines)
        }
    }
}

@Composable
private fun MediaCard(
    content: IslandContent,
    accent: Color,
    widthDp: Float,
    accessoryInBand: Boolean,
    onAction: (String) -> Unit,
    onSeek: (Long) -> Unit,
) {
    val actions = content.actions.take(5)
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = if (actions.isNotEmpty()) {
            Arrangement.SpaceBetween
        } else {
            Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
        },
    ) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (LocalReduceMotion.current) {
                Artwork(content, accent)
            } else {
                Crossfade(content.artwork, animationSpec = tween(260), label = "artwork") { art ->
                    Artwork(content.copy(artwork = art), accent)
                }
            }
            Spacer(Modifier.width(12.dp))
            TitleBlock(content, Modifier.weight(1f), large = true)
            if (!accessoryInBand && content.accessory != IslandAccessory.None) {
                Spacer(Modifier.width(12.dp))
                AccessoryView(content.accessory, accent)
                Spacer(Modifier.width(4.dp))
            }
        }
        when (val progress = content.progress) {
            null -> Unit
            is IslandProgress.Playback -> SeekRow(progress, onSeek)
            else -> Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.Center) {
                LinearProgress(progress, SceneColors.Ink, height = 4.dp)
            }
        }
        if (actions.isNotEmpty()) {
            val spacing = if (actions.size > 1) {
                ((widthDp - actions.size * TouchTarget.value) / (actions.size - 1)).coerceIn(0f, 26f)
            } else {
                0f
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(TouchTarget),
                horizontalArrangement = Arrangement.spacedBy(spacing.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEach { action -> TransportButton(action, { onAction(action.id) }) }
            }
        }
    }
}

@Composable
private fun Artwork(content: IslandContent, accent: Color) {
    val art = content.artwork
    if (art != null) {
        BitmapImage(art, 56.dp, RoundedCornerShape(12.dp), accent)
    } else {
        IconTile(content.icon, accent, 56.dp, corner = 12.dp)
    }
}

@Composable
private fun ActionCluster(actions: List<IslandAction>, accent: Color, onAction: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        actions.take(3).forEach { action -> RoundActionButton(action, accent, { onAction(action.id) }) }
    }
}

@Composable
private fun TimerCard(content: IslandContent, accent: Color, onAction: (String) -> Unit) {
    val timeStyle = SceneType.style(40.sp, FontWeight.Light, accent, lineHeight = 44.sp)
    val timeHeight = with(LocalDensity.current) { 44.sp.toDp() }
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        ActionCluster(content.actions, accent, onAction)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            FadingText(
                content.title,
                SceneType.style(13.sp, FontWeight.Medium, accent.copy(alpha = 0.7f), align = TextAlign.End),
            )
            FitBox(Modifier.fillMaxWidth().height(timeHeight), Alignment.CenterEnd) {
                val accessory = content.accessory
                val progress = content.progress
                when {
                    accessory is IslandAccessory.Countdown -> CountdownText(accessory.endElapsedRealtime, timeStyle)
                    accessory is IslandAccessory.Stopwatch -> StopwatchText(accessory.startElapsedRealtime, timeStyle)
                    // A paused clock is dimmed so it reads as stopped at a glance.
                    accessory is IslandAccessory.Frozen ->
                        SceneText(accessory.text, timeStyle.copy(color = accent.copy(alpha = 0.6f)))
                    accessory is IslandAccessory.Label -> SceneText(accessory.text, timeStyle)
                    progress is IslandProgress.Timed -> CountdownText(progress.endElapsedRealtime, timeStyle)
                    else -> content.subtitle?.let { SceneText(it, SceneType.Title.copy(color = accent)) }
                }
            }
        }
    }
}

@Composable
private fun CallCard(content: IslandContent, accent: Color, accessoryInBand: Boolean, onAction: (String) -> Unit) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        IconTile(content.icon, accent, 48.dp, circular = true)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            FadingText(content.title, SceneType.Title)
            val subtitle = content.subtitle?.takeIf { it.isNotBlank() }
            val live = content.accessory.takeIf {
                !accessoryInBand && (it is IslandAccessory.Stopwatch || it is IslandAccessory.Countdown || it is IslandAccessory.Frozen)
            }
            if (subtitle != null || live != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    subtitle?.let { FadingText(it, SceneType.Body, Modifier.weight(1f, fill = false)) }
                    if (live != null) {
                        if (subtitle != null) SceneText("  ·  ", SceneType.Body)
                        AccessoryView(live, accent, style = SceneType.Body.copy(fontWeight = FontWeight.Medium))
                    }
                }
            }
        }
        if (content.actions.isNotEmpty()) {
            Spacer(Modifier.width(12.dp))
            ActionCluster(content.actions, accent, onAction)
        }
    }
}

/**
 * The shared shape of the text cards. The header takes the height the card has without buttons
 * and centres itself in it; buttons, when there are any, add a 48 dp row underneath.
 */
@Composable
private fun HeaderCard(
    content: IslandContent,
    accent: Color,
    onAction: (String) -> Unit,
    header: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) { header() }
        if (content.actions.isNotEmpty()) {
            PillButtonRow(content.actions, accent, onAction)
            Spacer(Modifier.height(2.dp))
        }
    }
}

@Composable
private fun ProgressHeader(content: IslandContent, accent: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(content.icon, accent, 40.dp)
            Spacer(Modifier.width(12.dp))
            TitleBlock(content, Modifier.weight(1f))
        }
        val progress = content.progress
        if (progress != null) {
            Row(Modifier.height(14.dp), verticalAlignment = Alignment.CenterVertically) {
                LinearProgress(progress, accent, Modifier.weight(1f))
                if (progress is IslandProgress.Fraction && !progress.value.isNaN()) {
                    SceneText(
                        "${(progress.value.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                        SceneType.Caption.copy(textAlign = TextAlign.End),
                        Modifier.width(38.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusHeader(content: IslandContent, accent: Color, accessoryInBand: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTile(content.icon, accent, 40.dp)
        Spacer(Modifier.width(12.dp))
        TitleBlock(content, Modifier.weight(1f))
        if (!accessoryInBand && content.accessory != IslandAccessory.None) {
            Spacer(Modifier.width(12.dp))
            AccessoryView(content.accessory, accent, style = SceneType.TitleSmall)
        }
    }
}

@Composable
private fun MessageHeader(content: IslandContent, accent: Color) {
    // Larger system text leaves room for one line of the message, not two.
    val lines = if (LocalDensity.current.fontScale > 1.05f) 1 else 2
    Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
        IconTile(content.icon, accent, 40.dp, circular = content.icon is IslandIcon.Image)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            content.appLabel?.takeIf { it.isNotBlank() }?.let {
                SceneText(it.uppercase(), SceneType.Overline)
            }
            FadingText(content.title, SceneType.TitleSmall)
            content.subtitle?.takeIf { it.isNotBlank() }?.let { FadingText(it, SceneType.Body, maxLines = lines) }
        }
    }
}
