package com.tcsappdev.worldwinddraw.adapter.camera

import com.tcsappdev.worldwinddraw.core.animation.Animatable
import com.tcsappdev.worldwinddraw.core.animation.AnimationSpec
import com.tcsappdev.worldwinddraw.core.animation.Easing
import earth.worldwind.WorldWind
import earth.worldwind.geom.Angle.Companion.degrees
import earth.worldwind.geom.LookAt

/**
 * Turns the camera to [heading] (degrees clockwise from north) and tilts it to [tilt] (degrees from looking straight down) around the point
 * it looks at, the one at the centre of the screen: that point stays where it is. The heading turns the short way.
 *
 * Play it on the draw engine (`WorldWindDrawEngine.play`). Where it starts is read on the first tick. [onFrame] is called after each tick
 * (ask the window to draw again there), [onFinished] once at the end.
 */
public class CameraOrbit(
    private val worldWind: WorldWind,
    private val heading: Double,
    private val tilt: Double,
    private val spec: AnimationSpec = AnimationSpec(DEFAULT_DURATION_MS, SMOOTH),
    private val onFrame: () -> Unit = {},
    private val onFinished: () -> Unit = {},
) : Animatable {
    private var start: LookAt? = null
    private var elapsedMs = 0L
    private var finished = false

    override fun onTick(deltaMs: Long) {
        if (finished) return
        val from = start ?: worldWind.cameraAsLookAt(LookAt()).also { start = it }
        elapsedMs += deltaMs
        val fraction = if (spec.durationMs <= 0) 1f else (elapsedMs.toFloat() / spec.durationMs).coerceIn(0f, 1f)
        val t = spec.easing.transform(fraction).toDouble()
        val fromHeading = from.heading.inDegrees
        val fromTilt = from.tilt.inDegrees
        val toHeading = fromHeading + (((heading - fromHeading + 540.0) % 360.0) - 180.0) * t
        val toTilt = fromTilt + (tilt - fromTilt) * t
        val look = LookAt(from).apply {
            this.heading = toHeading.degrees
            this.tilt = toTilt.degrees
        }
        worldWind.cameraFromLookAt(look)
        onFrame()
        if (fraction >= 1f) {
            finished = true
            onFinished()
        }
    }

    public companion object {
        /** How long an orbit takes if no [AnimationSpec] is given: short, as for a button that turns the map. */
        public const val DEFAULT_DURATION_MS: Long = 450

        /** Starts and ends slowly (smoothstep). */
        public val SMOOTH: Easing = Easing { it * it * (3f - 2f * it) }
    }
}
