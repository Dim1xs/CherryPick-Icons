package com.cosmod.launcherglass.xposed

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.cosmod.launcherglass.ui.SettingsDefaults
import com.cosmod.launcherglass.util.AutoIconStyle
import com.cosmod.launcherglass.ui.SettingsProvider
import com.cosmod.launcherglass.util.GlassLogger
import com.cosmod.launcherglass.util.LiveBlurEngine
import com.cosmod.launcherglass.util.WallpaperHelper

object PrefsHelper {
    @Volatile internal var iconLogoOverrides = emptyMap<String,com.cosmod.launcherglass.util.IconLogoOverrides.Placement>()
        private set
    @Volatile private var settingsSnapshot:android.os.Bundle?=null
    internal fun settingsSnapshot()=settingsSnapshot?.let {android.os.Bundle(it)}
    @Volatile var limitClosingBlur=true
        private set

    @Volatile var enabled: Boolean = SettingsDefaults.boolean(SettingsProvider.KEY_ENABLED)
    @Volatile var gpuEffects: Boolean = true
        internal set
    @Volatile var glassFinish = GlassFinish()
        internal set
    @Volatile var christmas = ChristmasGlass.read()
        internal set
    @Volatile internal var iconSnow: WeatherSnow.Texture? = null
        private set
    @Volatile var bgOpacity: Int = SettingsDefaults.integer(SettingsProvider.KEY_BG_OPACITY)
    @Volatile var blurEnabled: Boolean = SettingsDefaults.boolean(SettingsProvider.KEY_BLUR_ENABLED)
    @Volatile var smoothSwipeLead=false
    @Volatile var appWindowTilt=false
    @Volatile var appGenie=true
    @Volatile var appDroplet=true
    @Volatile var appGestureBounce=false
    @Volatile var appOpenResponse=240
    @Volatile var appCloseSpeed=100
    @Volatile var appGenieStrength=100
    @Volatile var appAnimationSlowdown=100
    @Volatile var swipeLead=SettingsDefaults.boolean(SettingsProvider.KEY_SWIPE_LEAD)
        private set
    @Volatile var disableEdgeOptimization=SettingsDefaults.boolean(SettingsProvider.KEY_DISABLE_EDGE_OPTIMIZATION)
        private set
    @Volatile var optimizeMiniIcons=SettingsDefaults.boolean(SettingsProvider.KEY_OPTIMIZE_MINI_ICONS)
    @Volatile var colorOnlySmallFolderIcons=false
    @Volatile var optimizeFolderRendering=false
        private set
    @Volatile var legacyGlassEdge=false
        internal set
    @Volatile var dockEnabled=false
        private set
    @Volatile var dockSidePadding=SettingsDefaults.integer(SettingsProvider.KEY_DOCK_SIDE_PADDING)
        private set
    @Volatile var dockBlurHeight=100
    @Volatile var dockBlurY=0
    @Volatile var dockVerticalPadding=SettingsDefaults.integer(SettingsProvider.KEY_DOCK_VERTICAL_PADDING)
        private set
    @Volatile var dockRadius=SettingsDefaults.integer(SettingsProvider.KEY_DOCK_RADIUS)
        private set
    @Volatile var dockAutoLength=SettingsDefaults.boolean(SettingsProvider.KEY_DOCK_AUTO_LENGTH)
        private set
    /** Transparency (0..100 %) of the tinted picture of plate-less icons; adjustable in developer mode. */
    @Volatile var artworkTransparency=SettingsDefaults.integer(SettingsProvider.KEY_ARTWORK_TRANSPARENCY)
    @Volatile var artworkDetection=false
        internal set
    @Volatile var folderBlurEnabled: Boolean = SettingsDefaults.boolean(SettingsProvider.KEY_FOLDER_BLUR_ENABLED)
    @Volatile var folderIconsBlurEnabled=true
    @Volatile internal var widgets = WidgetMaterialSettings.read(android.os.Bundle())
    internal val widgetGlassEnabled get() = FeaturePolicy.desktop && widgets.enabled
    @Volatile var drawerBlurEnabled: Boolean = SettingsDefaults.boolean(SettingsProvider.KEY_DRAWER_BLUR_ENABLED)
    @Volatile var blurRadius: Int = SettingsDefaults.integer(SettingsProvider.KEY_BLUR_RADIUS)
    @Volatile var blurMode: Int = SettingsDefaults.integer(SettingsProvider.KEY_BLUR_MODE)
    @Volatile var blurStyle: Int = SettingsDefaults.integer(SettingsProvider.KEY_BLUR_STYLE)
    @Volatile var blurQuality=SettingsDefaults.integer(SettingsProvider.KEY_BLUR_QUALITY)
    @Volatile var liquidWidth=SettingsDefaults.integer(SettingsProvider.KEY_LIQUID_WIDTH)
    @Volatile var liquidDistortion=SettingsDefaults.integer(SettingsProvider.KEY_LIQUID_DISTORTION)
    val colorOnly:Boolean get()=blurStyle==SettingsProvider.BLUR_STYLE_COLOR
    @Volatile private var autoIconBackdrop=true
    val iconBackdropEnabled:Boolean get()=FeaturePolicy.icons && com.cosmod.launcherglass.util.MaterialMode.needsBackdrop(blurStyle,
        blurEnabled && (autoIconBackdrop || blurStyle==SettingsProvider.BLUR_STYLE_CHRISTMAS))
    val backdropEnabled:Boolean get()=(dockEnabled && DockSettings.needsOwnBackdrop) ||
        (folderBlurEnabled && (FolderSettings.needsTransparentBackdrop || FolderSettings.needsOwnBackdrop)) ||
        widgetGlassEnabled ||
        com.cosmod.launcherglass.util.MaterialMode.needsBackdrop(blurStyle,
            blurEnabled && (FeaturePolicy.icons || folderBlurEnabled || dockEnabled || widgetGlassEnabled))
    val kyantGlass:Boolean get()=blurStyle!=SettingsProvider.BLUR_STYLE_COLOR &&
        blurStyle!=SettingsProvider.BLUR_STYLE_CHRISTMAS && android.os.Build.VERSION.SDK_INT>=33
    val liquidGlass:Boolean get()=blurStyle!=SettingsProvider.BLUR_STYLE_FROSTED && kyantGlass
    @Volatile var kyant=KyantOptics.read()
    @Volatile var swipeFps=SettingsDefaults.integer(SettingsProvider.KEY_SWIPE_FPS)
    @Volatile var liveFps: Int = SettingsDefaults.integer(SettingsProvider.KEY_LIVE_FPS)
    @Volatile var dockLiveBlur=SettingsDefaults.boolean(SettingsProvider.KEY_DOCK_LIVE_BLUR)
    @Volatile var dockBlurFps=SettingsDefaults.integer(SettingsProvider.KEY_DOCK_BLUR_FPS)
    @Volatile var staticAnimationBlur=false
    @Volatile var sceneDragBackdrop=false
    @Volatile var idlePause: Boolean = SettingsDefaults.boolean(SettingsProvider.KEY_IDLE_PAUSE)
    @Volatile var iconStroke: Boolean = SettingsDefaults.boolean(SettingsProvider.KEY_ICON_STROKE)
    @Volatile var strokeOpacity: Int = SettingsDefaults.integer(SettingsProvider.KEY_STROKE_OPACITY)
    @Volatile var glyphStroke = false
    @Volatile var glyphStrokeOpacity = 40
    @Volatile var glyphStrokeWidth = 35
    @Volatile var glyphStrokeBrightness = 45
    @Volatile var glyphBottomShade = SettingsDefaults.integer(SettingsProvider.KEY_GLYPH_BOTTOM_SHADE)
    @Volatile var glyphShadow: Boolean = SettingsDefaults.boolean(SettingsProvider.KEY_GLYPH_SHADOW)
    @Volatile var shadowOpacity: Int = SettingsDefaults.integer(SettingsProvider.KEY_SHADOW_OPACITY)
    @Volatile var gradientOpacity: Int = SettingsDefaults.integer(SettingsProvider.KEY_GRADIENT_OPACITY)

    @Volatile var iconPalette = com.cosmod.launcherglass.util.IconPalette.from(0, 0, 0, 0)

    @Volatile var blurVibrancy = 0
        private set
    private var blurSaturation = 100
    internal fun plateColor(color:Int=iconPalette.background,saturation:Int=blurSaturation)=com.cosmod.launcherglass.util.PlateTone.saturation(color,saturation)
    @Volatile var blurLightening = 50
        private set
    @Volatile var blurColorFilter: android.graphics.ColorMatrixColorFilter? = null
    private var initialized = false
    private var nativeDarkIcons = false
    @Volatile private var loaded=false

    private val clearDarkBackdrop by lazy {
        android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply {
            setSaturation(.5f)
            postConcat(android.graphics.ColorMatrix().apply {setScale(.58f,.58f,.58f,1f)})
        })
    }

    internal fun backdropFilter(vibrancy:Int,palette:com.cosmod.launcherglass.util.IconPalette,useAutoPreset:Boolean=true,
        useIconClearBrightness:Boolean=true):android.graphics.ColorMatrixColorFilter? {
        if(useAutoPreset && palette.autoDark)when(palette.autoLook){
            AutoIconStyle.CLEAR -> if(!useIconClearBrightness || palette.clearBackdropBrightness>=100)return clearDarkBackdrop
            com.cosmod.launcherglass.util.AutoIconStyle.TINTED -> return null
        }
        if (useIconClearBrightness && palette.custom && palette.clear && palette.clearBackdropBrightness < 100) {
            val darkClear=useAutoPreset && palette.autoLook==AutoIconStyle.CLEAR && palette.autoDark
            val scale=com.cosmod.launcherglass.util.CustomIconTone.backdropScale(palette.clearBackdropBrightness)
            return android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply {
                if(darkClear)setSaturation(.5f)
                val brightness=if(darkClear)scale*.58f else scale
                postConcat(android.graphics.ColorMatrix().apply { setScale(brightness,brightness,brightness,1f) })
            })
        }
        val colorize=palette.custom && !palette.clear
        return if (!colorize || vibrancy>=100) null else {
                    val matrix = android.graphics.ColorMatrix()
                    if (colorize) {
                        // Replace source chroma instead of tinting a colored
                        // wallpaper. Plate saturation changes the overlay color
                        // separately, independently of this chroma filter.
                        matrix.setSaturation(0f)
                        val hue = android.graphics.Color.HSVToColor(floatArrayOf(palette.tintHue.toFloat(),1f,1f))
                        val strength = palette.tintSaturation / 100f
                        val tint = android.graphics.ColorMatrix().apply { setScale(
                            1f-strength+strength*android.graphics.Color.red(hue)/255f,
                            1f-strength+strength*android.graphics.Color.green(hue)/255f,
                            1f-strength+strength*android.graphics.Color.blue(hue)/255f,1f) }
                        matrix.postConcat(tint)
                    }
                    // Vibrancy restores source chroma that a custom tint may
                    // otherwise replace. Blend the complete legacy transform
                    // toward identity, preserving its old behavior at zero.
                    val keep=(vibrancy/100f).coerceIn(0f,1f)
                    if(keep>0f){
                        val identity=android.graphics.ColorMatrix().array
                        val values=matrix.array
                        for(i in values.indices)values[i]=values[i]*(1f-keep)+identity[i]*keep
                        matrix.set(values)
                    }
                    android.graphics.ColorMatrixColorFilter(matrix)
                }
    }
    fun init(context: Context) {
        if (initialized) return
        initialized = true

        AutoMenuBridge.initialize(context)
        loadPrefs(context)
        android.app.WallpaperManager.getInstance(context).addOnColorsChangedListener({ _, which ->
            if (which and android.app.WallpaperManager.FLAG_SYSTEM != 0) {
                com.cosmod.launcherglass.util.AutoIconPalette.invalidateWallpaper()
                loadPrefs(context)
            }
        }, Handler(Looper.getMainLooper()))
        for(delay in listOf(250L,750L,1500L,3000L))Handler(Looper.getMainLooper()).postDelayed({if(!loaded)loadPrefs(context)},delay)
        context.registerComponentCallbacks(object : android.content.ComponentCallbacks {
            override fun onConfigurationChanged(configuration: android.content.res.Configuration) {
                val dark = configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                loadPrefs(context, dark)
            }
            override fun onLowMemory() {}
        })

        try {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    // The menu's worker already reads the persisted snapshot after its write.
                    if (uri == SettingsProvider.CONTENT_URI && AutoMenuBridge.deferProviderNotification()) return
                    loadPrefs(context)
                }
            }
            context.contentResolver.registerContentObserver(SettingsProvider.CONTENT_URI, true, observer)
            com.cosmod.launcherglass.util.SystemIconColors.changedUris().forEach { uri ->
                runCatching { context.contentResolver.registerContentObserver(uri, false, observer) }
            }
            GlassLogger.i(
                "PrefsHelper",
                "Initialized & ContentObserver registered: bgOpacity=$bgOpacity%, blur=$blurEnabled(mode=$blurMode, fps=$liveFps, idlePause=$idlePause, r=$blurRadius)"
            )
        } catch (t: Throwable) {
            GlassLogger.e("PrefsHelper", "Failed to register ContentObserver", t)
        }
    }

    fun loadPrefs(context: Context, systemDark: Boolean? = null) {
        val remote = runCatching {
            context.contentResolver.call(SettingsProvider.CONTENT_URI, SettingsProvider.METHOD_GET_ALL, null, null)
        }.getOrNull()
        if (remote != null) AutoMenuBridge.remember(context, remote)
        val base = remote ?: settingsSnapshot ?: AutoMenuBridge.cachedSettings(context) ?: return
        applyPrefs(context, systemDark, AutoMenuBridge.effective(base), reportNativeAppearance = remote != null)
        if (remote != null) AutoMenuBridge.reconnect()
    }

    internal fun applyAutoMenuSettings(context: Context, bundle: android.os.Bundle) {
        val current = settingsSnapshot
        val changed = current?.takeIf { it.keySet() == bundle.keySet() }?.let { previous ->
            bundle.keySet().filter { previous.get(it) != bundle.get(it) }
        }
        if (changed?.isEmpty() == true) return
        val appearanceOnly = bundle.getInt(com.cosmod.launcherglass.util.AutoIconStyle.ENGINE)==1 &&
            changed?.all(AutoMenuBridge::isEditableSetting)==true
        applyPrefs(context, null, bundle, reportNativeAppearance = false, appearanceOnly = appearanceOnly)
    }

    private fun applyPrefs(context: Context, systemDark: Boolean?, bundle: android.os.Bundle, reportNativeAppearance: Boolean,
        appearanceOnly: Boolean = false) {
        try {
            settingsSnapshot=android.os.Bundle(bundle)
            val iconLogoKey=com.cosmod.launcherglass.util.IconLogoOverrides.KEY
            val newIconLogoOverrides=com.cosmod.launcherglass.util.IconLogoOverrides.read(bundle.getString(iconLogoKey)
                ?.split('\n').orEmpty())
            val iconLogosChanged=newIconLogoOverrides!=iconLogoOverrides
            iconLogoOverrides=newIconLogoOverrides

            val featureChanged=FeaturePolicy.load(bundle)
            DesktopGeometry.load(bundle)

            val newEnabled = bundle.getBoolean(SettingsProvider.KEY_ENABLED, SettingsDefaults.boolean(SettingsProvider.KEY_ENABLED))
            val newIconSnow = if (newEnabled && FeaturePolicy.icons && AutoIconStyle.enabled(bundle, AutoIconStyle.ICON_SNOW))
                WeatherSnow.load(context) else null
            val autoAppearance=bundle.getInt(AutoIconStyle.ENGINE,AutoIconStyle.DEFAULT_ENGINE)==1
            val newAutoIconBackdrop=!autoAppearance || AutoIconStyle.enabled(bundle,AutoIconStyle.BACKGROUND)
            val toneEnabled=autoAppearance || bundle.getBoolean(SettingsProvider.KEY_BLUR_TONE_ENABLED,true)
            var newBgOpacity = if (toneEnabled)
                bundle.getInt(SettingsProvider.KEY_BG_OPACITY, SettingsDefaults.integer(SettingsProvider.KEY_BG_OPACITY)).coerceIn(0,100) else 0
            val newBlurEnabled = autoAppearance || bundle.getInt(SettingsProvider.KEY_BLUR_STYLE,0)==SettingsProvider.BLUR_STYLE_COLOR || bundle.getBoolean(SettingsProvider.KEY_BLUR_ENABLED, SettingsDefaults.boolean(SettingsProvider.KEY_BLUR_ENABLED))
            val locationBlurEnabled = if(autoAppearance)AutoIconStyle.enabled(bundle,AutoIconStyle.LOCATIONS)
                else bundle.getBoolean(SettingsProvider.KEY_BLUR_LOCATIONS_ENABLED,true)
            val newFolderBlurEnabled = FeaturePolicy.desktop && bundle.getBoolean(SettingsProvider.KEY_FOLDER_BLUR_ENABLED, SettingsDefaults.boolean(SettingsProvider.KEY_FOLDER_BLUR_ENABLED))
            val newFolderIconsBlurEnabled=locationBlurEnabled && if(autoAppearance)AutoIconStyle.enabled(bundle,AutoIconStyle.FOLDER_ICONS)
                else bundle.getBoolean(SettingsProvider.KEY_FOLDER_ICONS_BLUR_ENABLED,true)
            val newDrawerBlurEnabled=FeaturePolicy.drawerStyling && locationBlurEnabled && if(autoAppearance)AutoIconStyle.enabled(bundle,AutoIconStyle.DRAWER)
                else bundle.getBoolean(SettingsProvider.KEY_DRAWER_BLUR_ENABLED,SettingsDefaults.boolean(SettingsProvider.KEY_DRAWER_BLUR_ENABLED))
            val widgetWallpaperTone = if (WidgetMaterialSettings.followsWallpaper(bundle))
                com.cosmod.launcherglass.util.IconPalette.wallpaperTone(context) else null
            val widgetElementsChanged = WidgetElementColors.update(bundle)
            val rawWidgets = WidgetMaterialSettings.read(bundle, widgetWallpaperTone)
            val newWidgets = rawWidgets.copy(enabled = FeaturePolicy.desktop && rawWidgets.enabled)
            val developer=bundle.getBoolean(SettingsProvider.KEY_DEVELOPER_MODE,false)
            val newBlurStyle = if(autoAppearance) {
                val key=com.cosmod.launcherglass.util.AutoIconStyle.MATERIAL
                com.cosmod.launcherglass.util.AutoIconStyle.materialMode(bundle.getInt(key,1),android.os.Build.VERSION.SDK_INT>=33)
            }else com.cosmod.launcherglass.util.MaterialMode.normalize(bundle.getInt(SettingsProvider.KEY_BLUR_STYLE, SettingsDefaults.integer(SettingsProvider.KEY_BLUR_STYLE)))
                .let {if(it==SettingsProvider.BLUR_STYLE_CHRISTMAS && android.os.Build.VERSION.SDK_INT<33)SettingsProvider.BLUR_STYLE_FROSTED else it}
            val newChristmas=ChristmasGlass.read(bundle)
            val christmasChanged=newChristmas!=christmas
            fun transparency(mode:Int)=com.cosmod.launcherglass.util.MaterialMode.blurTransparency(mode,autoAppearance,developer,
                bundle.getInt(SettingsProvider.KEY_BLUR_TRANSPARENCY,SettingsDefaults.integer(SettingsProvider.KEY_BLUR_TRANSPARENCY)),
                AutoIconStyle.value(bundle,AutoIconStyle.TRANSPARENCY))
            val newGpuEffects=!developer || bundle.getBoolean(SettingsProvider.KEY_GPU_EFFECTS,true)
            val newLimitClosingBlur=!developer || bundle.getBoolean(SettingsProvider.KEY_LIMIT_CLOSING_BLUR,true)
            val newLegacyGlassEdge=developer && bundle.getBoolean(SettingsProvider.KEY_LEGACY_GLASS_EDGE,false)
            val edgeChanged=EdgeLight.update(bundle) || newLegacyGlassEdge!=legacyGlassEdge
            val backendChanged=newGpuEffects!=gpuEffects
            val newSmoothSwipeLead=developer && bundle.getBoolean(SettingsProvider.KEY_SMOOTH_SWIPE_LEAD,false)
            val newGlassFinish = GlassFinish(
                transparency(newBlurStyle),
                (autoAppearance || developer) && android.os.Build.VERSION.SDK_INT >= 33 && bundle.getBoolean(SettingsProvider.KEY_HAZE_ENABLED, false),
                AutoIconStyle.bloomStrength(bundle),AutoIconStyle.value(bundle,AutoIconStyle.BLOOM_SPREAD),
                AutoIconStyle.value(bundle,AutoIconStyle.BLOOM_LAYER))
            val oldBlurTransparency=glassFinish.transparency
            val finishChanged = newGlassFinish != glassFinish
            val newSwipeLead=bundle.getBoolean(SettingsProvider.KEY_SWIPE_LEAD,SettingsDefaults.boolean(SettingsProvider.KEY_SWIPE_LEAD))
            val newDisableEdgeOptimization=bundle.getBoolean(SettingsProvider.KEY_DISABLE_EDGE_OPTIMIZATION,SettingsDefaults.boolean(SettingsProvider.KEY_DISABLE_EDGE_OPTIMIZATION))
            val newOptimizeMiniIcons=bundle.getBoolean(SettingsProvider.KEY_OPTIMIZE_MINI_ICONS,SettingsDefaults.boolean(SettingsProvider.KEY_OPTIMIZE_MINI_ICONS))
            val newColorOnlySmallFolderIcons=bundle.getBoolean(SettingsProvider.KEY_COLOR_ONLY_SMALL_FOLDER_ICONS)
            val defaultArtwork=SettingsDefaults.integer(SettingsProvider.KEY_ARTWORK_TRANSPARENCY)
            val newArtworkTransparency=if(developer)bundle.getInt(SettingsProvider.KEY_ARTWORK_TRANSPARENCY,defaultArtwork).coerceIn(0,100) else defaultArtwork
            val artworkChanged=newArtworkTransparency!=artworkTransparency || developer!=artworkDetection
            if(developer!=artworkDetection)IconBitmapProcessor.clearCache()
            val newDockEnabled=FeaturePolicy.desktop && bundle.getBoolean(SettingsProvider.KEY_DOCK_ENABLED,false)
            val newDockLiveBlur=bundle.getBoolean(SettingsProvider.KEY_DOCK_LIVE_BLUR,SettingsDefaults.boolean(SettingsProvider.KEY_DOCK_LIVE_BLUR))
            val newDockBlurFps=bundle.getInt(SettingsProvider.KEY_DOCK_BLUR_FPS,SettingsDefaults.integer(SettingsProvider.KEY_DOCK_BLUR_FPS)).coerceIn(1,60)
            val dockLiveChanged=newDockLiveBlur!=dockLiveBlur || newDockBlurFps!=dockBlurFps
            val wasDockEnabled=dockEnabled
            fun dockValue(key:String,max:Int)=bundle.getInt(key,SettingsDefaults.integer(key)).coerceIn(0,max)
            val newDockSide=dockValue(SettingsProvider.KEY_DOCK_SIDE_PADDING,SettingsProvider.DOCK_PADDING_MAX)
            val newDockVertical=dockValue(SettingsProvider.KEY_DOCK_VERTICAL_PADDING,SettingsProvider.DOCK_PADDING_MAX)
            val newDockHeight=if(developer)bundle.getInt(SettingsProvider.KEY_DOCK_BLUR_HEIGHT,100).coerceIn(50,200)else 100
            val newDockY=if(developer)bundle.getInt(SettingsProvider.KEY_DOCK_BLUR_Y,0).coerceIn(-120,120)else 0
            val newDockRadius=dockValue(SettingsProvider.KEY_DOCK_RADIUS,100)
            val newDockAutoLength=bundle.getBoolean(SettingsProvider.KEY_DOCK_AUTO_LENGTH,SettingsDefaults.boolean(SettingsProvider.KEY_DOCK_AUTO_LENGTH))
            val dockChanged=newDockY!=dockBlurY || newDockHeight!=dockBlurHeight || newDockEnabled!=dockEnabled || newDockSide!=dockSidePadding || newDockVertical!=dockVerticalPadding || newDockRadius!=dockRadius ||
                newDockAutoLength!=dockAutoLength
            val widgetChanged = newWidgets != widgets || widgetElementsChanged
            val widgetBackdropChanged = newWidgets.backdropChanged(widgets)
            val newBlurRadius = if(newBlurStyle==SettingsProvider.BLUR_STYLE_CHRISTMAS)newChristmas.blurRadius
                else if(autoAppearance)AutoIconStyle.blurRadius(bundle) else if (bundle.getBoolean(SettingsProvider.KEY_BLUR_RADIUS_ENABLED,true))
                bundle.getInt(SettingsProvider.KEY_BLUR_RADIUS, SettingsDefaults.integer(SettingsProvider.KEY_BLUR_RADIUS)).coerceIn(0,50) else 0
            val newBlurMode = bundle.getInt(SettingsProvider.KEY_BLUR_MODE, SettingsDefaults.integer(SettingsProvider.KEY_BLUR_MODE))
            val blurStyleChanged=newBlurStyle!=blurStyle
            val colorOnlyChanged=(newBlurStyle==SettingsProvider.BLUR_STYLE_COLOR)!=colorOnly
            val newBlurQuality=if(developer)
                bundle.getInt(SettingsProvider.KEY_BLUR_QUALITY,SettingsDefaults.integer(SettingsProvider.KEY_BLUR_QUALITY)).coerceIn(0,100)else 0
            val newLiquidWidth=bundle.getInt(SettingsProvider.KEY_LIQUID_WIDTH,SettingsDefaults.integer(SettingsProvider.KEY_LIQUID_WIDTH)).coerceIn(0,100)
            val newLiquidDistortion=bundle.getInt(SettingsProvider.KEY_LIQUID_DISTORTION,SettingsDefaults.integer(SettingsProvider.KEY_LIQUID_DISTORTION)).coerceIn(0,300)
            val newKyant=if(autoAppearance)KyantOptics.forAutomaticIcons(bundle) else KyantOptics.read(bundle)
            val geometryChanged=newLiquidWidth!=liquidWidth || newLiquidDistortion!=liquidDistortion || newKyant!=kyant
            val qualityChanged=newBlurQuality!=blurQuality
            val newLiveFps = bundle.getInt(SettingsProvider.KEY_LIVE_FPS, SettingsDefaults.integer(SettingsProvider.KEY_LIVE_FPS))
            val newIdlePause = bundle.getBoolean(SettingsProvider.KEY_IDLE_PAUSE, SettingsDefaults.boolean(SettingsProvider.KEY_IDLE_PAUSE))
            val designEnabled = bundle.getBoolean(SettingsProvider.KEY_DESIGN_ENABLED, SettingsDefaults.boolean(SettingsProvider.KEY_DESIGN_ENABLED))
            val newIconStroke = designEnabled && bundle.getBoolean(SettingsProvider.KEY_ICON_STROKE, SettingsDefaults.boolean(SettingsProvider.KEY_ICON_STROKE))
            val newStrokeOpacity = bundle.getInt(SettingsProvider.KEY_STROKE_OPACITY, SettingsDefaults.integer(SettingsProvider.KEY_STROKE_OPACITY))
            val newGlyphStroke = designEnabled && bundle.getBoolean(SettingsProvider.KEY_GLYPH_STROKE,
                SettingsDefaults.boolean(SettingsProvider.KEY_GLYPH_STROKE))
            fun outlineValue(key:String)=bundle.getInt(key,SettingsDefaults.integer(key)).coerceIn(0,100)
            val newGlyphStrokeOpacity = outlineValue(SettingsProvider.KEY_GLYPH_STROKE_OPACITY)
            val newGlyphStrokeWidth = outlineValue(SettingsProvider.KEY_GLYPH_STROKE_WIDTH)
            val newGlyphStrokeBrightness = outlineValue(SettingsProvider.KEY_GLYPH_STROKE_BRIGHTNESS)
            val shadeKey=SettingsProvider.KEY_GLYPH_BOTTOM_SHADE
            val shadeSwitch=SettingsProvider.KEY_GLYPH_BOTTOM_SHADE_ENABLED
            val newGlyphBottomShade=if(designEnabled && bundle.getBoolean(shadeSwitch,SettingsDefaults.boolean(shadeSwitch)))
                bundle.getInt(shadeKey,SettingsDefaults.integer(shadeKey)).coerceIn(0,100)else 0
            val glyphOutlineChanged = newGlyphStroke != glyphStroke || newGlyphStrokeOpacity != glyphStrokeOpacity ||
                newGlyphStrokeWidth != glyphStrokeWidth || newGlyphStrokeBrightness != glyphStrokeBrightness
            val newGlyphShadow = designEnabled && bundle.getBoolean(SettingsProvider.KEY_GLYPH_SHADOW, SettingsDefaults.boolean(SettingsProvider.KEY_GLYPH_SHADOW))
            val newShadowOpacity = bundle.getInt(SettingsProvider.KEY_SHADOW_OPACITY, SettingsDefaults.integer(SettingsProvider.KEY_SHADOW_OPACITY))
            val newGradientOpacity = if (designEnabled && bundle.getBoolean(SettingsProvider.KEY_VOLUME_ENABLED, SettingsDefaults.boolean(SettingsProvider.KEY_VOLUME_ENABLED)))
                bundle.getInt(SettingsProvider.KEY_GRADIENT_OPACITY, SettingsDefaults.integer(SettingsProvider.KEY_GRADIENT_OPACITY)) else 0
            val configuration = android.content.res.Configuration(context.resources.configuration)
            if (systemDark != null) {
                configuration.uiMode = (configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (if (systemDark) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO)
            }
            if (!appearanceOnly) nativeDarkIcons = NativeIconAppearance.read(context, configuration)
                ?: (systemDark ?: com.cosmod.launcherglass.util.IconPalette.isSystemDark(context))
            val fluxSupport=if(reportNativeAppearance)FluxIconSupport.read(context)else FluxIconSupport.UNKNOWN
            if(reportNativeAppearance && fluxSupport!=FluxIconSupport.UNKNOWN && bundle.getInt(SettingsProvider.KEY_NATIVE_FLUX_SUPPORT,0)!=fluxSupport) {
                context.contentResolver.call(SettingsProvider.CONTENT_URI,SettingsProvider.METHOD_REPORT_ICON_APPEARANCE,
                    null,android.os.Bundle().apply {putInt(SettingsProvider.KEY_NATIVE_FLUX_SUPPORT,fluxSupport)})
            }
            if (reportNativeAppearance && (!bundle.containsKey(SettingsProvider.KEY_NATIVE_ICON_DARK) ||
                bundle.getBoolean(SettingsProvider.KEY_NATIVE_ICON_DARK) != nativeDarkIcons)) {
                context.contentResolver.call(SettingsProvider.CONTENT_URI, SettingsProvider.METHOD_REPORT_ICON_APPEARANCE,
                    null, android.os.Bundle().apply { putBoolean(SettingsProvider.KEY_NATIVE_ICON_DARK, nativeDarkIcons) })
            }
            val darkIcons=com.cosmod.launcherglass.util.IconColorTheme.isDark(
                bundle.getInt(SettingsProvider.KEY_ICON_COLOR_THEME,0),nativeDarkIcons)
            val clearIcons = bundle.getInt(SettingsProvider.KEY_ICON_APPEARANCE, 1) == 0
            val colorKeys = SettingsProvider.colorKeys(darkIcons)
            val newPalette = (com.cosmod.launcherglass.util.AutoIconPalette.resolve(context, bundle, nativeDarkIcons)
                ?: com.cosmod.launcherglass.util.IconPalette.resolve(
                context, bundle.getInt(SettingsProvider.KEY_COLOR_MODE, 0),
                bundle.getInt(colorKeys[0], SettingsDefaults.integer(colorKeys[0])),
                bundle.getInt(colorKeys[1], SettingsDefaults.integer(colorKeys[1])),
                if (clearIcons) bundle.getInt(SettingsProvider.KEY_CLEAR_BRIGHTNESS, SettingsDefaults.integer(SettingsProvider.KEY_CLEAR_BRIGHTNESS))
                else bundle.getInt(colorKeys[2], SettingsDefaults.integer(colorKeys[2])), darkIcons, clearIcons))
                .let { com.cosmod.launcherglass.util.CustomIconTone.apply(it, bundle) }
                .copy(logoOverride = com.cosmod.launcherglass.util.LogoColor.read(bundle))
            if (newPalette.autoLook >= 0) newBgOpacity = AutoIconStyle.opacity(bundle,newPalette.autoLook,newPalette.autoDark)
            val newBlurVibrancy=if(autoAppearance)AutoIconStyle.backdropVibrancy(bundle) else if(toneEnabled)bundle.getInt(SettingsProvider.KEY_BLUR_VIBRANCY,0).coerceIn(0,200)else 0
            val vibrancyChanged=newBlurVibrancy!=blurVibrancy
            val newBlurSaturation = if(autoAppearance)AutoIconStyle.plateSaturation(bundle) else if (toneEnabled)
                bundle.getInt(SettingsProvider.KEY_BLUR_SATURATION,100).coerceIn(0,200) else 100
            val newBlurLightening = if(newBlurStyle==SettingsProvider.BLUR_STYLE_CHRISTMAS && autoAppearance)
                AutoIconStyle.christmasBlurLightening(bundle) else if(autoAppearance)AutoIconStyle.blurBrightness(bundle) else if (toneEnabled)
                bundle.getInt(SettingsProvider.KEY_BLUR_LIGHTENING,50).coerceIn(0,100) else 50
            val shadowToneChanged = newBlurLightening != blurLightening
            val blurColorsChanged = newBlurSaturation != blurSaturation || newBlurLightening != blurLightening
            val paletteChanged = newPalette != iconPalette
            val masterChanged = newEnabled != enabled

            if (masterChanged) {
                IconBitmapProcessor.clearCache()
            }
            val radiusChanged = newBlurRadius != blurRadius
            if (newBlurMode != blurMode) {
                LiveBlurEngine.invalidate()
            }
            val folderEnabledChanged=newFolderBlurEnabled!=folderBlurEnabled
            val snowChanged = newIconSnow !== iconSnow
            val materialChanged=christmasChanged || finishChanged || backendChanged || edgeChanged || newBgOpacity!=bgOpacity || newBlurEnabled!=blurEnabled || newBlurRadius!=blurRadius ||
                newAutoIconBackdrop!=autoIconBackdrop ||
                newFolderBlurEnabled!=folderBlurEnabled || newFolderIconsBlurEnabled!=folderIconsBlurEnabled || newDrawerBlurEnabled!=drawerBlurEnabled ||
                newIconStroke != iconStroke || newStrokeOpacity != strokeOpacity ||
                newGlyphShadow != glyphShadow || newShadowOpacity != shadowOpacity ||
                newGradientOpacity != gradientOpacity || newGlyphBottomShade != glyphBottomShade || glyphOutlineChanged || paletteChanged ||
                blurColorsChanged || blurStyleChanged || geometryChanged || vibrancyChanged || widgetChanged ||
                newSwipeLead!=swipeLead || newSmoothSwipeLead!=smoothSwipeLead || newDisableEdgeOptimization!=disableEdgeOptimization ||
                newOptimizeMiniIcons!=optimizeMiniIcons || newColorOnlySmallFolderIcons!=colorOnlySmallFolderIcons || artworkChanged

            if (blurColorsChanged || paletteChanged || vibrancyChanged) {
                blurSaturation = newBlurSaturation
                blurLightening = newBlurLightening
                blurColorFilter=backdropFilter(newBlurVibrancy,newPalette)
            }
            iconPalette = newPalette
            enabled = newEnabled
            gpuEffects=newGpuEffects
            glassFinish=newGlassFinish
            christmas=newChristmas
            iconSnow=newIconSnow
            if (snowChanged && newIconSnow == null) WeatherSnow.stop()
            limitClosingBlur=newLimitClosingBlur
            legacyGlassEdge=newLegacyGlassEdge
            sceneDragBackdrop=developer && bundle.getBoolean(SettingsProvider.KEY_SCENE_DRAG_BACKDROP,false)
            staticAnimationBlur=bundle.getBoolean(SettingsProvider.KEY_STATIC_ANIMATION_BLUR,false)
            GlassLogger.enabled=bundle.getBoolean(SettingsProvider.KEY_MODULE_LOGGING,SettingsDefaults.boolean(SettingsProvider.KEY_MODULE_LOGGING))
            appWindowTilt=FeaturePolicy.desktop && bundle.getBoolean(SettingsProvider.KEY_APP_WINDOW_TILT,false)
            appGenie=bundle.getBoolean(SettingsProvider.KEY_APP_GENIE,true)
            appDroplet=bundle.getBoolean(SettingsProvider.KEY_APP_DROPLET,true)
            appGestureBounce=bundle.getBoolean(SettingsProvider.KEY_APP_GESTURE_BOUNCE,false)
            fun animationValue(key:String)=bundle.getInt(key,SettingsDefaults.integer(key))
                .coerceIn(SettingsProvider.APP_ANIMATION_RANGES.getValue(key))
            appOpenResponse=animationValue(SettingsProvider.KEY_APP_OPEN_RESPONSE)
            appCloseSpeed=animationValue(SettingsProvider.KEY_APP_CLOSE_SPEED)
            appGenieStrength=animationValue(SettingsProvider.KEY_APP_GENIE_STRENGTH)
            appAnimationSlowdown=animationValue(SettingsProvider.KEY_APP_ANIMATION_SLOWDOWN)
            bgOpacity = newBgOpacity
            blurEnabled = newBlurEnabled
            autoIconBackdrop=newAutoIconBackdrop
            smoothSwipeLead=newSmoothSwipeLead
            swipeLead=newSwipeLead
            disableEdgeOptimization=newDisableEdgeOptimization
            optimizeMiniIcons=newOptimizeMiniIcons
            colorOnlySmallFolderIcons=newColorOnlySmallFolderIcons
            optimizeFolderRendering=bundle.getBoolean(SettingsProvider.KEY_OPTIMIZE_FOLDER_RENDERING)
            artworkTransparency=newArtworkTransparency;artworkDetection=developer
            dockBlurY=newDockY;dockBlurHeight=newDockHeight;dockEnabled=newDockEnabled;dockSidePadding=newDockSide;dockVerticalPadding=newDockVertical;dockRadius=newDockRadius
            dockAutoLength=newDockAutoLength
            folderBlurEnabled = newFolderBlurEnabled
            folderIconsBlurEnabled=newFolderIconsBlurEnabled
            drawerBlurEnabled = newDrawerBlurEnabled
            widgets = newWidgets
            blurRadius = newBlurRadius
            blurMode = newBlurMode
            blurStyle = newBlurStyle
            blurVibrancy=newBlurVibrancy
            blurQuality=newBlurQuality;liquidWidth=newLiquidWidth;liquidDistortion=newLiquidDistortion
            liveFps = newLiveFps.coerceIn(1,60)
            dockLiveBlur=newDockLiveBlur
            dockBlurFps=newDockBlurFps
            swipeFps=bundle.getInt(SettingsProvider.KEY_SWIPE_FPS,SettingsDefaults.integer(SettingsProvider.KEY_SWIPE_FPS)).coerceIn(1,120)
            kyant=newKyant
            idlePause = newIdlePause
            iconStroke = newIconStroke
            strokeOpacity = newStrokeOpacity
            glyphStroke = newGlyphStroke
            glyphStrokeOpacity = newGlyphStrokeOpacity
            glyphStrokeWidth = newGlyphStrokeWidth
            glyphStrokeBrightness = newGlyphStrokeBrightness
            glyphBottomShade = newGlyphBottomShade
            glyphShadow = newGlyphShadow
            shadowOpacity = newShadowOpacity
            gradientOpacity = newGradientOpacity
            val folderChanged=FolderSettings.updateFolder(bundle)
            val dockSettingsChanged=DockSettings.update(bundle)
            if(radiusChanged || blurStyleChanged || qualityChanged || vibrancyChanged || backendChanged ||
                newGlassFinish.transparency!=oldBlurTransparency || shadowToneChanged ||
                folderChanged || (folderEnabledChanged && (FolderSettings.own || FolderSettings.needsTransparentBackdrop)) ||
                dockSettingsChanged || (DockSettings.hasOwnAppearance && newDockEnabled!=wasDockEnabled) ||
                widgetBackdropChanged)WallpaperHelper.invalidate()
            WallpaperHelper.onProcessingSettingsChanged()

            // Publish all new values before invalidating recorded materials.
            // In particular, a contour toggle must rebuild the overlay itself,
            // not only update the wallpaper sampling RenderNode.
            if (paletteChanged || artworkChanged) {
                DynamicIconForeground.clear()
            }
            if (materialChanged || folderChanged || featureChanged || iconLogosChanged) {
                IconGlassHook.invalidateShaders()
                IconGlassHook.invalidateActiveIcons()
            } else if (snowChanged) {
                IconGlassHook.invalidateFolderPreviews()
                IconGlassHook.invalidateActiveIcons()
            }
            // Liquid and Frosted use the same native icon sources. Reloading the
            // workspace here rebuilds Quick App hosts and briefly restores their stock plates.
            if (loaded && (masterChanged || backendChanged || (colorOnlyChanged && !autoAppearance) || featureChanged)) {
                IconGlassHook.onIconThemeChanged()
                IconGlassHook.reloadNativeIcons()
            }

            if(enabled){
                ModuleHooks.setEnabled(true)
                com.cosmod.launcherglass.util.LauncherWallpaperCapture.onModuleEnabled()
            }
            if (!appearanceOnly || colorOnlyChanged) LiveBlurEngine.onPrefsChanged()
            NativeSurfaceLive.onSettingsChanged()
            TransitionCapture.onSettingsChanged()
            FolderMaterialHook.onSettingsChanged()
            LiftedBackdrop.onSettingsChanged()
            MultiIconMaterialHook.onSettingsChanged()
            PhotoWidgetMaterial.onSettingsChanged()
            if(dockChanged || dockLiveChanged || dockSettingsChanged || masterChanged || backendChanged ||
                (materialChanged && !DockSettings.auto))DockMaterial.onSettingsChanged()
            if(!enabled){
                IconGlassHook.onModuleDisabled()
                com.cosmod.launcherglass.util.LauncherWallpaperCapture.onModuleDisabled()
                ModuleHooks.setEnabled(false)
            }
            loaded=true
            WallpaperHelper.onPrefsReady()

            GlassLogger.i(
                "PrefsHelper",
                "Preferences loaded: enabled=$enabled, bgOpacity=$bgOpacity%, blur=$blurEnabled(mode=$blurMode, fps=$liveFps, swipeFps=$swipeFps, swipeLead=$swipeLead, idlePause=$idlePause, r=$blurRadius), stroke=$iconStroke($strokeOpacity%), glyphShadow=$glyphShadow($shadowOpacity%), gradient=$gradientOpacity%, palette=$iconPalette"
            )
        } catch (t: Throwable) {
            GlassLogger.e("PrefsHelper", "Failed to load preferences", t)
        }
    }
}
