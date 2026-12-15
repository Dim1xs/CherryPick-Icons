package com.cosmod.launcherglass.ui

import android.content.SharedPreferences

internal object WidgetSettings {
    const val SCOPE = "widget_glass_scope"
    const val PHOTO_ONLY = 0
    const val ALL = 1
    const val MATERIAL_FROSTED = 0
    const val MATERIAL_LIQUID = 1
    const val MATERIAL_CHRISTMAS = 2
    const val LEGACY_ALL = "widget_glass_all"
    const val LEGACY_OPACITY = "widget_glass_content"

    const val RADIUS = "photo_widget_blur_radius"
    const val BLUR_TRANSPARENCY = "photo_widget_blur_transparency"
    const val FADE_HEIGHT = "photo_widget_fade_height"
    const val FADE_SMOOTHNESS = "photo_widget_fade_smoothness"
    const val DISPERSION = "photo_widget_glass_dispersion"
    const val BACKDROP_BRIGHTNESS = "photo_widget_backdrop_brightness"

    const val HUE = "photo_widget_tint_hue"
    const val TINT_SATURATION = "photo_widget_tint_saturation"
    const val TINT_BRIGHTNESS = "photo_widget_tint_brightness"
    const val LIGHTNESS = "photo_widget_tint_lightness"
    const val WALLPAPER_TINT = "photo_widget_wallpaper_tint"
    const val TINT_TRANSPARENCY = "photo_widget_tint_transparency"

    const val BG_TINT_ENABLED = "surface_2_tint_enabled"
    const val BG_TINT_WALLPAPER = "surface_2_tint_wallpaper"
    const val BG_TINT_HUE = "surface_2_tint_hue"
    const val BG_TINT_SATURATION = "surface_2_tint_saturation"
    const val BG_TINT_BRIGHTNESS = "surface_2_tint_brightness"
    const val BG_TINT_LIGHTNESS = "surface_2_tint_lightness"
    const val BG_TINT_OPACITY = "surface_2_tint_opacity"

    const val ELEMENTS_FOLLOW_BG = "widget_elements_follow_background"
    const val LOGO_TINT = "widget_logo_tint"
    const val LOGO_HUE = "widget_logo_hue"
    const val LOGO_SATURATION = "widget_logo_saturation"
    const val LOGO_BRIGHTNESS = "widget_logo_brightness"
    const val LOGO_TRANSPARENCY = "widget_logo_transparency"

    val booleans = mapOf(
        SettingsProvider.KEY_PHOTO_WIDGET_BLUR to false,
        SettingsProvider.KEY_PHOTO_WIDGET_TINT to false,
        WALLPAPER_TINT to false,
        BG_TINT_ENABLED to false,
        BG_TINT_WALLPAPER to false,
        ELEMENTS_FOLLOW_BG to false,
        LOGO_TINT to false,
    )

    val integers = mapOf(
        SCOPE to ALL,
        SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL to 1,
        RADIUS to 10,
        BLUR_TRANSPARENCY to 0,
        SettingsProvider.KEY_PHOTO_WIDGET_STYLE to 0,
        SettingsProvider.KEY_PHOTO_WIDGET_CORNER to 28,
        SettingsProvider.KEY_PHOTO_WIDGET_SHADE to 35,
        SettingsProvider.KEY_PHOTO_WIDGET_RIM to 35,
        SettingsProvider.KEY_PHOTO_WIDGET_OPACITY to 55,
        SettingsProvider.KEY_PHOTO_WIDGET_GLOW to 40,
        FADE_HEIGHT to 65,
        FADE_SMOOTHNESS to 90,
        DISPERSION to 0,
        BACKDROP_BRIGHTNESS to 100,
        SettingsProvider.KEY_PHOTO_WIDGET_LIQUID_WIDTH to 40,
        SettingsProvider.KEY_PHOTO_WIDGET_LIQUID_DISTORTION to 50,
        HUE to 0,
        TINT_SATURATION to 32,
        TINT_BRIGHTNESS to 100,
        LIGHTNESS to 0,
        TINT_TRANSPARENCY to 0,
        BG_TINT_HUE to 30,
        BG_TINT_SATURATION to 45,
        BG_TINT_BRIGHTNESS to 75,
        BG_TINT_LIGHTNESS to 0,
        BG_TINT_OPACITY to 35,
        LOGO_HUE to 30,
        LOGO_SATURATION to 0,
        LOGO_BRIGHTNESS to 90,
        LOGO_TRANSPARENCY to 0,
    )

    val allKeys: Set<String> = booleans.keys + integers.keys

    fun range(key: String): IntRange? = when (key) {
        SCOPE, SettingsProvider.KEY_PHOTO_WIDGET_STYLE -> 0..1
        SettingsProvider.KEY_PHOTO_WIDGET_MATERIAL -> MATERIAL_FROSTED..MATERIAL_CHRISTMAS
        RADIUS, SettingsProvider.KEY_PHOTO_WIDGET_CORNER -> 0..50
        BACKDROP_BRIGHTNESS -> 0..200
        SettingsProvider.KEY_PHOTO_WIDGET_LIQUID_DISTORTION -> 0..300
        HUE, BG_TINT_HUE, LOGO_HUE -> 0..360
        LIGHTNESS, BG_TINT_LIGHTNESS -> -100..100
        in integers -> 0..100
        else -> null
    }

    fun migrate(prefs: SharedPreferences) {
        if (prefs.getBoolean("unified_widget_glass", false)) return
        val enabledKey = SettingsProvider.KEY_PHOTO_WIDGET_BLUR
        val photos = prefs.getBoolean(enabledKey, false)
        val all = prefs.getBoolean(LEGACY_ALL, false)
        prefs.edit().apply {
            if (!prefs.contains(SCOPE)) {
                if (photos && !all) putInt(SCOPE, PHOTO_ONLY)
                if (all) {
                    putBoolean(enabledKey, true)
                    if (!photos) {
                        putInt(SettingsProvider.KEY_PHOTO_WIDGET_OPACITY, prefs.getInt(LEGACY_OPACITY, 78))
                    }
                }
            }
            remove(LEGACY_ALL).remove(LEGACY_OPACITY)
            putBoolean("unified_widget_glass", true)
        }.apply()
    }
}
