package com.tcsappdev.worldwinddraw.adapter.engine

import earth.worldwind.WorldWindow

/**
 * Puts the engine on [window]: adds its layer, gives it the touches on the map and lets it ask the window to draw again. WorldWind's
 * `WorldWindow` is a different class on each platform, so this is a function of each platform and the host's code on that platform calls it.
 */
public fun WorldWindDrawEngine.attachTo(window: WorldWindow) {
    window.engine.layers.addLayer(layer)
    window.selectDragDetector.callback = input
    attachScreen(window.engine) { window.selectDragDetector.callback }
    // Nothing here is done by a double tap, but WWK takes a second tap soon after the first for one: a point placed quickly would be lost.
    window.selectDragDetector.doubleTapTimeoutMs = -1
    // WWK allows a tap to slip 10 physical pixels, which is about 3 points on a phone: less than a finger does.
    window.selectDragDetector.tapSlopPx = TAP_SLOP_POINTS * window.contentScaleFactor
    onRedrawNeeded(window::requestRedraw)
}

private const val TAP_SLOP_POINTS = 10.0
