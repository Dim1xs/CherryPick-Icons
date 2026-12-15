package com.cosmod.launcherglass.xposed

import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.os.Bundle
import com.cosmod.launcherglass.ui.SettingsDefaults
import com.cosmod.launcherglass.ui.SettingsProvider.Companion as Keys
import com.cosmod.launcherglass.ui.WidgetSettings
import com.cosmod.launcherglass.util.ColorToneMath
import com.cosmod.launcherglass.util.IconPalette
import com.cosmod.launcherglass.util.WidgetTintPolicy

internal data class WidgetMaterialSettings(
    val enabled: Boolean,
    val allWidgets: Boolean,
    val liquid: Boolean,
    val christmas: Boolean = false,
    val radius: Int,
    val blurTransparency: Int,
    val customFrame: Boolean,
    val corner: Int,
    val shade: Int,
    val rim: Int,
    val opacity: Int,
    val fade: Int,
    val fadeHeight: Int,
    val fadeSmoothness: Int,
    val tint: Boolean,
    val hue: Int,
    val saturation: Int,
    val lightness: Int,
    val tintTransparency: Int,
    val width: Int,
    val distortion: Int,
    val dispersion: Int,
    val brightness: Int = 100,
    val backdropBrightness: Int = 100,
    val backgroundTint: BackgroundTint? = null,
) {
    data class BackgroundTint(val color: Int, val opacity: Int)

    val tintFilter by lazy(LazyThreadSafetyMode.NONE) {
        if (tint) com.cosmod.launcherglass.util.widgetTintFilter(hue, saturation, lightness, tintTransparency, brightness) else null
    }
    val backdropFilter
        get() = if (WidgetTintPolicy.usesLegacyBackdropTint(tint, backgroundTint != null)) tintFilter else null
    val effectiveBackdropFilter by lazy(LazyThreadSafetyMode.NONE) {
        val base = backdropFilter
        if (backdropBrightness == 100) base
        else {
            val matrix = ColorMatrix()
            base?.getColorMatrix(matrix)
            val gain = backdropBrightness * .01f
            matrix.postConcat(ColorMatrix().apply { setScale(gain, gain, gain, 1f) })
            ColorMatrixColorFilter(matrix)
        }
    }
    val hasFade get() = fade > 0 && fadeHeight > 0

    fun backdropChanged(previous: WidgetMaterialSettings) =
        enabled != previous.enabled || enabled && (liquid != previous.liquid || christmas != previous.christmas || radius != previous.radius || blurTransparency != previous.blurTransparency)

    companion object {
        fun color(hue: Int, saturation: Int, brightness: Int, lightness: Int, tone: IconPalette.WallpaperTone? = null): Int {
            val resolvedHue = tone?.hue ?: hue
            val resolvedSaturation = tone?.saturationAt(saturation) ?: saturation
            val hsv = ColorToneMath.hsv(resolvedHue, resolvedSaturation, brightness)
            return ColorToneMath.argb(Color.HSVToColor(hsv), lightness)
        }

        fun followsWallpaper(bundle: Bundle) = bundle.getBoolean(Keys.KEY_PHOTO_WIDGET_BLUR) && (
            (bundle.getBoolean(Keys.KEY_PHOTO_WIDGET_TINT) && bundle.getBoolean(WidgetSettings.WALLPAPER_TINT)) ||
                (bundle.getBoolean(WidgetSettings.BG_TINT_ENABLED) && bundle.getBoolean(WidgetSettings.BG_TINT_WALLPAPER))
            )

        private fun readBackgroundTint(bundle: Bundle, wallpaperTone: IconPalette.WallpaperTone?): BackgroundTint? {
            if (!bundle.getBoolean(WidgetSettings.BG_TINT_ENABLED)) return null
            fun number(key: String) = bundle.getInt(key, SettingsDefaults.integer(key))
            val tone = wallpaperTone?.takeIf { bundle.getBoolean(WidgetSettings.BG_TINT_WALLPAPER) }
            return BackgroundTint(
                color(
                    number(WidgetSettings.BG_TINT_HUE).coerceIn(0, 360),
                    number(WidgetSettings.BG_TINT_SATURATION).coerceIn(0, 100),
                    number(WidgetSettings.BG_TINT_BRIGHTNESS).coerceIn(0, 100),
                    number(WidgetSettings.BG_TINT_LIGHTNESS).coerceIn(-100, 100),
                    tone,
                ),
                number(WidgetSettings.BG_TINT_OPACITY).coerceIn(0, 100),
            )
        }

        fun read(bundle: Bundle, wallpaperTone: IconPalette.WallpaperTone? = null): WidgetMaterialSettings {
            val tone = wallpaperTone?.takeIf {
                bundle.getBoolean(Keys.KEY_PHOTO_WIDGET_BLUR) &&
                    bundle.getBoolean(Keys.KEY_PHOTO_WIDGET_TINT) &&
                    bundle.getBoolean(WidgetSettings.WALLPAPER_TINT)
            }
            fun flag(key: String) = bundle.getBoolean(key, false)
            fun number(key: String, max: Int = 100, min: Int = 0) =
                bundle.getInt(key, SettingsDefaults.integer(key)).coerceIn(min, max)
            val material = number(Keys.KEY_PHOTO_WIDGET_MATERIAL, WidgetSettings.MATERIAL_CHRISTMAS)
            return WidgetMaterialSettings(
                enabled = flag(Keys.KEY_PHOTO_WIDGET_BLUR),
                allWidgets = number(WidgetSettings.SCOPE, 1) == WidgetSettings.ALL,
                liquid = material == WidgetSettings.MATERIAL_LIQUID,
                christmas = material == WidgetSettings.MATERIAL_CHRISTMAS,
                radius = number(WidgetSettings.RADIUS, 50),
                blurTransparency = number(WidgetSettings.BLUR_TRANSPARENCY),
                customFrame = number(Keys.KEY_PHOTO_WIDGET_STYLE, 1) == 1,
                corner = number(Keys.KEY_PHOTO_WIDGET_CORNER, 50),
                shade = number(Keys.KEY_PHOTO_WIDGET_SHADE),
                rim = number(Keys.KEY_PHOTO_WIDGET_RIM),
                opacity = number(Keys.KEY_PHOTO_WIDGET_OPACITY),
                fade = number(Keys.KEY_PHOTO_WIDGET_GLOW),
                fadeHeight = number(WidgetSettings.FADE_HEIGHT),
                fadeSmoothness = number(WidgetSettings.FADE_SMOOTHNESS),
                tint = flag(Keys.KEY_PHOTO_WIDGET_TINT),
                hue = tone?.hue ?: number(WidgetSettings.HUE, 360),
                saturation = number(WidgetSettings.TINT_SATURATION).let { tone?.saturationAt(it) ?: it },
                lightness = number(WidgetSettings.LIGHTNESS, 100, -100),
                tintTransparency = number(WidgetSettings.TINT_TRANSPARENCY),
                width = number(Keys.KEY_PHOTO_WIDGET_LIQUID_WIDTH),
                distortion = number(Keys.KEY_PHOTO_WIDGET_LIQUID_DISTORTION, 300),
                dispersion = number(WidgetSettings.DISPERSION),
                brightness = number(WidgetSettings.TINT_BRIGHTNESS),
                backdropBrightness = number(WidgetSettings.BACKDROP_BRIGHTNESS, 200),
                backgroundTint = readBackgroundTint(bundle, wallpaperTone),
            )
        }
    }
}
