package com.cosmod.launcherglass.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.cosmod.launcherglass.util.AutoIconStyle
import com.cosmod.launcherglass.util.CustomIconTone
import com.cosmod.launcherglass.util.IconLogoOverrides
import com.cosmod.launcherglass.util.LauncherIconPreview

class SettingsProvider : ContentProvider() {

    private lateinit var prefs: SharedPreferences
    private val iconPreviewLock = Any()
    private var iconPreviewRequest: LauncherIconPreview.Request? = null
    private var iconPreviewResult: Bundle? = null

    private fun currentIconPreview() = iconPreviewRequest?.takeIf {
        SystemClock.elapsedRealtime() - it.time < LauncherIconPreview.TIMEOUT
    }

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        com.cosmod.launcherglass.util.StartupTrace.mark(ctx, "SettingsProvider initializing")
        prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        SettingsDefaults.initialize(ctx, prefs)
        com.cosmod.launcherglass.util.StartupTrace.mark(ctx, "SettingsProvider ready")
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val bundle = Bundle()
        when (method) {
            LauncherIconPreview.REQUEST -> {
                enforceCaller()
                val name = extras?.getString("package") ?: return bundle
                if (arg?.length != 36 || !name.matches(Regex("[A-Za-z0-9_.]{1,255}"))) return bundle
                synchronized(iconPreviewLock) {
                    iconPreviewRequest = LauncherIconPreview.Request(arg, name, SystemClock.elapsedRealtime())
                    iconPreviewResult = null
                }
                context?.contentResolver?.notifyChange(LauncherIconPreview.requestUri, null)
                Handler(Looper.getMainLooper()).postDelayed({
                    synchronized(iconPreviewLock) {
                        if (iconPreviewRequest?.token == arg) {
                            iconPreviewRequest = null
                            iconPreviewResult = null
                        }
                    }
                }, LauncherIconPreview.TIMEOUT)
            }
            LauncherIconPreview.PENDING -> {
                enforceCaller(allowLauncher = true)
                synchronized(iconPreviewLock) {
                    currentIconPreview()?.takeIf { iconPreviewResult == null }?.let {
                        bundle.putString("token", it.token)
                        bundle.putString("package", it.packageName)
                    }
                }
            }
            LauncherIconPreview.REPORT -> {
                enforceCaller(allowLauncher = true)
                if (extras == null || LauncherIconPreview.fromBundle(extras) == null) return bundle
                val accepted = synchronized(iconPreviewLock) {
                    val request = currentIconPreview()
                    if (request == null || request.token != arg || iconPreviewResult != null) false else {
                        iconPreviewResult = extras
                        true
                    }
                }
                if (accepted) context?.contentResolver?.notifyChange(LauncherIconPreview.responseUri, null)
            }
            LauncherIconPreview.RESULT -> {
                enforceCaller()
                synchronized(iconPreviewLock) {
                    if (arg != null && currentIconPreview()?.token == arg && iconPreviewResult != null) {
                        bundle.putAll(requireNotNull(iconPreviewResult))
                        iconPreviewRequest = null
                        iconPreviewResult = null
                    }
                }
            }
            METHOD_SET_AUTO_APPEARANCE -> {
                enforceCaller(allowLauncher=true)
                bundle.putBoolean("enabled",true)
                var saved = true
                if(extras!=null){
                    val editor=prefs.edit()
                    var changed=false
                    for(key in com.cosmod.launcherglass.util.AutoIconStyle.defaults.keys){
                        if(key==com.cosmod.launcherglass.util.AutoIconStyle.ENGINE || !extras.containsKey(key))continue
                        val requested=extras.getInt(key).coerceIn(AutoIconStyle.range(key))
                        val value=if(key==AutoIconStyle.LOOK)AutoIconStyle.visibleLook(requested)else requested
                        if (prefs.getInt(key, com.cosmod.launcherglass.util.AutoIconStyle.defaults.getValue(key)) != value) changed = true
                        editor.putInt(key, value)
                    }
                    if(extras.containsKey(KEY_HAZE_ENABLED)){
                        val value=extras.getBoolean(KEY_HAZE_ENABLED)
                        changed=changed || prefs.getBoolean(KEY_HAZE_ENABLED,false)!=value
                        editor.putBoolean(KEY_HAZE_ENABLED,value)
                    }
                    saved = editor.commit()
                    if (changed && saved) context!!.contentResolver.notifyChange(CONTENT_URI, null)
                }
                bundle.putBoolean("saved", saved)
            }
            com.cosmod.launcherglass.util.FolderPreviewShape.METHOD -> {
                enforceCaller(allowLauncher=true)
                val bytes=extras?.getByteArray("mask") ?: return bundle
                if(bytes.size in 1..65536){
                    val encoded=android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)
                    val key=com.cosmod.launcherglass.util.FolderPreviewShape.KEY
                    if(prefs.getString(key,null)!=encoded)prefs.edit().putString(key,encoded).apply()
                }
            }
            METHOD_WALLPAPER_CHANGED -> {
                enforceCaller(allowLauncher=true)
                val identity=extras?.getString("identity") ?: return bundle
                val label=extras.getString("label") ?: identity
                val current=try {ThemeCatalog.load(context!!).firstOrNull {it.current && it.source=="oplus"}}catch(_:Throwable){null}
                val restored=WallpaperProfiles.switchTo(context!!,prefs,
                    current?.profileKey ?: identity,
                    current?.let {"Theme #${it.id}"} ?: label)
                bundle.putBoolean("restored",restored)
                context!!.contentResolver.notifyChange(CONTENT_URI,null)
            }
            METHOD_REPORT_ICON_APPEARANCE -> {
                enforceCaller(allowLauncher = true)
                val support=extras?.getInt(KEY_NATIVE_FLUX_SUPPORT,0) ?: 0
                if(support in 1..2 && prefs.getInt(KEY_NATIVE_FLUX_SUPPORT,0)!=support) {
                    prefs.edit().putInt(KEY_NATIVE_FLUX_SUPPORT,support).apply()
                    context?.contentResolver?.notifyChange(CONTENT_URI,null)
                }
                extras?.getString(KEY_COMPAT_TRACE)?.takeIf {it.isNotEmpty()}?.let {trace ->
                    val stored=trace.take(12000)
                    if(prefs.getString(KEY_COMPAT_TRACE,null)!=stored) {
                        prefs.edit().putString(KEY_COMPAT_TRACE,stored).apply()
                        context?.contentResolver?.notifyChange(CONTENT_URI,null)
                    }
                }
                if (extras?.containsKey(KEY_NATIVE_ICON_DARK) == true) {
                    val dark = extras.getBoolean(KEY_NATIVE_ICON_DARK)
                    if (!prefs.contains(KEY_NATIVE_ICON_DARK) || prefs.getBoolean(KEY_NATIVE_ICON_DARK, false) != dark) {
                        prefs.edit().putBoolean(KEY_NATIVE_ICON_DARK, dark).apply()
                        context?.contentResolver?.notifyChange(CONTENT_URI, null)
                    }
                }
            }
            METHOD_GET_ALL -> {
                if(canAccessSettings(allowLauncher=true)){
                    bundle.putString(IconLogoOverrides.KEY,prefs.getStringSet(IconLogoOverrides.KEY,emptySet())
                        .orEmpty().sorted().joinToString("\n"))
                }
                com.cosmod.launcherglass.util.AutoIconStyle.defaults.forEach { (key, fallback) ->
                    val range = com.cosmod.launcherglass.util.AutoIconStyle.range(key)
                    bundle.putInt(key, prefs.getInt(key, fallback).coerceIn(range))
                }
                AutoIconStyle.switches.forEach { (key,fallback) -> bundle.putBoolean(key,prefs.getBoolean(key,fallback)) }
                for(key in ModuleFeatures.keys)bundle.putBoolean(key,prefs.getBoolean(key,true))
                // Profiles and older installs can have an enabled scope with missing newer keys.
                SettingsDefaults.seedOwnGlassSettings(prefs)
                com.cosmod.launcherglass.util.DesktopSizing.defaults.forEach {(key,fallback) ->
                    bundle.putInt(key,prefs.getInt(key,fallback))
                }
                bundle.putBoolean(KEY_GPU_EFFECTS,prefs.getBoolean(KEY_GPU_EFFECTS,true))
                bundle.putBoolean(KEY_LIMIT_CLOSING_BLUR,prefs.getBoolean(KEY_LIMIT_CLOSING_BLUR,true))
                bundle.putBoolean(KEY_SCENE_DRAG_BACKDROP,prefs.getBoolean(KEY_SCENE_DRAG_BACKDROP,false))
                bundle.putBoolean(KEY_HIDE_HOME_GESTURE_BAR,prefs.getBoolean(KEY_HIDE_HOME_GESTURE_BAR,false))
                bundle.putBoolean(KEY_MUSIC_ISLAND_EXPANSION,prefs.getBoolean(KEY_MUSIC_ISLAND_EXPANSION,false))
                bundle.putBoolean(KEY_MUSIC_ISLAND_BLUR,prefs.getBoolean(KEY_MUSIC_ISLAND_BLUR,false))
                bundle.putBoolean(KEY_MUSIC_ISLAND_GLOW,prefs.getBoolean(KEY_MUSIC_ISLAND_GLOW,true))
                for((key,default) in MUSIC_ISLAND_SPACING)bundle.putInt(key,prefs.getInt(key,default).coerceIn(0,48))
                bundle.putBoolean(KEY_STATIC_ANIMATION_BLUR,prefs.getBoolean(KEY_STATIC_ANIMATION_BLUR,false))
                bundle.putBoolean(KEY_MODULE_LOGGING,prefs.getBoolean(KEY_MODULE_LOGGING,SettingsDefaults.boolean(KEY_MODULE_LOGGING)))
                for(key in APP_ANIMATION_SWITCHES)
                    bundle.putBoolean(key,prefs.getBoolean(key,SettingsDefaults.boolean(key)))
                for(key in APP_ANIMATION_RANGES.keys)
                    bundle.putInt(key,prefs.getInt(key,SettingsDefaults.integer(key)))
                for(scope in ScopedSettingsKeys.all){
                    bundle.putBoolean(scope.own,prefs.getBoolean(scope.own,false))
                    for(base in scope.integers){
                        val key=scope.key(base)
                        bundle.putInt(key,prefs.getInt(key,SettingsDefaults.inheritedGlassInteger(prefs,scope,base)))
                    }
                    for(base in scope.booleans){
                        val key=scope.key(base)
                        bundle.putBoolean(key,prefs.getBoolean(key,SettingsDefaults.inheritedGlassBoolean(prefs,scope,base)))
                    }
                }
                for ((key, default) in WidgetSettings.booleans) {
                    bundle.putBoolean(key, prefs.getBoolean(key, default))
                }
                for ((key, default) in WidgetSettings.integers) {
                    val value = prefs.getInt(key, default)
                    bundle.putInt(key, WidgetSettings.range(key)?.let(value::coerceIn) ?: value)
                }
                bundle.putBoolean(KEY_LEGACY_GLASS_EDGE, prefs.getBoolean(KEY_LEGACY_GLASS_EDGE, false))
                for ((key, default) in EdgeSettings.booleans) {
                    bundle.putBoolean(key, prefs.getBoolean(key, default))
                }
                for ((key, default) in EdgeSettings.integers) {
                    val value = prefs.getInt(key, default)
                    bundle.putInt(key, EdgeSettings.range(key)?.let(value::coerceIn) ?: value)
                }
                bundle.putBoolean(KEY_FOLDER_ICONS_BLUR_ENABLED,prefs.getBoolean(KEY_FOLDER_ICONS_BLUR_ENABLED,true))
                bundle.putBoolean(KEY_DEVELOPER_MODE,prefs.getBoolean(KEY_DEVELOPER_MODE,SettingsDefaults.boolean(KEY_DEVELOPER_MODE)))
                bundle.putBoolean(KEY_AUTO_EDGE_HIGHLIGHT,prefs.getBoolean(KEY_AUTO_EDGE_HIGHLIGHT,SettingsDefaults.boolean(KEY_AUTO_EDGE_HIGHLIGHT)))
                bundle.putBoolean(KEY_HAZE_ENABLED,prefs.getBoolean(KEY_HAZE_ENABLED,false))
                bundle.putInt(KEY_BLUR_TRANSPARENCY,prefs.getInt(KEY_BLUR_TRANSPARENCY,SettingsDefaults.integer(KEY_BLUR_TRANSPARENCY)).coerceIn(0,100))
                bundle.putBoolean(KEY_SMOOTH_SWIPE_LEAD,prefs.getBoolean(KEY_SMOOTH_SWIPE_LEAD,false))
                bundle.putBoolean(KEY_SWIPE_LEAD,prefs.getBoolean(KEY_SWIPE_LEAD,SettingsDefaults.boolean(KEY_SWIPE_LEAD)))
                bundle.putBoolean(KEY_KYANT_MAGNIFIER,prefs.getBoolean(KEY_KYANT_MAGNIFIER,false))
                bundle.putBoolean(KEY_KYANT_CONTROL_CENTER,prefs.getBoolean(KEY_KYANT_CONTROL_CENTER,false))
                bundle.putBoolean(KEY_DISABLE_EDGE_OPTIMIZATION,prefs.getBoolean(KEY_DISABLE_EDGE_OPTIMIZATION,SettingsDefaults.boolean(KEY_DISABLE_EDGE_OPTIMIZATION)))
                bundle.putBoolean(KEY_OPTIMIZE_MINI_ICONS,prefs.getBoolean(KEY_OPTIMIZE_MINI_ICONS,SettingsDefaults.boolean(KEY_OPTIMIZE_MINI_ICONS)))
                bundle.putBoolean(KEY_COLOR_ONLY_SMALL_FOLDER_ICONS,prefs.getBoolean(KEY_COLOR_ONLY_SMALL_FOLDER_ICONS,false))
                bundle.putBoolean(KEY_OPTIMIZE_FOLDER_RENDERING,prefs.getBoolean(KEY_OPTIMIZE_FOLDER_RENDERING,false))
                bundle.putBoolean(KEY_DOCK_ENABLED,prefs.getBoolean(KEY_DOCK_ENABLED,SettingsDefaults.boolean(KEY_DOCK_ENABLED)))
                bundle.putBoolean(KEY_DOCK_AUTO_LENGTH,prefs.getBoolean(KEY_DOCK_AUTO_LENGTH,SettingsDefaults.boolean(KEY_DOCK_AUTO_LENGTH)))
                bundle.putBoolean(KEY_DOCK_AUTO_APPEARANCE,
                    prefs.getBoolean(KEY_DOCK_AUTO_APPEARANCE,SettingsDefaults.boolean(KEY_DOCK_AUTO_APPEARANCE)))
                bundle.putBoolean(KEY_AUTO_FOLDER_TINT,prefs.getBoolean(KEY_AUTO_FOLDER_TINT,false))
                bundle.putBoolean(KEY_CUSTOM_FOLDER_TRANSPARENT,prefs.getBoolean(KEY_CUSTOM_FOLDER_TRANSPARENT,false))
                bundle.putBoolean(CustomIconTone.ENABLED,prefs.getBoolean(CustomIconTone.ENABLED,false))
                for(key in CustomIconTone.glyphKeys + CustomIconTone.BACKDROP_BRIGHTNESS)
                    bundle.putInt(key,prefs.getInt(key,SettingsDefaults.integer(key)))
                val logo = com.cosmod.launcherglass.util.LogoColor
                bundle.putBoolean(logo.ENABLED,prefs.getBoolean(logo.ENABLED,false))
                for(key in logo.controls)bundle.putInt(key,prefs.getInt(key,SettingsDefaults.integer(key)))
                for(key in listOf(KEY_DOCK_SIDE_PADDING,KEY_DOCK_VERTICAL_PADDING,KEY_DOCK_RADIUS,KEY_DOCK_BLUR_HEIGHT,KEY_DOCK_BLUR_Y))bundle.putInt(key,prefs.getInt(key,SettingsDefaults.integer(key)))
                bundle.putInt(KEY_ARTWORK_TRANSPARENCY,prefs.getInt(KEY_ARTWORK_TRANSPARENCY,SettingsDefaults.integer(KEY_ARTWORK_TRANSPARENCY)).coerceIn(0,100))
                bundle.putInt(KEY_NATIVE_FLUX_SUPPORT,prefs.getInt(KEY_NATIVE_FLUX_SUPPORT,0))
                if (prefs.contains(KEY_NATIVE_ICON_DARK)) bundle.putBoolean(KEY_NATIVE_ICON_DARK, prefs.getBoolean(KEY_NATIVE_ICON_DARK, false))
                bundle.putInt(KEY_LIGHT_HUE, prefs.getInt(KEY_LIGHT_HUE, SettingsDefaults.integer(KEY_LIGHT_HUE)))
                bundle.putInt(KEY_LIGHT_SATURATION, prefs.getInt(KEY_LIGHT_SATURATION, SettingsDefaults.integer(KEY_LIGHT_SATURATION)))
                bundle.putInt(KEY_LIGHT_BRIGHTNESS, prefs.getInt(KEY_LIGHT_BRIGHTNESS, SettingsDefaults.integer(KEY_LIGHT_BRIGHTNESS)))
                bundle.putInt(KEY_DARK_HUE, prefs.getInt(KEY_DARK_HUE, SettingsDefaults.integer(KEY_DARK_HUE)))
                bundle.putInt(KEY_DARK_SATURATION, prefs.getInt(KEY_DARK_SATURATION, SettingsDefaults.integer(KEY_DARK_SATURATION)))
                bundle.putInt(KEY_DARK_BRIGHTNESS, prefs.getInt(KEY_DARK_BRIGHTNESS, SettingsDefaults.integer(KEY_DARK_BRIGHTNESS)))
                bundle.putInt(KEY_ICON_APPEARANCE, prefs.getInt(KEY_ICON_APPEARANCE, SettingsDefaults.integer(KEY_ICON_APPEARANCE)))
                bundle.putInt(KEY_ICON_COLOR_THEME,prefs.getInt(KEY_ICON_COLOR_THEME,SettingsDefaults.integer(KEY_ICON_COLOR_THEME)).coerceIn(0,2))
                bundle.putInt(KEY_CLEAR_BRIGHTNESS, prefs.getInt(KEY_CLEAR_BRIGHTNESS, SettingsDefaults.integer(KEY_CLEAR_BRIGHTNESS)))
                bundle.putInt(KEY_COLOR_MODE, prefs.getInt(KEY_COLOR_MODE, SettingsDefaults.integer(KEY_COLOR_MODE)))
                bundle.putInt(KEY_COLOR_HUE, prefs.getInt(KEY_COLOR_HUE, SettingsDefaults.integer(KEY_COLOR_HUE)))
                bundle.putInt(KEY_COLOR_SATURATION, prefs.getInt(KEY_COLOR_SATURATION, SettingsDefaults.integer(KEY_COLOR_SATURATION)))
                bundle.putInt(KEY_COLOR_BRIGHTNESS, prefs.getInt(KEY_COLOR_BRIGHTNESS, SettingsDefaults.integer(KEY_COLOR_BRIGHTNESS)))
                bundle.putBoolean(KEY_ENABLED, prefs.getBoolean(KEY_ENABLED, SettingsDefaults.boolean(KEY_ENABLED)))
                bundle.putBoolean(KEY_BLUR_TONE_ENABLED,prefs.getBoolean(KEY_BLUR_TONE_ENABLED,SettingsDefaults.boolean(KEY_BLUR_TONE_ENABLED)))
                bundle.putInt(KEY_BLUR_VIBRANCY,prefs.getInt(KEY_BLUR_VIBRANCY,SettingsDefaults.integer(KEY_BLUR_VIBRANCY)))
                bundle.putInt(KEY_BLUR_SATURATION, prefs.getInt(KEY_BLUR_SATURATION, SettingsDefaults.integer(KEY_BLUR_SATURATION)))
                bundle.putInt(KEY_BLUR_LIGHTENING, prefs.getInt(KEY_BLUR_LIGHTENING, SettingsDefaults.integer(KEY_BLUR_LIGHTENING)))
                bundle.putBoolean(KEY_BLUR_RADIUS_ENABLED, prefs.getBoolean(KEY_BLUR_RADIUS_ENABLED, SettingsDefaults.boolean(KEY_BLUR_RADIUS_ENABLED)))
                bundle.putBoolean(KEY_BLUR_LOCATIONS_ENABLED, prefs.getBoolean(KEY_BLUR_LOCATIONS_ENABLED, SettingsDefaults.boolean(KEY_BLUR_LOCATIONS_ENABLED)))
                bundle.putInt(KEY_BG_OPACITY, prefs.getInt(KEY_BG_OPACITY, SettingsDefaults.integer(KEY_BG_OPACITY)))
                bundle.putBoolean(KEY_BLUR_ENABLED, prefs.getBoolean(KEY_BLUR_ENABLED, SettingsDefaults.boolean(KEY_BLUR_ENABLED)))
                bundle.putBoolean(KEY_FOLDER_BLUR_ENABLED, prefs.getBoolean(KEY_FOLDER_BLUR_ENABLED, SettingsDefaults.boolean(KEY_FOLDER_BLUR_ENABLED)))
                bundle.putBoolean(KEY_DRAWER_BLUR_ENABLED, prefs.getBoolean(KEY_DRAWER_BLUR_ENABLED, SettingsDefaults.boolean(KEY_DRAWER_BLUR_ENABLED)))
                bundle.putInt(KEY_BLUR_RADIUS, prefs.getInt(KEY_BLUR_RADIUS, SettingsDefaults.integer(KEY_BLUR_RADIUS)))
                bundle.putInt(KEY_BLUR_MODE, prefs.getInt(KEY_BLUR_MODE, SettingsDefaults.integer(KEY_BLUR_MODE)))
                bundle.putInt(KEY_BLUR_STYLE, prefs.getInt(KEY_BLUR_STYLE, SettingsDefaults.integer(KEY_BLUR_STYLE)))
                bundle.putInt(KEY_BLUR_QUALITY,prefs.getInt(KEY_BLUR_QUALITY,SettingsDefaults.integer(KEY_BLUR_QUALITY)))
                bundle.putInt(KEY_LIQUID_WIDTH,prefs.getInt(KEY_LIQUID_WIDTH,SettingsDefaults.integer(KEY_LIQUID_WIDTH)))
                bundle.putInt(KEY_LIQUID_DISTORTION,prefs.getInt(KEY_LIQUID_DISTORTION,SettingsDefaults.integer(KEY_LIQUID_DISTORTION)))
                for(key in kyantOpticsKeys + KEY_SWIPE_FPS)bundle.putInt(key,prefs.getInt(key,SettingsDefaults.integer(key)))
                bundle.putInt(KEY_LIVE_FPS, prefs.getInt(KEY_LIVE_FPS, SettingsDefaults.integer(KEY_LIVE_FPS)))
                bundle.putBoolean(KEY_DOCK_LIVE_BLUR,prefs.getBoolean(KEY_DOCK_LIVE_BLUR,SettingsDefaults.boolean(KEY_DOCK_LIVE_BLUR)))
                bundle.putInt(KEY_DOCK_BLUR_FPS,prefs.getInt(KEY_DOCK_BLUR_FPS,SettingsDefaults.integer(KEY_DOCK_BLUR_FPS)))
                bundle.putBoolean(KEY_IDLE_PAUSE, prefs.getBoolean(KEY_IDLE_PAUSE, SettingsDefaults.boolean(KEY_IDLE_PAUSE)))
                bundle.putInt(KEY_GLYPH_STROKE_WIDTH, prefs.getInt(KEY_GLYPH_STROKE_WIDTH, SettingsDefaults.integer(KEY_GLYPH_STROKE_WIDTH)))
                bundle.putInt(KEY_GLYPH_STROKE_BRIGHTNESS, prefs.getInt(KEY_GLYPH_STROKE_BRIGHTNESS, SettingsDefaults.integer(KEY_GLYPH_STROKE_BRIGHTNESS)))
                bundle.putBoolean(KEY_GLYPH_STROKE, prefs.getBoolean(KEY_GLYPH_STROKE, SettingsDefaults.boolean(KEY_GLYPH_STROKE)))
                bundle.putInt(KEY_GLYPH_STROKE_OPACITY, prefs.getInt(KEY_GLYPH_STROKE_OPACITY, SettingsDefaults.integer(KEY_GLYPH_STROKE_OPACITY)))
                bundle.putInt(KEY_GLYPH_BOTTOM_SHADE, prefs.getInt(KEY_GLYPH_BOTTOM_SHADE, SettingsDefaults.integer(KEY_GLYPH_BOTTOM_SHADE)))
                bundle.putBoolean(KEY_GLYPH_BOTTOM_SHADE_ENABLED,prefs.getBoolean(KEY_GLYPH_BOTTOM_SHADE_ENABLED,SettingsDefaults.boolean(KEY_GLYPH_BOTTOM_SHADE_ENABLED)))
                bundle.putBoolean(KEY_ICON_STROKE, prefs.getBoolean(KEY_ICON_STROKE, SettingsDefaults.boolean(KEY_ICON_STROKE)))
                bundle.putInt(KEY_STROKE_OPACITY, prefs.getInt(KEY_STROKE_OPACITY, SettingsDefaults.integer(KEY_STROKE_OPACITY)))
                bundle.putBoolean(KEY_GLYPH_SHADOW, prefs.getBoolean(KEY_GLYPH_SHADOW, SettingsDefaults.boolean(KEY_GLYPH_SHADOW)))
                bundle.putInt(KEY_SHADOW_OPACITY, prefs.getInt(KEY_SHADOW_OPACITY, SettingsDefaults.integer(KEY_SHADOW_OPACITY)))
                bundle.putInt(KEY_GRADIENT_OPACITY, prefs.getInt(KEY_GRADIENT_OPACITY, SettingsDefaults.integer(KEY_GRADIENT_OPACITY)))
                bundle.putBoolean(KEY_DESIGN_ENABLED, prefs.getBoolean(KEY_DESIGN_ENABLED, SettingsDefaults.boolean(KEY_DESIGN_ENABLED)))
                bundle.putBoolean(KEY_VOLUME_ENABLED, prefs.getBoolean(KEY_VOLUME_ENABLED, SettingsDefaults.boolean(KEY_VOLUME_ENABLED)))
            }
            METHOD_SET -> {
                enforceCaller()
                extras?.let { b ->
                    val editor = prefs.edit()
                    com.cosmod.launcherglass.util.AutoIconStyle.defaults.keys.forEach { key ->
                        if (b.containsKey(key)) {
                            val value=b.getInt(key).coerceIn(AutoIconStyle.range(key))
                            editor.putInt(key,when(key){
                                AutoIconStyle.ENGINE -> AutoIconStyle.DEFAULT_ENGINE
                                AutoIconStyle.LOOK -> AutoIconStyle.visibleLook(value)
                                else -> value
                            })
                        }
                    }
                    AutoIconStyle.switches.keys.forEach {key -> if(b.containsKey(key))editor.putBoolean(key,b.getBoolean(key))}
                    for(key in ModuleFeatures.keys)if(b.containsKey(key))editor.putBoolean(key,b.getBoolean(key))
                    com.cosmod.launcherglass.util.DesktopSizing.ranges.forEach {(key,range) ->
                        if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(range))
                    }
                    if(b.containsKey(KEY_GPU_EFFECTS))editor.putBoolean(KEY_GPU_EFFECTS,b.getBoolean(KEY_GPU_EFFECTS))
                    if(b.containsKey(KEY_LIMIT_CLOSING_BLUR))editor.putBoolean(KEY_LIMIT_CLOSING_BLUR,b.getBoolean(KEY_LIMIT_CLOSING_BLUR))
                    if(b.containsKey(KEY_SCENE_DRAG_BACKDROP))editor.putBoolean(KEY_SCENE_DRAG_BACKDROP,b.getBoolean(KEY_SCENE_DRAG_BACKDROP))
                    if(b.containsKey(KEY_HIDE_HOME_GESTURE_BAR))editor.putBoolean(KEY_HIDE_HOME_GESTURE_BAR,b.getBoolean(KEY_HIDE_HOME_GESTURE_BAR))
                    if(b.containsKey(KEY_MUSIC_ISLAND_EXPANSION))editor.putBoolean(KEY_MUSIC_ISLAND_EXPANSION,b.getBoolean(KEY_MUSIC_ISLAND_EXPANSION))
                    for(key in listOf(KEY_MUSIC_ISLAND_BLUR,KEY_MUSIC_ISLAND_GLOW))if(b.containsKey(key))editor.putBoolean(key,b.getBoolean(key))
                    for(key in MUSIC_ISLAND_SPACING.keys)if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(0,48))
                    if(b.containsKey(KEY_STATIC_ANIMATION_BLUR))editor.putBoolean(KEY_STATIC_ANIMATION_BLUR,b.getBoolean(KEY_STATIC_ANIMATION_BLUR))
                    if(b.containsKey(KEY_MODULE_LOGGING))editor.putBoolean(KEY_MODULE_LOGGING,b.getBoolean(KEY_MODULE_LOGGING))
                    for(key in APP_ANIMATION_SWITCHES)
                        if(b.containsKey(key))editor.putBoolean(key,b.getBoolean(key))
                    for((key,range) in APP_ANIMATION_RANGES)
                        if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(range))
                    for(scope in ScopedSettingsKeys.all){
                        if(b.containsKey(scope.own))editor.putBoolean(scope.own,b.getBoolean(scope.own))
                        for(base in scope.integers){
                            val key=scope.key(base)
                            if(b.containsKey(key)) {
                                val value=b.getInt(key)
                                editor.putInt(key,if(base in kyantOpticsKeys)value.coerceIn(0,kyantMaximum(base)) else value)
                            }
                        }
                        for(base in scope.booleans){val key=scope.key(base);if(b.containsKey(key))editor.putBoolean(key,b.getBoolean(key))}
                    }
                    for (key in WidgetSettings.booleans.keys) {
                        if (b.containsKey(key)) editor.putBoolean(key, b.getBoolean(key))
                    }
                    for (key in WidgetSettings.integers.keys) {
                        if (b.containsKey(key)) {
                            val value = b.getInt(key)
                            editor.putInt(key, WidgetSettings.range(key)?.let(value::coerceIn) ?: value)
                        }
                    }
                    if (b.containsKey(KEY_LEGACY_GLASS_EDGE)) editor.putBoolean(KEY_LEGACY_GLASS_EDGE, b.getBoolean(KEY_LEGACY_GLASS_EDGE))
                    for (key in EdgeSettings.booleans.keys) {
                        if (b.containsKey(key)) editor.putBoolean(key, b.getBoolean(key))
                    }
                    for (key in EdgeSettings.integers.keys) {
                        if (b.containsKey(key)) {
                            val value = b.getInt(key)
                            editor.putInt(key, EdgeSettings.range(key)?.let(value::coerceIn) ?: value)
                        }
                    }
                    if(b.containsKey(KEY_FOLDER_ICONS_BLUR_ENABLED))editor.putBoolean(KEY_FOLDER_ICONS_BLUR_ENABLED,b.getBoolean(KEY_FOLDER_ICONS_BLUR_ENABLED))
                    if(b.containsKey(KEY_DEVELOPER_MODE))editor.putBoolean(KEY_DEVELOPER_MODE,b.getBoolean(KEY_DEVELOPER_MODE))
                    if(b.containsKey(KEY_AUTO_EDGE_HIGHLIGHT))editor.putBoolean(KEY_AUTO_EDGE_HIGHLIGHT,b.getBoolean(KEY_AUTO_EDGE_HIGHLIGHT))
                    if(b.containsKey(KEY_HAZE_ENABLED))editor.putBoolean(KEY_HAZE_ENABLED,b.getBoolean(KEY_HAZE_ENABLED))
                    if(b.containsKey(KEY_BLUR_TRANSPARENCY))editor.putInt(KEY_BLUR_TRANSPARENCY,b.getInt(KEY_BLUR_TRANSPARENCY).coerceIn(0,100))
                    if(b.containsKey(KEY_SMOOTH_SWIPE_LEAD))editor.putBoolean(KEY_SMOOTH_SWIPE_LEAD,b.getBoolean(KEY_SMOOTH_SWIPE_LEAD))
                    if(b.containsKey(KEY_SWIPE_LEAD))editor.putBoolean(KEY_SWIPE_LEAD,b.getBoolean(KEY_SWIPE_LEAD))
                    if(b.containsKey(KEY_KYANT_MAGNIFIER))editor.putBoolean(KEY_KYANT_MAGNIFIER,b.getBoolean(KEY_KYANT_MAGNIFIER))
                    if(b.containsKey(KEY_KYANT_CONTROL_CENTER))editor.putBoolean(KEY_KYANT_CONTROL_CENTER,b.getBoolean(KEY_KYANT_CONTROL_CENTER))
                    if(b.containsKey(KEY_DISABLE_EDGE_OPTIMIZATION))editor.putBoolean(KEY_DISABLE_EDGE_OPTIMIZATION,b.getBoolean(KEY_DISABLE_EDGE_OPTIMIZATION))
                    if(b.containsKey(KEY_OPTIMIZE_MINI_ICONS))editor.putBoolean(KEY_OPTIMIZE_MINI_ICONS,b.getBoolean(KEY_OPTIMIZE_MINI_ICONS))
                    if(b.containsKey(KEY_COLOR_ONLY_SMALL_FOLDER_ICONS))editor.putBoolean(KEY_COLOR_ONLY_SMALL_FOLDER_ICONS,b.getBoolean(KEY_COLOR_ONLY_SMALL_FOLDER_ICONS))
                    if(b.containsKey(KEY_OPTIMIZE_FOLDER_RENDERING))editor.putBoolean(KEY_OPTIMIZE_FOLDER_RENDERING,b.getBoolean(KEY_OPTIMIZE_FOLDER_RENDERING))
                    if(b.containsKey(KEY_DOCK_ENABLED))editor.putBoolean(KEY_DOCK_ENABLED,b.getBoolean(KEY_DOCK_ENABLED))
                    if(b.containsKey(KEY_DOCK_AUTO_LENGTH))editor.putBoolean(KEY_DOCK_AUTO_LENGTH,b.getBoolean(KEY_DOCK_AUTO_LENGTH))
                    if(b.containsKey(KEY_DOCK_AUTO_APPEARANCE))editor.putBoolean(KEY_DOCK_AUTO_APPEARANCE,b.getBoolean(KEY_DOCK_AUTO_APPEARANCE))
                    if(b.containsKey(KEY_AUTO_FOLDER_TINT))editor.putBoolean(KEY_AUTO_FOLDER_TINT,b.getBoolean(KEY_AUTO_FOLDER_TINT))
                    for(key in listOf(KEY_CUSTOM_FOLDER_TRANSPARENT,CustomIconTone.ENABLED))
                        if(b.containsKey(key))editor.putBoolean(key,b.getBoolean(key))
                    for(key in CustomIconTone.glyphKeys + CustomIconTone.BACKDROP_BRIGHTNESS)
                        if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(0,if(key==CustomIconTone.HUE)360 else 100))
                    val logo = com.cosmod.launcherglass.util.LogoColor
                    if(b.containsKey(logo.ENABLED))editor.putBoolean(logo.ENABLED,b.getBoolean(logo.ENABLED))
                    for(key in logo.controls)if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(0,if(key==logo.HUE)360 else 100))
                    for(key in listOf(KEY_DOCK_SIDE_PADDING,KEY_DOCK_VERTICAL_PADDING))if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(0,DOCK_PADDING_MAX))
                    if(b.containsKey(KEY_DOCK_BLUR_HEIGHT))editor.putInt(KEY_DOCK_BLUR_HEIGHT,b.getInt(KEY_DOCK_BLUR_HEIGHT).coerceIn(50,200))
                    if(b.containsKey(KEY_DOCK_BLUR_Y))editor.putInt(KEY_DOCK_BLUR_Y,b.getInt(KEY_DOCK_BLUR_Y).coerceIn(-120,120))
                    if(b.containsKey(KEY_DOCK_RADIUS))editor.putInt(KEY_DOCK_RADIUS,b.getInt(KEY_DOCK_RADIUS).coerceIn(0,100))
                    if(b.containsKey(KEY_ARTWORK_TRANSPARENCY))editor.putInt(KEY_ARTWORK_TRANSPARENCY,b.getInt(KEY_ARTWORK_TRANSPARENCY).coerceIn(0,100))
                    if (b.containsKey(KEY_LIGHT_HUE)) editor.putInt(KEY_LIGHT_HUE, b.getInt(KEY_LIGHT_HUE))
                    if (b.containsKey(KEY_LIGHT_SATURATION)) editor.putInt(KEY_LIGHT_SATURATION, b.getInt(KEY_LIGHT_SATURATION))
                    if (b.containsKey(KEY_LIGHT_BRIGHTNESS)) editor.putInt(KEY_LIGHT_BRIGHTNESS, b.getInt(KEY_LIGHT_BRIGHTNESS))
                    if (b.containsKey(KEY_DARK_HUE)) editor.putInt(KEY_DARK_HUE, b.getInt(KEY_DARK_HUE))
                    if (b.containsKey(KEY_DARK_SATURATION)) editor.putInt(KEY_DARK_SATURATION, b.getInt(KEY_DARK_SATURATION))
                    if (b.containsKey(KEY_DARK_BRIGHTNESS)) editor.putInt(KEY_DARK_BRIGHTNESS, b.getInt(KEY_DARK_BRIGHTNESS))
                    if (b.containsKey(KEY_ICON_APPEARANCE)) editor.putInt(KEY_ICON_APPEARANCE, b.getInt(KEY_ICON_APPEARANCE))
                    if(b.containsKey(KEY_ICON_COLOR_THEME))editor.putInt(KEY_ICON_COLOR_THEME,b.getInt(KEY_ICON_COLOR_THEME).coerceIn(0,2))
                    if (b.containsKey(KEY_CLEAR_BRIGHTNESS)) editor.putInt(KEY_CLEAR_BRIGHTNESS, b.getInt(KEY_CLEAR_BRIGHTNESS))
                    if (b.containsKey(KEY_COLOR_MODE)) editor.putInt(KEY_COLOR_MODE, b.getInt(KEY_COLOR_MODE))
                    if (b.containsKey(KEY_COLOR_HUE)) editor.putInt(KEY_COLOR_HUE, b.getInt(KEY_COLOR_HUE))
                    if (b.containsKey(KEY_COLOR_SATURATION)) editor.putInt(KEY_COLOR_SATURATION, b.getInt(KEY_COLOR_SATURATION))
                    if (b.containsKey(KEY_COLOR_BRIGHTNESS)) editor.putInt(KEY_COLOR_BRIGHTNESS, b.getInt(KEY_COLOR_BRIGHTNESS))
                    if (b.containsKey(KEY_ENABLED)) editor.putBoolean(KEY_ENABLED, b.getBoolean(KEY_ENABLED))
                    if(b.containsKey(KEY_BLUR_TONE_ENABLED))editor.putBoolean(KEY_BLUR_TONE_ENABLED,b.getBoolean(KEY_BLUR_TONE_ENABLED))
                    if(b.containsKey(KEY_BLUR_VIBRANCY))editor.putInt(KEY_BLUR_VIBRANCY,b.getInt(KEY_BLUR_VIBRANCY).coerceIn(0,200))
                    if(b.containsKey(KEY_LIQUID_DISTORTION))editor.putInt(KEY_LIQUID_DISTORTION,b.getInt(KEY_LIQUID_DISTORTION).coerceIn(0,300))
                    if (b.containsKey(KEY_BLUR_SATURATION)) editor.putInt(KEY_BLUR_SATURATION, b.getInt(KEY_BLUR_SATURATION))
                    if (b.containsKey(KEY_BLUR_LIGHTENING)) editor.putInt(KEY_BLUR_LIGHTENING, b.getInt(KEY_BLUR_LIGHTENING))
                    if (b.containsKey(KEY_BLUR_RADIUS_ENABLED)) editor.putBoolean(KEY_BLUR_RADIUS_ENABLED, b.getBoolean(KEY_BLUR_RADIUS_ENABLED))
                    if (b.containsKey(KEY_BLUR_LOCATIONS_ENABLED)) editor.putBoolean(KEY_BLUR_LOCATIONS_ENABLED, b.getBoolean(KEY_BLUR_LOCATIONS_ENABLED))
                    if (b.containsKey(KEY_BG_OPACITY)) editor.putInt(KEY_BG_OPACITY, b.getInt(KEY_BG_OPACITY))
                    if (b.containsKey(KEY_BLUR_ENABLED)) editor.putBoolean(KEY_BLUR_ENABLED, b.getBoolean(KEY_BLUR_ENABLED))
                    if (b.containsKey(KEY_FOLDER_BLUR_ENABLED)) editor.putBoolean(KEY_FOLDER_BLUR_ENABLED, b.getBoolean(KEY_FOLDER_BLUR_ENABLED))
                    if (b.containsKey(KEY_DRAWER_BLUR_ENABLED)) editor.putBoolean(KEY_DRAWER_BLUR_ENABLED, b.getBoolean(KEY_DRAWER_BLUR_ENABLED))
                    if (b.containsKey(KEY_BLUR_RADIUS)) editor.putInt(KEY_BLUR_RADIUS, b.getInt(KEY_BLUR_RADIUS))
                    if (b.containsKey(KEY_BLUR_MODE)) editor.putInt(KEY_BLUR_MODE, b.getInt(KEY_BLUR_MODE))
                    if (b.containsKey(KEY_BLUR_STYLE)) editor.putInt(KEY_BLUR_STYLE, com.cosmod.launcherglass.util.MaterialMode.normalize(b.getInt(KEY_BLUR_STYLE)))
                    for(key in listOf(KEY_BLUR_QUALITY,KEY_LIQUID_WIDTH))if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(0,100))
                    for(key in kyantOpticsKeys)if(b.containsKey(key))editor.putInt(key,b.getInt(key).coerceIn(0,kyantMaximum(key)))
                    if(b.containsKey(KEY_SWIPE_FPS))editor.putInt(KEY_SWIPE_FPS,b.getInt(KEY_SWIPE_FPS).coerceIn(1,120))
                    if (b.containsKey(KEY_LIVE_FPS)) editor.putInt(KEY_LIVE_FPS, b.getInt(KEY_LIVE_FPS))
                    if(b.containsKey(KEY_DOCK_LIVE_BLUR))editor.putBoolean(KEY_DOCK_LIVE_BLUR,b.getBoolean(KEY_DOCK_LIVE_BLUR))
                    if(b.containsKey(KEY_DOCK_BLUR_FPS))editor.putInt(KEY_DOCK_BLUR_FPS,b.getInt(KEY_DOCK_BLUR_FPS).coerceIn(1,60))
                    if (b.containsKey(KEY_IDLE_PAUSE)) editor.putBoolean(KEY_IDLE_PAUSE, b.getBoolean(KEY_IDLE_PAUSE))
                    if (b.containsKey(KEY_GLYPH_STROKE_WIDTH)) editor.putInt(KEY_GLYPH_STROKE_WIDTH, b.getInt(KEY_GLYPH_STROKE_WIDTH))
                    if (b.containsKey(KEY_GLYPH_STROKE_BRIGHTNESS)) editor.putInt(KEY_GLYPH_STROKE_BRIGHTNESS, b.getInt(KEY_GLYPH_STROKE_BRIGHTNESS))
                    if (b.containsKey(KEY_GLYPH_STROKE)) editor.putBoolean(KEY_GLYPH_STROKE, b.getBoolean(KEY_GLYPH_STROKE))
                    if (b.containsKey(KEY_GLYPH_STROKE_OPACITY)) editor.putInt(KEY_GLYPH_STROKE_OPACITY, b.getInt(KEY_GLYPH_STROKE_OPACITY))
                    if (b.containsKey(KEY_GLYPH_BOTTOM_SHADE)) editor.putInt(KEY_GLYPH_BOTTOM_SHADE, b.getInt(KEY_GLYPH_BOTTOM_SHADE).coerceIn(0,100))
                    if (b.containsKey(KEY_GLYPH_BOTTOM_SHADE_ENABLED)) editor.putBoolean(KEY_GLYPH_BOTTOM_SHADE_ENABLED,b.getBoolean(KEY_GLYPH_BOTTOM_SHADE_ENABLED))
                    if (b.containsKey(KEY_ICON_STROKE)) editor.putBoolean(KEY_ICON_STROKE, b.getBoolean(KEY_ICON_STROKE))
                    if (b.containsKey(KEY_STROKE_OPACITY)) editor.putInt(KEY_STROKE_OPACITY, b.getInt(KEY_STROKE_OPACITY))
                    if (b.containsKey(KEY_GLYPH_SHADOW)) editor.putBoolean(KEY_GLYPH_SHADOW, b.getBoolean(KEY_GLYPH_SHADOW))
                    if (b.containsKey(KEY_SHADOW_OPACITY)) editor.putInt(KEY_SHADOW_OPACITY, b.getInt(KEY_SHADOW_OPACITY))
                    if (b.containsKey(KEY_GRADIENT_OPACITY)) editor.putInt(KEY_GRADIENT_OPACITY, b.getInt(KEY_GRADIENT_OPACITY))
                    if (b.containsKey(KEY_DESIGN_ENABLED)) editor.putBoolean(KEY_DESIGN_ENABLED, b.getBoolean(KEY_DESIGN_ENABLED))
                    if (b.containsKey(KEY_VOLUME_ENABLED)) editor.putBoolean(KEY_VOLUME_ENABLED, b.getBoolean(KEY_VOLUME_ENABLED))
                    editor.apply()
                    context?.contentResolver?.notifyChange(CONTENT_URI, null)
                }
            }
        }
        return bundle
    }

    private fun canAccessSettings(allowLauncher: Boolean): Boolean =
        Binder.getCallingUid() == Process.myUid() || (allowLauncher && callingPackage in setOf(
                "com.android.launcher", "com.oppo.launcher", "com.oplus.launcher",
                "com.coloros.launcher", "com.android.launcher3"))

    private fun enforceCaller(allowLauncher: Boolean = false) {
        if (canAccessSettings(allowLauncher)) return
        throw SecurityException("Only CherryPick can change settings; launchers may report icon appearance.")
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.cosmod.launcherglass.settings"
        val CONTENT_URI: Uri by lazy { Uri.parse("content://$AUTHORITY/settings") }
        const val PREFS_NAME = "launcher_monet_prefs"

        const val METHOD_REPORT_ICON_APPEARANCE = "reportIconAppearance"
        const val KEY_NATIVE_ICON_DARK = "native_icon_dark"
        const val KEY_NATIVE_FLUX_SUPPORT = "native_flux_support"
        // Launcher-side native icon trace, carried into the bug report so a
        // launcher build that cannot be installed locally still explains
        // which icon path it took.
        const val KEY_COMPAT_TRACE = "compat_trace"
        const val METHOD_GET_ALL = "getAll"
        const val METHOD_SET = "set"
        const val METHOD_SET_AUTO_APPEARANCE="setAutoAppearance"
        const val METHOD_WALLPAPER_CHANGED="wallpaperChanged"
        const val KEY_HIDE_HOME_GESTURE_BAR="hide_home_gesture_bar"
        const val KEY_MUSIC_ISLAND_EXPANSION="experimental_music_island_expansion"
        const val KEY_MUSIC_ISLAND_BLUR="music_island_blur"
        const val KEY_MUSIC_ISLAND_GLOW="music_island_glow"
        const val KEY_MUSIC_ISLAND_OUTER="music_island_outer_spacing"
        const val KEY_MUSIC_ISLAND_CONTENT_X="music_island_content_x"
        const val KEY_MUSIC_ISLAND_CONTENT_Y="music_island_content_y"
        const val KEY_MUSIC_ISLAND_RADIUS="music_island_radius"
        val MUSIC_ISLAND_SPACING=mapOf(KEY_MUSIC_ISLAND_OUTER to 8,KEY_MUSIC_ISLAND_CONTENT_X to 0,KEY_MUSIC_ISLAND_CONTENT_Y to 8,KEY_MUSIC_ISLAND_RADIUS to 28)
        const val KEY_STATIC_ANIMATION_BLUR="experimental_static_animation_blur"
        const val KEY_MODULE_LOGGING="module_logging"
        const val KEY_APP_WINDOW_TILT="app_window_tilt"
        const val KEY_APP_GENIE="app_genie"
        const val KEY_APP_DROPLET="app_droplet"
        const val KEY_APP_GESTURE_BOUNCE="app_gesture_bounce"
        const val KEY_APP_OPEN_RESPONSE="app_open_response"
        const val KEY_APP_CLOSE_SPEED="app_close_speed"
        const val KEY_APP_GENIE_STRENGTH="app_genie_strength"
        const val KEY_APP_ANIMATION_SLOWDOWN="app_animation_slowdown"
        internal val APP_ANIMATION_SWITCHES=listOf(KEY_APP_WINDOW_TILT,KEY_APP_GENIE,
            KEY_APP_DROPLET,KEY_APP_GESTURE_BOUNCE)
        internal val APP_ANIMATION_RANGES=mapOf(KEY_APP_OPEN_RESPONSE to 120..500,
            KEY_APP_CLOSE_SPEED to 50..200,KEY_APP_GENIE_STRENGTH to 0..200,
            KEY_APP_ANIMATION_SLOWDOWN to 100..1000)
        const val KEY_SCENE_DRAG_BACKDROP="experimental_scene_drag_backdrop"

        const val KEY_LIGHT_HUE = "color_light_hue"
        const val KEY_LIGHT_SATURATION = "color_light_saturation"
        const val KEY_LIGHT_BRIGHTNESS = "color_light_brightness"
        const val KEY_DARK_HUE = "color_dark_hue"
        const val KEY_DARK_SATURATION = "color_dark_saturation"
        const val KEY_DARK_BRIGHTNESS = "color_dark_brightness"
        fun colorKeys(dark: Boolean): List<String> = if (dark)
            listOf(KEY_DARK_HUE, KEY_DARK_SATURATION, KEY_DARK_BRIGHTNESS)
        else listOf(KEY_LIGHT_HUE, KEY_LIGHT_SATURATION, KEY_LIGHT_BRIGHTNESS)

        const val KEY_ICON_APPEARANCE = "icon_appearance"
        const val KEY_ICON_COLOR_THEME = "icon_color_theme"
        const val KEY_CLEAR_BRIGHTNESS = "clear_brightness"
        const val KEY_COLOR_MODE = "color_mode"
        const val KEY_COLOR_HUE = "color_hue"
        const val KEY_COLOR_SATURATION = "color_saturation"
        const val KEY_COLOR_BRIGHTNESS = "color_brightness"

        const val KEY_BOOT_RESTART = "boot_restart"
        const val KEY_BOOT_RESTART_TOAST = "boot_restart_toast"
        const val KEY_ENABLED = "enabled"
        const val KEY_DEVELOPER_MODE = "developer_mode"
        const val KEY_AUTO_EDGE_HIGHLIGHT = "auto_edge_highlight"
        const val KEY_GPU_EFFECTS = "gpu_effects"
        const val KEY_HAZE_ENABLED = "glass_haze_enabled"
        const val KEY_BLUR_TRANSPARENCY = "experimental_blur_transparency"
        const val KEY_LIMIT_CLOSING_BLUR = "limit_closing_blur_fps"
        /** Developer: event-driven dock refresh and frame-aligned material sampling. */
        const val KEY_BLUR_TONE_ENABLED = "blur_tone_enabled"
        const val KEY_PHOTO_WIDGET_MATERIAL = "photo_widget_material"
        const val KEY_PHOTO_WIDGET_STYLE = "photo_widget_style"
        const val KEY_PHOTO_WIDGET_CORNER = "photo_widget_corner"
        const val KEY_PHOTO_WIDGET_SHADE = "photo_widget_shade"
        const val KEY_PHOTO_WIDGET_GLOW = "photo_widget_glow"
        const val KEY_PHOTO_WIDGET_RIM = "photo_widget_rim"
        const val KEY_PHOTO_WIDGET_BLUR = "photo_widget_blur"
        const val KEY_SMOOTH_SWIPE_LEAD = "experimental_smooth_swipe_lead"
        const val KEY_SWIPE_LEAD = "swipe_blur_lead"
        const val KEY_DISABLE_EDGE_OPTIMIZATION = "disable_edge_optimization"
        const val KEY_OPTIMIZE_MINI_ICONS = "optimize_folder_mini_icons"
        const val KEY_COLOR_ONLY_SMALL_FOLDER_ICONS = "color_only_small_folder_icons"
        const val KEY_OPTIMIZE_FOLDER_RENDERING = "optimize_folder_rendering"
        const val KEY_LEGACY_GLASS_EDGE = "legacy_glass_edge"
        /** Glass dock behind the hotseat icons. Paddings and radius: % of the icon size. */
        const val KEY_DOCK_ENABLED = "dock_enabled"
        const val KEY_DOCK_SIDE_PADDING = "dock_side_padding"
        const val KEY_DOCK_VERTICAL_PADDING = "dock_vertical_padding"
        const val KEY_DOCK_BLUR_HEIGHT = "dock_blur_height"
        const val KEY_DOCK_BLUR_Y = "dock_blur_y"
        const val KEY_DOCK_RADIUS = "dock_radius"
        /** On: the dock fits the hotseat icons and animates its width; off: it spans the full hotseat row. */
        const val KEY_DOCK_AUTO_LENGTH = "dock_auto_length"
        const val KEY_DOCK_AUTO_APPEARANCE = "dock_auto_appearance"
        const val KEY_AUTO_FOLDER_TINT = "auto_folder_tint"
        const val KEY_CUSTOM_FOLDER_TRANSPARENT = "custom_folder_transparent"
        const val DOCK_PADDING_MAX = 150
        /** Experimental (developer mode): transparency (0..100 %) of the tint over icons that are a full picture without a plate. */
        const val KEY_ARTWORK_TRANSPARENCY = "artwork_transparency"
        /** Local UI preference of the settings app; never sent to the launcher or exported in presets. */
        const val KEY_LEGACY_INTERFACE = "ui_legacy_interface"
        const val KEY_PHOTO_WIDGET_TINT = "photo_widget_tint"
        const val KEY_PHOTO_WIDGET_LIQUID_WIDTH = "photo_widget_liquid_width"
        const val KEY_PHOTO_WIDGET_LIQUID_DISTORTION = "photo_widget_liquid_distortion"
        const val KEY_FOLDER_ICONS_BLUR_ENABLED = "folder_icons_blur_enabled"
        const val KEY_PHOTO_WIDGET_OPACITY = "photo_widget_opacity"
        const val KEY_BLUR_VIBRANCY = "blur_vibrancy"
        const val KEY_BLUR_SATURATION = "blur_saturation"
        const val KEY_BLUR_LIGHTENING = "blur_lightening"
        const val KEY_BLUR_RADIUS_ENABLED = "blur_radius_enabled"
        const val KEY_BLUR_LOCATIONS_ENABLED = "blur_locations_enabled"
        const val KEY_BG_OPACITY = "bg_opacity"
        const val KEY_BLUR_ENABLED = "blur_enabled"
        const val KEY_FOLDER_BLUR_ENABLED = "folder_blur_enabled"
        const val KEY_DRAWER_BLUR_ENABLED = "drawer_blur_enabled"
        const val KEY_BLUR_RADIUS = "blur_radius"
        const val KEY_BLUR_MODE = "blur_mode"
        const val KEY_BLUR_STYLE = "blur_style"
        const val KEY_BLUR_QUALITY = "blur_quality"
        const val KEY_LIQUID_WIDTH = "liquid_width"
        const val KEY_LIQUID_DISTORTION = "liquid_distortion"
        const val BLUR_STYLE_FROSTED = 0
        const val BLUR_STYLE_LIQUID = 1
        const val BLUR_STYLE_COLOR = 2
        const val BLUR_STYLE_KYANT = 3
        const val BLUR_STYLE_CHRISTMAS = 4
        const val KEY_KYANT_WIDTH = "kyant_width"
        const val KEY_KYANT_DISTORTION = "kyant_distortion"
        const val KEY_KYANT_HIGHLIGHT = "kyant_highlight"
        const val KEY_KYANT_MAGNIFIER = "kyant_magnifier"
        const val KEY_KYANT_CONTROL_CENTER = "kyant_control_center"
        const val KEY_KYANT_DISPERSION = "kyant_dispersion"
        const val KEY_KYANT_ZOOM = "kyant_zoom"
        const val KEY_KYANT_VIBRANCY = "kyant_vibrancy"
        const val KEY_SWIPE_FPS = "swipe_blur_fps"
        const val KEY_LIVE_FPS = "live_blur_fps"
        const val KEY_DOCK_LIVE_BLUR = "dock_live_blur"
        const val KEY_DOCK_BLUR_FPS = "dock_blur_fps"
        const val KEY_IDLE_PAUSE = "idle_pause"
        const val KEY_GLYPH_STROKE_WIDTH = "glyph_stroke_width"
        const val KEY_GLYPH_STROKE_BRIGHTNESS = "glyph_stroke_brightness"
        const val KEY_GLYPH_STROKE = "glyph_stroke"
        const val KEY_GLYPH_STROKE_OPACITY = "glyph_stroke_opacity"
        const val KEY_GLYPH_BOTTOM_SHADE = "glyph_bottom_shade"
        const val KEY_GLYPH_BOTTOM_SHADE_ENABLED = "glyph_bottom_shade_enabled"
        const val KEY_ICON_STROKE = "icon_stroke"
        const val KEY_STROKE_OPACITY = "stroke_opacity"
        const val KEY_GLYPH_SHADOW = "glyph_shadow"
        const val KEY_SHADOW_OPACITY = "shadow_opacity"
        const val KEY_GRADIENT_OPACITY = "gradient_opacity"
        const val KEY_DESIGN_ENABLED = "design_enabled"
        const val KEY_VOLUME_ENABLED = "volume_enabled"

        const val BLUR_MODE_WALLPAPER = 0
        const val BLUR_MODE_LIVE = 1
    }
}
