package com.cosmod.launcherglass.util

import com.cosmod.launcherglass.ui.EdgeSettings
import com.cosmod.launcherglass.ui.SettingsDefaults
import com.cosmod.launcherglass.ui.SettingsProvider
import com.cosmod.launcherglass.ui.WallpaperProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

class EdgeLightMathTest {
    @Test fun euclideanDistanceComputesExact345Hypotenuse() {
        val w = 7
        val h = 7
        val values = FloatArray(w * h) { 1e6f }
        values[1 * w + 1] = 0f // origin at (1, 1)
        EuclideanDistance.transform(values, w, h)
        assertEquals(0f, sqrt(values[1 * w + 1]), 1e-4f)
        assertEquals(3f, sqrt(values[1 * w + 4]), 1e-4f)
        assertEquals(4f, sqrt(values[5 * w + 1]), 1e-4f)
        assertEquals(5f, sqrt(values[5 * w + 4]), 1e-4f)
        assertEquals(sqrt(2f), sqrt(values[2 * w + 2]), 1e-4f)
    }

    @Test fun subpixelDepthIsContinuousAcrossBorderTouchingSquircle() {
        val size = 128
        val radius = 32f
        val alpha = ByteArray(size * size)

        fun signedDepth(x: Float, y: Float): Float {
            val hx = size * 0.5f - radius
            val hy = size * 0.5f - radius
            val qx = abs(x - size * 0.5f) - hx
            val qy = abs(y - size * 0.5f) - hy
            return if (qx > 0f && qy > 0f) radius - hypot(qx, qy) else radius - max(qx, qy)
        }

        for (y in 0 until size) {
            for (x in 0 until size) {
                var covered = 0
                for (sy in 0 until 8) {
                    for (sx in 0 until 8) {
                        if (signedDepth(x + (sx + 0.5f) / 8f, y + (sy + 0.5f) / 8f) >= 0f) covered++
                    }
                }
                alpha[y * size + x] = ((covered * 255f) / 64f).roundToInt().toByte()
            }
        }

        val depth = EuclideanDistance.subpixelDepth(alpha, size, size)
        assertEquals(0f, depth[0], 1e-4f)
        assertEquals(1f, depth[64], 1e-4f)
        assertEquals(2f, depth[size + 64], 1e-4f)

        for (x in 1..64) {
            assertTrue(
                "Expected monotonic top-row depth at x=$x: prev=${depth[x - 1]}, cur=${depth[x]}",
                depth[x] >= depth[x - 1] - 1e-4f,
            )
        }

        val core = size * (0.0035f + 0.030f * 30f / 100f)
        var minColSum = Float.POSITIVE_INFINITY
        var maxColSum = 0f
        for (x in 22..42) {
            var sum = 0f
            for (y in 0 until 12) {
                val i = y * size + x
                val cov = (alpha[i].toInt() and 255) / 255f
                if (cov > 0f) sum += cov * SpecularRidge.intensity(max(depth[i] - 0.5f, 0f), core, 16)
            }
            if (sum < minColSum) minColSum = sum
            if (sum > maxColSum) maxColSum = sum
        }
        assertTrue(
            "Expected uniform ridge brightness across corner-to-flat transition (min=$minColSum, max=$maxColSum)",
            maxColSum / minColSum < 1.15f,
        )
    }

    @Test fun subpixelDepthHandlesDegenerateMasks() {
        val empty = EuclideanDistance.subpixelDepth(ByteArray(16), 4, 4)
        assertTrue(empty.all { it == 0f })

        val solid = EuclideanDistance.subpixelDepth(ByteArray(16) { 255.toByte() }, 4, 4)
        assertEquals(1f, solid[0], 1e-4f)
        assertEquals(1f, solid[1], 1e-4f)
        assertEquals(2f, solid[1 * 4 + 1], 1e-4f)

        val single = EuclideanDistance.subpixelDepth(byteArrayOf(128.toByte()), 1, 1)
        assertEquals(0.5f, single[0], 0.01f)
    }

    @Test fun specularRidgeIsMonotonicAndSoftnessAddsShoulder() {
        assertEquals(1f, SpecularRidge.intensity(0f, 3f, 50), 1e-6f)
        assertEquals(1f, SpecularRidge.intensity(-1f, 3f, 50), 1e-6f)
        val atZero = SpecularRidge.intensity(0.5f, 3f, 50)
        val atMid = SpecularRidge.intensity(2f, 3f, 50)
        val atTail = SpecularRidge.intensity(4.5f, 3f, 50)
        assertTrue(atZero > atMid && atMid > atTail)
        val hardTail = SpecularRidge.intensity(4.5f, 3f, 0)
        val softTail = SpecularRidge.intensity(4.5f, 3f, 100)
        assertTrue(softTail > hardTail)
    }

    @Test fun contourCoverageRespectsWidthAndFeather() {
        assertEquals(0, ContourCoverage.alpha(0, 0f, 2f, 0f))
        assertEquals(255, ContourCoverage.alpha(255, 0.5f, 2f, 0f))
        assertEquals(0, ContourCoverage.alpha(255, 3.5f, 2f, 0f))
        val inner = ContourCoverage.alpha(255, 2.5f, 4f, 2f)
        val outer = ContourCoverage.alpha(255, 3.5f, 4f, 2f)
        assertTrue(inner in 1..255)
        assertTrue(outer in 0..inner)
    }

    @Test fun opticsMathStopsAreMonotonic() {
        for (spread in listOf(0, 55, 100, 150, 200)) {
            val stops = OpticsMath.edgeLightStops(spread)
            assertEquals(13, stops.size)
            assertEquals(0f, stops.first(), 1e-6f)
            assertEquals(1f, stops.last(), 1e-6f)
            for (i in 1 until stops.size) {
                assertTrue("Expected monotonic stops at $i for spread=$spread", stops[i] >= stops[i - 1])
            }
        }
    }

    @Test fun edgeSettingsAndDeveloperToggleIntegrateWithProfiles() {
        assertEquals(4, EdgeSettings.count)
        assertEquals(0..360, EdgeSettings.range(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "direction")))
        assertEquals(0..EdgeSettings.MAX_SPREAD, EdgeSettings.range(EdgeSettings.key(EdgeSettings.SURFACE_ICONS, "spread")))
        assertEquals(1..EdgeSettings.MAX_DARK_QUARTERS, EdgeSettings.range(EdgeSettings.key(EdgeSettings.SURFACE_DOCK, "dark_width_qdp")))

        assertEquals(34, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_ICONS, "strength")))
        assertEquals(100, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_ICONS, "width")))
        assertEquals(46, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_ICONS, "softness")))
        assertEquals(179, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_ICONS, "spread")))
        assertEquals(270, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_ICONS, "direction")))

        assertEquals(77, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "strength")))
        assertEquals(9, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "width")))
        assertEquals(75, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "softness")))
        assertEquals(200, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "spread")))
        assertEquals(280, SettingsDefaults.integer(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "direction")))

        val removedKeys = listOf(
            "edge_light_sensitivity",
            "edge_light_smoothing",
            "edge_icons_motion",
            "edge_folders_motion",
            "edge_photo_motion",
            "edge_dock_motion",
        )
        val portable = SettingsDefaults.portable()
        for (removed in removedKeys) {
            assertFalse("$removed must not remain in EdgeSettings.allKeys", removed in EdgeSettings.allKeys)
            assertFalse("$removed must not remain in SettingsDefaults.portable()", removed in portable)
        }

        assertTrue(portable.containsKey(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "strength")))
        assertTrue(portable.containsKey(SettingsProvider.KEY_LEGACY_GLASS_EDGE))
        val profileKeys = WallpaperProfiles.appearanceKeys()
        assertFalse(SettingsProvider.KEY_LEGACY_GLASS_EDGE in profileKeys)
        assertTrue(EdgeSettings.key(EdgeSettings.SURFACE_ICONS, "strength") in profileKeys)
        assertTrue(EdgeSettings.key(EdgeSettings.SURFACE_WIDGETS, "direction") in profileKeys)
    }
}
