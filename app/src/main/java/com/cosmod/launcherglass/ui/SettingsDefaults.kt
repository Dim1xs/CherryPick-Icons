package com.cosmod.launcherglass.ui

import com.cosmod.launcherglass.util.AutoIconStyle
import com.cosmod.launcherglass.util.LogoColor
import com.cosmod.launcherglass.util.CustomIconTone
import android.content.SharedPreferences
import com.cosmod.launcherglass.util.IconColorTheme
import com.cosmod.launcherglass.util.MaterialMode
import com.cosmod.launcherglass.xposed.KyantOptics

/** Defaults for absent keys only. Existing installations retain their saved values. */
object SettingsDefaults {
    internal fun inheritedGlassInteger(prefs:SharedPreferences,scope:ScopedSettingsKeys,base:String):Int {
        if(scope.usesAutomaticIconDefaults(prefs) && base in kyantOpticsKeys) {
            return KyantOptics.forAutomaticIcons(prefs::getInt,prefs::getBoolean).setting(base)
        }
        if(scope===FolderSettingsKeys && scope.usesAutomaticIconDefaults(prefs)) {
            fun auto(key:String)=prefs.getInt(key,AutoIconStyle.defaults.getValue(key)).coerceIn(AutoIconStyle.range(key))
            return when(base){
                SettingsProvider.KEY_BLUR_STYLE -> AutoIconStyle.materialMode(auto(AutoIconStyle.MATERIAL),true)
                    .let {if(it==MaterialMode.COLOR)MaterialMode.FROSTED else it}
                SettingsProvider.KEY_BLUR_RADIUS -> auto(AutoIconStyle.BLUR_RADIUS)
                SettingsProvider.KEY_BLUR_LIGHTENING -> auto(AutoIconStyle.BLUR_LIGHTENING)
                SettingsProvider.KEY_BLUR_SATURATION -> auto(AutoIconStyle.PLATE_SATURATION)
                SettingsProvider.KEY_BLUR_VIBRANCY -> auto(AutoIconStyle.BACKDROP_VIBRANCY)
                SettingsProvider.KEY_BG_OPACITY -> auto(AutoIconStyle.OPACITY).takeIf {it>=0} ?: run {
                    val look=AutoIconStyle.visibleLook(auto(AutoIconStyle.LOOK))
                    val dark=IconColorTheme.isDark(auto(AutoIconStyle.themeKey(look)),
                        prefs.getBoolean(SettingsProvider.KEY_NATIVE_ICON_DARK,false))
                    AutoIconStyle.opacity(look,dark)
                }
                else -> prefs.getInt(base,integer(base))
            }
        }
        return prefs.getInt(base,integer(base))
    }

    private fun ScopedSettingsKeys.usesAutomaticIconDefaults(prefs:SharedPreferences)=
        this===FolderSettingsKeys &&
            prefs.getInt(AutoIconStyle.ENGINE,AutoIconStyle.DEFAULT_ENGINE)==1

    internal fun inheritedGlassBoolean(prefs:SharedPreferences,scope:ScopedSettingsKeys,base:String):Boolean {
        if(scope===FolderSettingsKeys && scope.usesAutomaticIconDefaults(prefs)){
            val key=when(base){
                SettingsProvider.KEY_BLUR_RADIUS_ENABLED -> AutoIconStyle.BLUR
                SettingsProvider.KEY_BLUR_TONE_ENABLED -> AutoIconStyle.TONE
                else -> null
            }
            if(key!=null)return prefs.getBoolean(key,AutoIconStyle.switches.getValue(key))
        }
        return prefs.getBoolean(base,boolean(base))
    }

    internal fun seedOwnGlassSettings(prefs: android.content.SharedPreferences) {
        var editor: android.content.SharedPreferences.Editor?=null
        fun edit()=editor ?: prefs.edit().also {editor=it}
        for(scope in ScopedSettingsKeys.all){
            if(!prefs.getBoolean(scope.own,false))continue
            for(base in scope.integers){
                val key=scope.key(base)
                if(!prefs.contains(key))edit().putInt(key,inheritedGlassInteger(prefs,scope,base))
            }
            for(base in scope.booleans){
                val key=scope.key(base)
                if(!prefs.contains(key))edit().putBoolean(key,inheritedGlassBoolean(prefs,scope,base))
            }
        }
        editor?.apply()
    }

    fun initialize(context: android.content.Context, prefs: android.content.SharedPreferences) {
        WidgetSettings.migrate(prefs)
        if (!prefs.contains(CustomIconTone.ENABLED) && CustomIconTone.glyphKeys.any(prefs::contains)) {
            prefs.edit().putBoolean(CustomIconTone.ENABLED, true).apply()
        }
        // Capture before migrations populate an otherwise fresh preference file.
        val hadSavedValues = prefs.all.isNotEmpty()
        preservePreviousAppearance(prefs, hadSavedValues)
        // Preserve the current look once, then stop following launcher theme reports.
        if(!prefs.contains(SettingsProvider.KEY_ICON_COLOR_THEME)){
            val dark=prefs.getBoolean(SettingsProvider.KEY_NATIVE_ICON_DARK,
                com.cosmod.launcherglass.util.IconPalette.isSystemDark(context))
            prefs.edit().putInt(SettingsProvider.KEY_ICON_COLOR_THEME,if(dark)2 else 1).apply()
        }
        if(!prefs.getBoolean("automatic_wallpaper_profiles_v2",false))prefs.edit()
            .putBoolean(WallpaperProfiles.ENABLED,true).putBoolean("automatic_wallpaper_profiles_v2",true).apply()
        val removed=listOf("ui_md3","settings_cards_v2","refraction_before_blur","folder_refraction_before_blur","photo_widget_refraction_before_blur","artwork_icons",
            "experimental_liquid_optics","dock_event_driven","experimental_compact_dock_effects","experimental_reuse_static_wallpaper",
            "experimental_haze_bloom","blur_color_depth_enabled","blur_color_depth_bits","blur_color_depth_stage","blur_dither","blur_dither_strength",
            "experimental_ui_header_blur_transparency",
            "edge_light_sensitivity", "edge_light_smoothing",
            "edge_icons_motion", "edge_folders_motion", "edge_photo_motion", "edge_dock_motion")
        if(removed.any(prefs::contains))prefs.edit().apply {removed.forEach {remove(it)}}.apply()
        val modeEditor=prefs.edit()
        (listOf(SettingsProvider.KEY_BLUR_STYLE)+ScopedSettingsKeys.all.filter {SettingsProvider.KEY_BLUR_STYLE in it.integers}
            .map {it.key(SettingsProvider.KEY_BLUR_STYLE)}).forEach {key ->
            if(prefs.contains(key) && prefs.getInt(key,0)==SettingsProvider.BLUR_STYLE_LIQUID)modeEditor.putInt(key,SettingsProvider.BLUR_STYLE_KYANT)
        }
        modeEditor.apply()
        initializePhoto(prefs)
        if (prefs.getInt("defaults_revision", 0) >= 38) {
            initializeColors(prefs)
            initializeTone(prefs)
            initializeUnifiedIcons(prefs)
            seedOwnGlassSettings(prefs)
            return
        }
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val upgrade = info.firstInstallTime != info.lastUpdateTime || hadSavedValues
        val editor = prefs.edit()
        if (upgrade) {
            // Preserve legacy appearance defaults for absent keys. A missing blur
            // mode uses Live; explicitly saved choices are never overwritten.
            val oldBooleans = booleans + mapOf(SettingsProvider.KEY_ENABLED to true,
                SettingsProvider.KEY_FOLDER_BLUR_ENABLED to true,
                SettingsProvider.KEY_DRAWER_BLUR_ENABLED to true)
            val oldIntegers = mapOf(SettingsProvider.KEY_BG_OPACITY to 35,
                SettingsProvider.KEY_BLUR_RADIUS to 25, SettingsProvider.KEY_BLUR_MODE to SettingsProvider.BLUR_MODE_LIVE,
                SettingsProvider.KEY_LIVE_FPS to 30, SettingsProvider.KEY_STROKE_OPACITY to 70,
                SettingsProvider.KEY_SHADOW_OPACITY to 60, SettingsProvider.KEY_GRADIENT_OPACITY to 60)
            oldBooleans.forEach { (key, value) -> if (!prefs.contains(key)) editor.putBoolean(key, value) }
            oldIntegers.forEach { (key, value) -> if (!prefs.contains(key)) editor.putInt(key, value) }
        }
        editor.remove("force_themed").putInt("defaults_revision", 38).apply()
        initializeColors(prefs)
        initializeTone(prefs)
        initializeUnifiedIcons(prefs)
        seedOwnGlassSettings(prefs)
    }

    private fun initializeUnifiedIcons(prefs:SharedPreferences) {
        val migrated=UnifiedIconSettings.migrate(prefs.all)
        val bloom=AutoIconStyle.BLOOM_STRENGTH
        val hasBloom=prefs.contains(bloom)
        if(migrated.isEmpty() && hasBloom)return
        prefs.edit().apply {
            if(!hasBloom && bloom !in migrated)putInt(bloom,integer(bloom))
            migrated.forEach { (key,value) ->
                when(value){
                    is Boolean -> putBoolean(key,value)
                    is Int -> putInt(key,value)
                }
            }
        }.apply()
    }

    private fun preservePreviousAppearance(prefs: android.content.SharedPreferences, hadSavedValues: Boolean) {
        val marker = "auto_tinted_defaults_v1"
        if (prefs.getBoolean(marker, false)) return
        val editor = prefs.edit()
        if (hadSavedValues) {
            val oldBooleans = mapOf(
                SettingsProvider.KEY_DOCK_AUTO_APPEARANCE to false,
                SettingsProvider.KEY_GLYPH_STROKE to false,
                SettingsProvider.KEY_VOLUME_ENABLED to true
            )
            val oldIntegers = mapOf(
                AutoIconStyle.ENGINE to 0,
                AutoIconStyle.LOOK to AutoIconStyle.CLEAR,
                SettingsProvider.KEY_GLYPH_STROKE_WIDTH to 35,
                SettingsProvider.KEY_GLYPH_STROKE_BRIGHTNESS to 45,
                SettingsProvider.KEY_GLYPH_STROKE_OPACITY to 40,
                SettingsProvider.KEY_GLYPH_BOTTOM_SHADE to 45,
                SettingsProvider.KEY_STROKE_OPACITY to 40,
                SettingsProvider.KEY_SHADOW_OPACITY to 40,
                SettingsProvider.KEY_GRADIENT_OPACITY to 50
            )
            oldBooleans.forEach { (key, value) -> if (!prefs.contains(key)) editor.putBoolean(key, value) }
            oldIntegers.forEach { (key, value) -> if (!prefs.contains(key)) editor.putInt(key, value) }
        }
        editor.putBoolean(marker, true).apply()
    }
    private fun initializePhoto(prefs:android.content.SharedPreferences){
        val editor=prefs.edit()
        for((key,base) in listOf(SettingsProvider.KEY_PHOTO_WIDGET_LIQUID_WIDTH to SettingsProvider.KEY_LIQUID_WIDTH,
            SettingsProvider.KEY_PHOTO_WIDGET_LIQUID_DISTORTION to SettingsProvider.KEY_LIQUID_DISTORTION)){
            if(!prefs.contains(key))editor.putInt(key,prefs.getInt(base,integer(base)))
        }
        editor.apply()
    }
    private fun initializeTone(prefs:android.content.SharedPreferences) {
        if(prefs.getBoolean("tone_group_migrated",false))return
        val editor=prefs.edit()
        // Preserve the effective appearance of legacy individual toggles.
        val opacity=prefs.getBoolean("bg_opacity_enabled",true)
        val saturation=prefs.getBoolean("blur_saturation_enabled",false)
        val brightness=prefs.getBoolean("blur_lightening_enabled",false)
        if(!prefs.contains(SettingsProvider.KEY_BLUR_TONE_ENABLED))editor.putBoolean(SettingsProvider.KEY_BLUR_TONE_ENABLED,opacity || saturation || brightness)
        if(!opacity)editor.putInt(SettingsProvider.KEY_BG_OPACITY,0)
        if(!saturation)editor.putInt(SettingsProvider.KEY_BLUR_SATURATION,100)
        if(!brightness)editor.putInt(SettingsProvider.KEY_BLUR_LIGHTENING,50)
        editor.remove("bg_opacity_enabled").remove("blur_saturation_enabled").remove("blur_lightening_enabled")
            .putBoolean("tone_group_migrated",true).apply()
    }
    private fun initializeBlurBrightness(prefs: android.content.SharedPreferences) {
        if (prefs.getInt("blur_brightness_revision", 0) >= 1) return
        val editor = prefs.edit()
        if (prefs.contains(SettingsProvider.KEY_BLUR_LIGHTENING)) {
            val old = prefs.getInt(SettingsProvider.KEY_BLUR_LIGHTENING,0).coerceIn(0,100)
            editor.putInt(SettingsProvider.KEY_BLUR_LIGHTENING,50+(old+1)/2)
        }
        editor.putInt("blur_brightness_revision",1).apply()
    }
    private fun initializeColors(prefs: android.content.SharedPreferences) {
        initializeBlurBrightness(prefs)
        if(prefs.getInt("outline_sliders_revision",0)<1) {
            val editor=prefs.edit()
            editor.remove("glyph_stroke_width_enabled").remove("glyph_stroke_brightness_enabled")
                .putInt("outline_sliders_revision",1).apply()
        }
        if (prefs.getInt("color_profiles_revision", 0) >= 1) {
            if (prefs.contains("color_theme")) prefs.edit().remove("color_theme").apply()
            return
        }
        val activeDark = prefs.getInt("color_theme", 1) == 1
        val legacy = listOf(SettingsProvider.KEY_COLOR_HUE, SettingsProvider.KEY_COLOR_SATURATION, SettingsProvider.KEY_COLOR_BRIGHTNESS)
        val editor = prefs.edit()
        listOf(false, true).forEach { dark ->
            SettingsProvider.colorKeys(dark).forEachIndexed { index, key ->
                if (!prefs.contains(key)) {
                    val value = if (prefs.contains(legacy[index]) && (index != 2 || dark == activeDark))
                        prefs.getInt(legacy[index], integer(key)) else integer(key)
                    editor.putInt(key, value)
                }
            }
        }
        editor.remove("color_theme").putInt("color_profiles_revision", 1).apply()
    }
    private val booleans = mapOf(
        WallpaperProfiles.ENABLED to true,
        ModuleFeatures.ICONS to true,
        ModuleFeatures.DESKTOP to true,
        ModuleFeatures.LAYOUT to true,
        SettingsProvider.KEY_SCENE_DRAG_BACKDROP to false,
        SettingsProvider.KEY_HIDE_HOME_GESTURE_BAR to false,
        SettingsProvider.KEY_MUSIC_ISLAND_EXPANSION to false,
        SettingsProvider.KEY_MUSIC_ISLAND_BLUR to false,
        SettingsProvider.KEY_MUSIC_ISLAND_GLOW to true,
        SettingsProvider.KEY_STATIC_ANIMATION_BLUR to false,
        SettingsProvider.KEY_MODULE_LOGGING to false,
        SettingsProvider.KEY_APP_WINDOW_TILT to false,
        SettingsProvider.KEY_APP_GENIE to true,
        SettingsProvider.KEY_APP_DROPLET to false,
        SettingsProvider.KEY_APP_GESTURE_BOUNCE to false,
        SettingsProvider.KEY_BOOT_RESTART to true,
        SettingsProvider.KEY_BOOT_RESTART_TOAST to true,
        SettingsProvider.KEY_DEVELOPER_MODE to false,
        SettingsProvider.KEY_AUTO_EDGE_HIGHLIGHT to false,
        SettingsProvider.KEY_DOCK_LIVE_BLUR to true,
        SettingsProvider.KEY_GPU_EFFECTS to true,
        SettingsProvider.KEY_HAZE_ENABLED to false,
        SettingsProvider.KEY_LIMIT_CLOSING_BLUR to true,
        SettingsProvider.KEY_SMOOTH_SWIPE_LEAD to false,
        SettingsProvider.KEY_SWIPE_LEAD to false,
        SettingsProvider.KEY_KYANT_MAGNIFIER to false,
        SettingsProvider.KEY_KYANT_CONTROL_CENTER to false,
        SettingsProvider.KEY_DISABLE_EDGE_OPTIMIZATION to true,
        SettingsProvider.KEY_OPTIMIZE_MINI_ICONS to true,
        SettingsProvider.KEY_COLOR_ONLY_SMALL_FOLDER_ICONS to false,
        SettingsProvider.KEY_OPTIMIZE_FOLDER_RENDERING to false,
        SettingsProvider.KEY_LEGACY_GLASS_EDGE to false,
        SettingsProvider.KEY_LEGACY_INTERFACE to false,
        SettingsProvider.KEY_DOCK_ENABLED to true,
        SettingsProvider.KEY_DOCK_AUTO_LENGTH to true,
        SettingsProvider.KEY_DOCK_AUTO_APPEARANCE to true,
        SettingsProvider.KEY_AUTO_FOLDER_TINT to false,
        LogoColor.ENABLED to false,
        CustomIconTone.ENABLED to false,
        SettingsProvider.KEY_CUSTOM_FOLDER_TRANSPARENT to false,
        SettingsProvider.KEY_FOLDER_ICONS_BLUR_ENABLED to true,
        SettingsProvider.KEY_BLUR_RADIUS_ENABLED to true,
        SettingsProvider.KEY_BLUR_TONE_ENABLED to true,
        SettingsProvider.KEY_BLUR_LOCATIONS_ENABLED to true,
        SettingsProvider.KEY_GLYPH_STROKE to true,
        SettingsProvider.KEY_ENABLED to false,
        SettingsProvider.KEY_BLUR_ENABLED to true,
        SettingsProvider.KEY_FOLDER_BLUR_ENABLED to false,
        SettingsProvider.KEY_DRAWER_BLUR_ENABLED to false,
        SettingsProvider.KEY_IDLE_PAUSE to true,
        SettingsProvider.KEY_ICON_STROKE to true,
        SettingsProvider.KEY_GLYPH_SHADOW to true,
        SettingsProvider.KEY_GLYPH_BOTTOM_SHADE_ENABLED to true,
        SettingsProvider.KEY_DESIGN_ENABLED to true,
        AutoIconStyle.DETAILS to false,
        SettingsProvider.KEY_VOLUME_ENABLED to false
    ) + WidgetSettings.booleans + EdgeSettings.booleans
    private val integers = mapOf(
        SettingsProvider.KEY_ICON_COLOR_THEME to 2,
        SettingsProvider.KEY_BLUR_TRANSPARENCY to 15,
        SettingsProvider.KEY_MUSIC_ISLAND_OUTER to 8,
        SettingsProvider.KEY_MUSIC_ISLAND_CONTENT_X to 0,
        SettingsProvider.KEY_MUSIC_ISLAND_CONTENT_Y to 8,
        SettingsProvider.KEY_MUSIC_ISLAND_RADIUS to 28,
        SettingsProvider.KEY_BLUR_STYLE to SettingsProvider.BLUR_STYLE_KYANT,
        SettingsProvider.KEY_ARTWORK_TRANSPARENCY to 40,
        // Proportions of the reference dock: about a quarter of the icon size
        // around the icons, corners that follow the icon corners.
        SettingsProvider.KEY_DOCK_SIDE_PADDING to 26,
        SettingsProvider.KEY_DOCK_VERTICAL_PADDING to 27,
        SettingsProvider.KEY_DOCK_RADIUS to 52,
        SettingsProvider.KEY_DOCK_BLUR_HEIGHT to 100,
        SettingsProvider.KEY_DOCK_BLUR_Y to 0,
        SettingsProvider.KEY_BLUR_QUALITY to 0,
        SettingsProvider.KEY_LIQUID_WIDTH to 40,
        SettingsProvider.KEY_LIQUID_DISTORTION to 50,
        SettingsProvider.KEY_GLYPH_STROKE_WIDTH to 72,
        SettingsProvider.KEY_GLYPH_STROKE_BRIGHTNESS to 83,
        SettingsProvider.KEY_GLYPH_STROKE_OPACITY to 76,
        SettingsProvider.KEY_GLYPH_BOTTOM_SHADE to 80,
        SettingsProvider.KEY_BLUR_VIBRANCY to 0,
        SettingsProvider.KEY_BLUR_SATURATION to 100,
        SettingsProvider.KEY_BLUR_LIGHTENING to 50,
        SettingsProvider.KEY_ICON_APPEARANCE to 1,
        SettingsProvider.KEY_CLEAR_BRIGHTNESS to 70,
        SettingsProvider.KEY_LIGHT_HUE to 30,
        SettingsProvider.KEY_LIGHT_SATURATION to 25,
        SettingsProvider.KEY_LIGHT_BRIGHTNESS to 85,
        SettingsProvider.KEY_DARK_HUE to 30,
        SettingsProvider.KEY_DARK_SATURATION to 25,
        SettingsProvider.KEY_DARK_BRIGHTNESS to 30,
        SettingsProvider.KEY_COLOR_MODE to 0,
        SettingsProvider.KEY_COLOR_HUE to 30,
        SettingsProvider.KEY_COLOR_SATURATION to 25,
        SettingsProvider.KEY_COLOR_BRIGHTNESS to 30,
        SettingsProvider.KEY_BG_OPACITY to 40,
        SettingsProvider.KEY_BLUR_RADIUS to 10,
        SettingsProvider.KEY_BLUR_MODE to SettingsProvider.BLUR_MODE_LIVE,
        SettingsProvider.KEY_LIVE_FPS to 60,
        SettingsProvider.KEY_DOCK_BLUR_FPS to 60,
        SettingsProvider.KEY_APP_OPEN_RESPONSE to 300,
        SettingsProvider.KEY_APP_CLOSE_SPEED to 70,
        SettingsProvider.KEY_APP_GENIE_STRENGTH to 200,
        SettingsProvider.KEY_APP_ANIMATION_SLOWDOWN to 100,
        SettingsProvider.KEY_SWIPE_FPS to 120,
        SettingsProvider.KEY_KYANT_WIDTH to 45,
        SettingsProvider.KEY_KYANT_DISTORTION to 300,
        SettingsProvider.KEY_KYANT_HIGHLIGHT to 30,
        SettingsProvider.KEY_KYANT_DISPERSION to 50,
        SettingsProvider.KEY_KYANT_ZOOM to 28,
        SettingsProvider.KEY_KYANT_VIBRANCY to 100,
        SettingsProvider.KEY_STROKE_OPACITY to 52,
        SettingsProvider.KEY_SHADOW_OPACITY to 38,
        SettingsProvider.KEY_GRADIENT_OPACITY to 44,
        CustomIconTone.HUE to 0,
        CustomIconTone.SATURATION to 0,
        CustomIconTone.BRIGHTNESS to 100,
        CustomIconTone.CLEAR_BRIGHTNESS to 100,
        CustomIconTone.BACKDROP_BRIGHTNESS to 100,
        LogoColor.HUE to 0,
        LogoColor.SATURATION to 0,
        LogoColor.BRIGHTNESS to 100,
    ) + com.cosmod.launcherglass.util.DesktopSizing.defaults + AutoIconStyle.defaults + WidgetSettings.integers + EdgeSettings.integers
    private val dockDefaults=mapOf(
        "dock_kyant_width" to 80,"dock_kyant_dispersion" to 148,"dock_kyant_highlight" to 70,
        "dock_blur_radius" to 8,"dock_bg_opacity" to 7,"dock_blur_saturation" to 30,
        "dock_blur_vibrancy" to 121,"dock_blur_lightening" to 52,"dock_blur_style" to SettingsProvider.BLUR_STYLE_KYANT)
    /** Only portable module preferences. Device reports, language and migration keys stay local. */
    fun portable(): Map<String, Any> = (booleans - WallpaperProfiles.ENABLED - SettingsProvider.KEY_BOOT_RESTART - SettingsProvider.KEY_BOOT_RESTART_TOAST - SettingsProvider.KEY_LEGACY_INTERFACE) + AutoIconStyle.switches + integers +
        ScopedSettingsKeys.all.flatMap { scope -> listOf(scope.own to false) +
            scope.booleans.map { scope.key(it) to boolean(it) } + scope.integers.map { scope.key(it) to integer(scope.key(it)) } }
    fun boolean(key: String): Boolean = if(ScopedSettingsKeys.isOwnKey(key))false else AutoIconStyle.switches[key] ?:
        booleans[key] ?: ScopedSettingsKeys.baseOf(key)?.let(::boolean) ?: booleans.getValue(key)
    fun integer(key: String): Int = dockDefaults[key] ?: integers[key] ?: ScopedSettingsKeys.baseOf(key)?.let(::integer) ?: integers.getValue(key)
    fun value(key: String): Any = if(ScopedSettingsKeys.isOwnKey(key))false else AutoIconStyle.switches[key] ?:
        booleans[key] ?: dockDefaults[key] ?: integers[key] ?: ScopedSettingsKeys.baseOf(key)?.let(::value) ?: integers.getValue(key)
}
