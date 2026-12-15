package com.cosmod.launcherglass.ui

import com.cosmod.launcherglass.xposed.WidgetMaterialSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSettingsTest {
    @Test fun materialRangeCoversFrostedLiquidAndChristmas() {
        assertEquals(0, WidgetSettings.MATERIAL_FROSTED)
        assertEquals(1, WidgetSettings.MATERIAL_LIQUID)
        assertEquals(2, WidgetSettings.MATERIAL_CHRISTMAS)
        assertEquals(0..2, WidgetSettings.range(SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL))
        assertEquals(WidgetSettings.MATERIAL_LIQUID, WidgetSettings.integers[SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL])
        assertEquals(0..1, WidgetSettings.range(WidgetSettings.SCOPE))
        assertEquals(0..1, WidgetSettings.range(SettingsProvider.KEY_PHOTO_WIDGET_STYLE))
    }

    @Test fun backdropChangedDetectsMaterialSwitches() {
        val base = WidgetMaterialSettings(
            enabled = true,
            allWidgets = true,
            liquid = true,
            christmas = false,
            radius = 10,
            blurTransparency = 0,
            customFrame = false,
            corner = 28,
            shade = 35,
            rim = 35,
            opacity = 55,
            fade = 40,
            fadeHeight = 65,
            fadeSmoothness = 90,
            tint = false,
            hue = 0,
            saturation = 32,
            lightness = 0,
            tintTransparency = 0,
            width = 40,
            distortion = 50,
            dispersion = 0,
        )
        val frosted = base.copy(liquid = false, christmas = false)
        val christmas = base.copy(liquid = false, christmas = true)
        assertFalse(base.backdropChanged(base.copy(rim = 80)))
        assertTrue(frosted.backdropChanged(base))
        assertTrue(christmas.backdropChanged(frosted))
        assertTrue(christmas.backdropChanged(base))
    }
}
