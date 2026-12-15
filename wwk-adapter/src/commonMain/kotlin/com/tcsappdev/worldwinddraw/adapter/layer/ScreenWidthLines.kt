package com.tcsappdev.worldwinddraw.adapter.layer

import earth.worldwind.draw.DrawContext
import earth.worldwind.draw.DrawableSurfaceShape
import earth.worldwind.draw.DrawableTerrain
import earth.worldwind.geom.Angle
import earth.worldwind.geom.Vec3
import earth.worldwind.render.RenderContext
import earth.worldwind.render.Texture
import earth.worldwind.render.program.TriangleShaderProgram
import earth.worldwind.util.kgl.KglUniformLocation
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round

/**
 * Keeps lines on the ground as wide as asked on the screen. WWK draws them into a texture per terrain tile, measuring their width in that
 * texture's pixels, so a line grows and shrinks with the tile as the camera zooms, and is thinner one way than the other away from the equator.
 *
 * WWK draws the ground shapes that follow each other in one go, the way the first of them says. This one has nothing to draw itself: offered
 * just before the others, it only makes their widths be measured in pixels of the screen.
 */
internal class ScreenWidthLines(rc: RenderContext, dynamic: Boolean, private val lineScale: Float) : DrawableSurfaceShape() {
    private val globe = rc.globe
    private val pixelsPerRadian = 1.0 / rc.pixelSizeAtDistance(1.0)
    private val a = Vec3()
    private val b = Vec3()
    private var widthStep = 0

    init {
        drawState.program = if (rc.hasShadowLayer) rc.getShaderProgram { ScreenLineProgramShadow() } else rc.getShaderProgram { ScreenLineProgram() }
        drawState.isLine = true
        isDynamic = dynamic
    }

    override fun textureHash(): Int = widthStep

    override fun drawShapesToTexture(dc: DrawContext, terrain: DrawableTerrain): Texture? {
        val tile = terrain.sector
        val hasShapes = dc.scratchList.any {
            it !== this && it is DrawableSurfaceShape && it.offset == terrain.offset && it.sector.intersectsOrNextTo(tile)
        }
        if (!hasShapes) return null
        // On every tile with shapes, so that its texture is made again when the width has to change.
        sector.copy(tile)
        offset = terrain.offset

        val distance = distanceToGround(dc, terrain)
        val width = metersBetween(tile.centroidLatitude, tile.minLongitude, tile.centroidLatitude, tile.maxLongitude)
        val height = metersBetween(tile.minLatitude, tile.centroidLongitude, tile.maxLatitude, tile.centroidLongitude)
        val heightOnScreen = height * pixelsPerRadian / distance
        // In steps, so that a zoom doesn't make every texture again on every frame; each tile steps at its own moment, to share the work out.
        val phase = (tile.hashCode() and 0xff) / 256.0
        widthStep = round(log2(heightOnScreen) * STEPS_PER_DOUBLING + phase).toInt()
        val steppedHeight = 2.0.pow((widthStep - phase) / STEPS_PER_DOUBLING)

        val program = drawState.program as? ScreenLineProgram ?: return null
        if (!program.useProgram(dc)) return null
        program.loadTileOnScreen((steppedHeight * width / height / lineScale).toFloat(), (steppedHeight / lineScale).toFloat())
        return super.drawShapesToTexture(dc, terrain)
    }

    // The tile's own origin is at sea level: seen from 500 m above a plain that is 1,000 m high it would count as three times as far.
    private fun distanceToGround(dc: DrawContext, terrain: DrawableTerrain): Double {
        if (globe.is2D) return dc.eyePoint.distanceTo(terrain.vertexOrigin).coerceAtLeast(1.0)
        val tile = terrain.sector
        val ground = globe.getElevation(tile.centroidLatitude, tile.centroidLongitude)
        globe.geographicToCartesian(tile.centroidLatitude, tile.centroidLongitude, ground, a)
        return dc.eyePoint.distanceTo(a).coerceAtLeast(1.0)
    }

    private fun metersBetween(latitude1: Angle, longitude1: Angle, latitude2: Angle, longitude2: Angle): Double {
        globe.geographicToCartesian(latitude1, longitude1, 0.0, a)
        globe.geographicToCartesian(latitude2, longitude2, 0.0, b)
        return a.distanceTo(b).coerceAtLeast(1.0)
    }

    private companion object {
        const val STEPS_PER_DOUBLING = 6
    }
}

/** WWK's own shader, with the width of a line measured on a screen of the size given to [loadTileOnScreen]. */
internal open class ScreenLineProgram(shadowsEnabled: Boolean = false) : TriangleShaderProgram(shadowsEnabled) {
    init {
        programSources = programSources.copyOf().also {
            it[VERTEX_SHADER] = it[VERTEX_SHADER].replace("screen.", "tileOnScreen.").replace("uniform vec4 screen;", "uniform vec4 tileOnScreen;")
        }
    }

    private var tileOnScreen = KglUniformLocation.NONE

    override fun initProgram(dc: DrawContext) {
        super.initProgram(dc)
        tileOnScreen = gl.getUniformLocation(program, "tileOnScreen")
    }

    fun loadTileOnScreen(width: Float, height: Float) {
        gl.uniform4f(tileOnScreen, width, height, 1f / width, 1f / height)
    }
}

internal class ScreenLineProgramShadow : ScreenLineProgram(shadowsEnabled = true)
