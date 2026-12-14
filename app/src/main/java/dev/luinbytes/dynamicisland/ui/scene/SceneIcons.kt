package dev.luinbytes.dynamicisland.ui.scene

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** A built-in glyph at [size], drawn in [tint]. */
@Composable
internal fun GlyphImage(glyph: IslandGlyph, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Image(
        painter = rememberVectorPainter(SceneGlyphs.vector(glyph)),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint),
    )
}

/** An activity's icon with nothing behind it, for the compact pill, bubbles and small labels. */
@Composable
internal fun IslandIconView(icon: IslandIcon, accent: Color, size: Dp, modifier: Modifier = Modifier) {
    when (icon) {
        is IslandIcon.Glyph -> GlyphImage(icon.glyph, accent, size, modifier)

        is IslandIcon.Image -> BitmapImage(
            bitmap = icon.bitmap,
            size = size,
            shape = if (icon.circular) CircleShape else RoundedCornerShape(6.dp),
            fallbackTint = accent,
            modifier = modifier,
        )

        is IslandIcon.Platform, is IslandIcon.App -> {
            val loaded = rememberLoadedIcon(icon, size)
            when {
                loaded.bitmap != null -> Image(
                    bitmap = loaded.bitmap,
                    contentDescription = null,
                    modifier = modifier.size(size),
                    colorFilter = if (icon is IslandIcon.Platform && icon.tintable) ColorFilter.tint(accent) else null,
                )
                loaded.failed -> GlyphImage(IslandGlyph.APP, accent, size, modifier)
                // Still loading: hold the space so nothing shifts when the icon arrives.
                else -> Box(modifier.size(size))
            }
        }
    }
}

/**
 * The icon as a self-contained tile for cards: photos fill the tile, glyphs and monochrome icons
 * sit on a soft wash of the accent, and full-colour app icons are shown as they are.
 */
@Composable
internal fun IconTile(
    icon: IslandIcon,
    accent: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    circular: Boolean = false,
    corner: Dp = size * 0.24f,
) {
    val shape: Shape = if (circular || (icon is IslandIcon.Image && icon.circular)) {
        CircleShape
    } else {
        RoundedCornerShape(corner)
    }
    val monochrome = icon is IslandIcon.Glyph || (icon is IslandIcon.Platform && icon.tintable)
    when {
        icon is IslandIcon.Image -> BitmapImage(icon.bitmap, size, shape, accent, modifier)
        monochrome -> Box(
            modifier = modifier.size(size).background(accent.copy(alpha = 0.18f), shape),
            contentAlignment = Alignment.Center,
        ) {
            IslandIconView(icon, accent, size * 0.56f)
        }
        else -> Box(modifier.size(size).clip(shape), contentAlignment = Alignment.Center) {
            IslandIconView(icon, accent, size)
        }
    }
}

@Composable
internal fun BitmapImage(
    bitmap: Bitmap,
    size: Dp,
    shape: Shape,
    fallbackTint: Color,
    modifier: Modifier = Modifier,
) {
    // Another app owns this bitmap and may recycle it under us; drawing it then would crash.
    val image = remember(bitmap) { if (bitmap.isRecycled) null else runCatching { bitmap.asImageBitmap() }.getOrNull() }
    if (image == null || bitmap.isRecycled) {
        GlyphImage(IslandGlyph.APP, fallbackTint, size, modifier)
    } else {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = modifier.size(size).clip(shape),
            contentScale = ContentScale.Crop,
        )
    }
}

/** Another app's bitmap as something a canvas can draw, or null when it is missing or already recycled. */
@Composable
internal fun rememberImage(bitmap: Bitmap?): ImageBitmap? = remember(bitmap) {
    bitmap?.takeUnless { it.isRecycled }?.let { runCatching { it.asImageBitmap() }.getOrNull() }
}

internal class LoadedIcon(val bitmap: ImageBitmap?, val failed: Boolean)

/**
 * Loads another app's icon away from the main thread. While a replacement loads the previous
 * bitmap stays up, so a notification that re-posts its icon does not flicker.
 */
@Composable
private fun rememberLoadedIcon(icon: IslandIcon, size: Dp): LoadedIcon {
    val context = LocalContext.current.applicationContext
    val sizePx = with(LocalDensity.current) { size.toPx() }.roundToInt().coerceIn(1, 512)
    val key = IconLoader.cacheKey(icon, sizePx)
    var state by remember { mutableStateOf(LoadedIcon(key?.let(IconLoader::cached), failed = false)) }
    LaunchedEffect(icon, sizePx) {
        val cached = key?.let(IconLoader::cached)
        state = if (cached != null) {
            LoadedIcon(cached, failed = false)
        } else {
            val loaded = withContext(Dispatchers.IO) { IconLoader.load(context, icon, sizePx) }
            if (loaded != null && key != null) IconLoader.store(key, loaded)
            LoadedIcon(loaded, failed = loaded == null)
        }
    }
    return state
}

internal object IconLoader {
    private const val CACHE_KB = 4 * 1024

    private val cache = object : LruCache<String, ImageBitmap>(CACHE_KB) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = max(1, value.width * value.height * 4 / 1024)
    }

    fun cached(key: String): ImageBitmap? = cache.get(key)

    fun store(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }

    /** Package plus resource identifies an icon. Icons made from raw bitmaps have no stable key. */
    fun cacheKey(icon: IslandIcon, sizePx: Int): String? = when (icon) {
        is IslandIcon.App -> "app:${icon.packageName}:$sizePx"
        is IslandIcon.Platform -> resourceKey(icon.icon)?.let { "res:${icon.packageName}:$it:$sizePx" }
        else -> null
    }

    private fun resourceKey(icon: Icon): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return try {
            if (icon.type == Icon.TYPE_RESOURCE) "${icon.resPackage}:${icon.resId}" else null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Never throws: a missing package, a revoked URI or a broken drawable all mean "no icon". */
    fun load(context: Context, icon: IslandIcon, sizePx: Int): ImageBitmap? = try {
        val drawable: Drawable? = when (icon) {
            is IslandIcon.Platform -> icon.icon.loadDrawable(context)
            is IslandIcon.App -> context.packageManager.getApplicationIcon(icon.packageName)
            else -> null
        }
        drawable?.let { rasterize(it, sizePx) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun rasterize(drawable: Drawable, sizePx: Int): ImageBitmap {
        val bitmap = createBitmap(sizePx, sizePx)
        val intrinsicW = drawable.intrinsicWidth
        val intrinsicH = drawable.intrinsicHeight
        var width = sizePx
        var height = sizePx
        if (intrinsicW > 0 && intrinsicH > 0 && intrinsicW != intrinsicH) {
            // Keep the proportions of a non-square icon, centred in the square.
            if (intrinsicW > intrinsicH) {
                height = (sizePx * intrinsicH / intrinsicW.toFloat()).roundToInt()
            } else {
                width = (sizePx * intrinsicW / intrinsicH.toFloat()).roundToInt()
            }
        }
        val left = (sizePx - width) / 2
        val top = (sizePx - height) / 2
        val copy = drawable.mutate()
        copy.setBounds(left, top, left + width, top + height)
        copy.draw(Canvas(bitmap))
        return bitmap.asImageBitmap()
    }
}
