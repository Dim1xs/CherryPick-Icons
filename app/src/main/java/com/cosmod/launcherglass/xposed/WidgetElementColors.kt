package com.cosmod.launcherglass.xposed

import android.graphics.*
import android.os.Bundle
import com.cosmod.launcherglass.ui.WidgetSettings

/** One profile for internal text and glyphs. */
internal object WidgetElementColors {
    var paint: Paint? = null
        private set
    val enabled get() = paint != null
    var followsBackground = false
        private set

    private data class Profile(
        val enabled: Boolean,
        val hue: Int,
        val saturation: Int,
        val brightness: Int,
        val transparency: Int,
        val followsBackground: Boolean,
    )

    private var profile: Profile? = null

    fun update(prefs: Bundle): Boolean {
        val next = Profile(
            prefs.getBoolean(WidgetSettings.LOGO_TINT, false),
            prefs.getInt(WidgetSettings.LOGO_HUE, WidgetSettings.integers.getValue(WidgetSettings.LOGO_HUE)),
            prefs.getInt(WidgetSettings.LOGO_SATURATION, WidgetSettings.integers.getValue(WidgetSettings.LOGO_SATURATION)),
            prefs.getInt(WidgetSettings.LOGO_BRIGHTNESS, WidgetSettings.integers.getValue(WidgetSettings.LOGO_BRIGHTNESS)),
            prefs.getInt(WidgetSettings.LOGO_TRANSPARENCY, WidgetSettings.integers.getValue(WidgetSettings.LOGO_TRANSPARENCY)),
            prefs.getBoolean(WidgetSettings.ELEMENTS_FOLLOW_BG, false),
        )
        if (profile == next) return false
        profile = next
        followsBackground = next.followsBackground
        paint = next.takeIf { it.enabled && !it.followsBackground }?.let { value ->
            Paint().apply {
                colorFilter = ColorMatrixColorFilter(
                    com.cosmod.launcherglass.util.WidgetElementTint.matrix(
                        WidgetMaterialSettings.color(value.hue, value.saturation, value.brightness, 0),
                        value.transparency,
                    )
                )
            }
        }
        return true
    }
}
