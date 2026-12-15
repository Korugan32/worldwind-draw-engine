package com.tcsappdev.worldwinddraw.adapter.layer

import com.tcsappdev.worldwinddraw.adapter.mapper.imageSourceFromPixels
import com.tcsappdev.worldwinddraw.core.raster.PixelImage
import com.tcsappdev.worldwinddraw.core.style.ColorRgba
import earth.worldwind.render.image.ImageSource
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The icons [DrawLayer] draws its edit handles with: [vertexHandleImage] is a round vertex handle, [midpointHandleImage] a round midpoint
 * handle with a "+" in it. Each returns `null` where the platform can't make an image from pixels (the JS target), in which case [DrawLayer]
 * falls back to a plain coloured square.
 *
 * Drawn at twice their on-screen size so they stay crisp; [DrawLayer] scales them back down with `imageScale`. One image is made per colour
 * combination and shared: WWK compares an [ImageSource] by reference, so a fresh one per rebuild would defeat its texture cache.
 */
internal fun vertexHandleImage(ring: ColorRgba, fill: ColorRgba): ImageSource? =
    HandleImageCache.get(Triple(ring, fill, null)) { handleImage(fill, ring, ringRadius = 14.5f, ringWidth = 3f, plus = null) }

/** See [vertexHandleImage]. [plus] is the "+" in the middle. */
internal fun midpointHandleImage(ring: ColorRgba, fill: ColorRgba, plus: ColorRgba): ImageSource? =
    HandleImageCache.get(Triple(ring, fill, plus)) { handleImage(fill, ring, ringRadius = 15.75f, ringWidth = 2.5f, plus = plus) }

/** A white ring, to be tinted, [diameter] pixels across on its outside: what a selected marker is circled with. */
internal fun ringImage(diameter: Int, width: Float): ImageSource? = HandleImageCache.get(Pair(diameter, width)) {
    val middle = diameter / 2f
    PixelImage(diameter, diameter, IntArray(diameter * diameter) { i ->
        val d = hypot(i % diameter + 0.5f - middle, i / diameter + 0.5f - middle)
        ((covered(width / 2 - abs(d - (middle - 0.5f - width / 2))) * 255).roundToInt() shl 24) or 0xFFFFFF
    })
}

/**
 * The diameter, in the handle image's own pixels, of the visible disc inside each handle
 * image. The images are 48px squares with a 34px disc, so [DrawLayer] scales them by
 * `desiredDiameter / HANDLE_IMAGE_DISC_DIAMETER` to make the disc come out at exactly the
 * diameter [com.tcsappdev.worldwinddraw.core.style.HandleStyle] asks for.
 */
internal const val HANDLE_IMAGE_DISC_DIAMETER = 34.0

private const val IMAGE_SIZE = 48
private const val CENTER = IMAGE_SIZE / 2f
private const val DISC_RADIUS = (HANDLE_IMAGE_DISC_DIAMETER / 2).toFloat()
private const val SHADOW_OPACITY = 0.3f
private const val SHADOW_BLUR = 5f
private const val PLUS_ARM = 7f
private const val PLUS_WIDTH = 3.5f
private val SHADOW = ColorRgba(0, 0, 0)

/** A disc with a ring, a soft drop shadow and, for a midpoint, a "+" that reads as "drag me to add a point here". */
private fun handleImage(fill: ColorRgba, ring: ColorRgba, ringRadius: Float, ringWidth: Float, plus: ColorRgba?): PixelImage =
    PixelImage(IMAGE_SIZE, IMAGE_SIZE, IntArray(IMAGE_SIZE * IMAGE_SIZE) { i ->
        val x = i % IMAGE_SIZE + 0.5f - CENTER
        val y = i / IMAGE_SIZE + 0.5f - CENTER
        val d = hypot(x, y)
        val pixel = Pixel()
        pixel.paint(SHADOW, SHADOW_OPACITY * fill.alpha / 255f * ((DISC_RADIUS + SHADOW_BLUR - hypot(x, y - 1.5f)) / SHADOW_BLUR).coerceIn(0f, 1f))
        pixel.paint(fill, covered(DISC_RADIUS - d) * fill.alpha / 255f)
        pixel.paint(ring, covered(ringWidth / 2 - abs(d - ringRadius)) * ring.alpha / 255f)
        if (plus != null) {
            val across = min(hypot(max(abs(x) - PLUS_ARM, 0f), y), hypot(x, max(abs(y) - PLUS_ARM, 0f)))
            pixel.paint(plus, covered(PLUS_WIDTH / 2 - across) * plus.alpha / 255f)
        }
        pixel.argb()
    })

/** How much of a pixel lies inside a shape whose edge is [inside] pixels away from its middle. */
private fun covered(inside: Float) = (inside + 0.5f).coerceIn(0f, 1f)

/** Colours painted over one another, premultiplied while they add up. */
private class Pixel {
    private var r = 0f
    private var g = 0f
    private var b = 0f
    private var a = 0f

    fun paint(color: ColorRgba, opacity: Float) {
        val keep = 1 - opacity
        r = r * keep + color.red * opacity
        g = g * keep + color.green * opacity
        b = b * keep + color.blue * opacity
        a = a * keep + opacity
    }

    fun argb(): Int {
        if (a <= 0f) return 0
        fun channel(value: Float) = (value / a).roundToInt().coerceIn(0, 255)
        return ((a * 255).roundToInt().coerceIn(0, 255) shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }
}

// Bounded so a host that scrubs a colour (a picker, a slider) can't grow it without limit; when full it is emptied and made again as needed.
private object HandleImageCache {
    private const val MAX_IMAGES = 24
    private val images = HashMap<Any, ImageSource>()

    fun get(key: Any, draw: () -> PixelImage): ImageSource? {
        images[key]?.let { return it }
        val image = imageSourceFromPixels(draw()) ?: return null
        if (images.size >= MAX_IMAGES) images.clear()
        images[key] = image
        return image
    }
}
