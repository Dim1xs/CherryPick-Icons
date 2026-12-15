package com.cosmod.launcherglass.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.os.Bundle
import android.view.View
import com.cosmod.launcherglass.R
import com.cosmod.launcherglass.ui.SettingsProvider as Keys
import com.cosmod.launcherglass.util.*
import com.cosmod.launcherglass.xposed.*
import java.util.concurrent.Executor
import kotlin.math.roundToInt

/** Uses the launcher material renderers with a local sample layout. */
internal class ModuleAppearancePreview(
    context: Context,
    private val prefs: SharedPreferences,
    private val worker: Executor,
    private val scope: String,
    private val iconGrid: Boolean = false,
    private val materialMode: Int? = null,
    private val materialSample: Boolean = false,
    private val automaticLook: Int? = null,
    private val frozenSettings: Map<String, *>? = null
) : View(context) {
    private data class Request(val source:Bitmap,val processing:ScopedGlassSettings.Processing,val gpu:Boolean)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val iconOutline = Path()
    private var node=RenderNode("CherryPick.settingsPreview")
    private var outgoing:RenderNode?=null
    private var transition:ValueAnimator?=null
    private val dockRenderer=DockRenderer()
    private val emptyGlyph=Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888)
    private val widgetMasks = android.util.LruCache<Triple<Int, Int, Int>, Bitmap>(8)
    private var iconSnow: WeatherSnow.Texture? = null
    private val widgetInk = Paint(Paint.ANTI_ALIAS_FLAG)
    private val widgetPath = Path()
    private val photoPlaceholder by lazy { requireNotNull(context.getDrawable(R.drawable.ic_module_image)).mutate() }
    private val defaultFolderMask by lazy {
        Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).drawPath(ContinuousCorners.path(Path(), RectF(0f, 0f, 160f, 160f), 28f), paint)
        }
    }
    private var folderMask: Bitmap? = null
    private var folderShapeSource:String?=null
    private var wallpaper:Bitmap?=null
    private var processed:Map<Request,Bitmap> = emptyMap()
    private var pending:Set<Request> = emptySet()
    private var canPrepareBackdrop=true
    private var paletteOverride:IconPalette?=null
    private var dirty=true
    private var surfaceCorner: Float? = null
    private var icons:List<AppearanceIcons.Sample> = emptyList()
    private var launcherIcon: LauncherIconPreview.Sample? = null
    private var logoPlacement=IconLogoOverrides.default
    private var iconGlass=GlassStyle.icons()
    private var widgetMaterial=WidgetMaterialSettings.read(Bundle())
    private var widgetProcessing=ScopedGlassSettings.Processing(10,0,0,50,false)
    private var widgetElementsFollowBackground=false
    private var widgetElementPaint:Paint?=null
    private var iconProcessing=ScopedGlassSettings.Processing(0,0,0,50,false)
    private var saturation=100
    private var tintedPalette: IconPalette? = null
    private val tintedGlyphs = java.util.IdentityHashMap<Bitmap, Bitmap>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    var onPreviewChanged: (() -> Unit)? = null

    init {contentDescription=context.getString(R.string.ui_live_preview)}
    fun setSource(bitmap: Bitmap?, samples: List<AppearanceIcons.Sample>) {
        if (wallpaper !== bitmap) processed = emptyMap()
        wallpaper = bitmap
        icons = samples
        refresh()
    }
    fun setLoadedSource(bitmap: Bitmap?, samples: List<AppearanceIcons.Sample>, app: AppearanceIcons.Sample) =
        setSource(bitmap, if (scope=="app_icon") icons else if (materialSample) listOf(app) else samples)
    fun setAppIcon(sample:AppearanceIcons.Sample) = setSource(wallpaper,listOf(sample))
    fun setLauncherIcon(sample: LauncherIconPreview.Sample) {
        launcherIcon = sample
        redraw()
    }
    fun setLogoPlacement(value:IconLogoOverrides.Placement){
        if(logoPlacement==value)return
        logoPlacement=value
        redraw()
    }
    fun refresh(){paletteOverride=null;redraw()}
    fun animateMaterialChange(){
        if(!isAttachedToWindow || !node.hasDisplayList() || !ValueAnimator.areAnimatorsEnabled())return
        transition?.cancel()
        val previous=node
        outgoing=previous
        node=RenderNode("CherryPick.settingsPreview")
        transition=ValueAnimator.ofFloat(1f,0f).apply {
            duration=235L
            interpolator=android.view.animation.PathInterpolator(.22f,.4f,.28f,1f)
            addUpdateListener {previous.alpha=it.animatedValue as Float;invalidate()}
            addListener(object:AnimatorListenerAdapter(){
                override fun onAnimationEnd(animation:Animator){
                    outgoing=null
                    transition=null
                    invalidate()
                }
            })
            start()
        }
        dirty=true
    }

    override fun onDetachedFromWindow(){
        transition?.cancel()
        super.onDetachedFromWindow()
    }
    fun setCornerRadius(radius: Float) {
        if (surfaceCorner == radius) return
        surfaceCorner = radius
        redraw()
    }
    fun setPaletteOverride(value:IconPalette){paletteOverride=value;redraw()}
    private fun redraw(){dirty=true;invalidate();onPreviewChanged?.invoke()}
    private fun n(key:String)=number(key,SettingsDefaults.integer(key))
    private fun b(key:String)=flag(key,SettingsDefaults.boolean(key))
    private fun number(key:String,default:Int)=if(frozenSettings==null)prefs.getInt(key,default)
        else frozenSettings[key] as? Int ?: default
    private fun flag(key:String,default:Boolean)=if(frozenSettings==null)prefs.getBoolean(key,default)
        else frozenSettings[key] as? Boolean ?: default
    private fun desktopFeature(key:String)=b(ModuleFeatures.DESKTOP) && b(key)

    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){dirty=true}

    fun tileBitmap(w: Int, h: Int): Bitmap {
        // These views are dedicated to Module tiles and are drawn offscreen.
        layout(0, 0, w, h)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            configureMaterials()
            scene(Canvas(it))
        }
    }

    fun capturePreset(w:Int,h:Int,ready:(Bitmap)->Unit) {
        val first=tileBitmap(w,h)
        if(pending.isEmpty()){ready(first);return}
        onPreviewChanged={
            if(pending.isEmpty()){
                onPreviewChanged=null
                canPrepareBackdrop=false
                first.recycle()
                ready(tileBitmap(w,h))
            }
        }
    }

    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        if(width<=0 || height<=0)return
        if (!canvas.isHardwareAccelerated) {
            configureMaterials()
            scene(canvas)
            return
        }
        if(dirty || !node.hasDisplayList()) {
            configureMaterials()
            node.setPosition(0,0,width,height)
            val recording=node.beginRecording(width,height)
            try {scene(recording)} finally {node.endRecording()}
            dirty=false
        }
        canvas.drawRenderNode(node)
        outgoing?.let(canvas::drawRenderNode)
    }

    // The Activity and the injected launcher have separate process state.
    // Initialise only the material values here, without installing hooks.
    private fun configureMaterials(){
        val nativeShape=if(frozenSettings==null)prefs.getString(FolderPreviewShape.KEY,null)
            else frozenSettings[FolderPreviewShape.KEY] as? String
        if(nativeShape!=folderShapeSource){
            folderShapeSource=nativeShape
            folderMask = nativeShape?.let { encoded -> runCatching {
                val bytes=android.util.Base64.decode(encoded,android.util.Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            }.getOrNull() }
        }
        val dark=com.cosmod.launcherglass.util.IconColorTheme.isDark(n(Keys.KEY_ICON_COLOR_THEME),
            flag(Keys.KEY_NATIVE_ICON_DARK,IconPalette.isSystemDark(context)))
        val keys=Keys.colorKeys(dark)
        val clear=n(Keys.KEY_ICON_APPEARANCE)==0
        val appearance = Bundle().apply {
            AutoIconStyle.defaults.forEach { (key, fallback) -> putInt(key, number(key, fallback)) }
            AutoIconStyle.switches.forEach { (key, fallback) -> putBoolean(key, flag(key, fallback)) }
            automaticLook?.let { putInt(AutoIconStyle.ENGINE,1);putInt(AutoIconStyle.LOOK,it) }
        }
        val bundle=Bundle().apply {
            for((key,value) in frozenSettings ?: prefs.all)when(value){is Int->putInt(key,value);is Boolean->putBoolean(key,value)}
        }
        val widgetWallpaperTone = if (WidgetMaterialSettings.followsWallpaper(bundle)) IconPalette.wallpaperTone(context) else null
        widgetMaterial = WidgetMaterialSettings.read(bundle, widgetWallpaperTone)
        widgetProcessing = ScopedGlassSettings.Processing(
            widgetMaterial.radius, 0, 0, 50, widgetMaterial.liquid, transparency = widgetMaterial.blurTransparency
        )
        widgetElementsFollowBackground = bundle.getBoolean(WidgetSettings.ELEMENTS_FOLLOW_BG, false)
        widgetElementPaint = if (bundle.getBoolean(WidgetSettings.LOGO_TINT, false) && !widgetElementsFollowBackground) {
            Paint().apply {
                colorFilter = ColorMatrixColorFilter(
                    WidgetElementTint.matrix(
                        WidgetMaterialSettings.color(
                            n(WidgetSettings.LOGO_HUE),
                            n(WidgetSettings.LOGO_SATURATION),
                            n(WidgetSettings.LOGO_BRIGHTNESS),
                            0,
                        ),
                        n(WidgetSettings.LOGO_TRANSPARENCY),
                    )
                )
            }
        } else null
        PrefsHelper.iconPalette=(paletteOverride ?: AutoIconPalette.resolve(context, appearance,
            flag(Keys.KEY_NATIVE_ICON_DARK,IconPalette.isSystemDark(context))) ?: IconPalette.resolve(context,n(Keys.KEY_COLOR_MODE),n(keys[0]),n(keys[1]),
            if(clear)n(Keys.KEY_CLEAR_BRIGHTNESS)else n(keys[2]),dark,clear))
            .let { CustomIconTone.apply(it, bundle) }
            .copy(logoOverride = com.cosmod.launcherglass.util.LogoColor.read(bundle))
        PrefsHelper.legacyGlassEdge = flag(Keys.KEY_DEVELOPER_MODE, false) && flag(Keys.KEY_LEGACY_GLASS_EDGE, false)
        EdgeLight.update(bundle)
        val design=b(Keys.KEY_DESIGN_ENABLED)
        PrefsHelper.iconStroke=design && b(Keys.KEY_ICON_STROKE)
        PrefsHelper.strokeOpacity=n(Keys.KEY_STROKE_OPACITY)
        PrefsHelper.glyphStroke=design && b(Keys.KEY_GLYPH_STROKE)
        PrefsHelper.glyphStrokeWidth=n(Keys.KEY_GLYPH_STROKE_WIDTH)
        PrefsHelper.glyphStrokeOpacity=n(Keys.KEY_GLYPH_STROKE_OPACITY)
        PrefsHelper.glyphStrokeBrightness=n(Keys.KEY_GLYPH_STROKE_BRIGHTNESS)
        PrefsHelper.glyphBottomShade=if(design && b(Keys.KEY_GLYPH_BOTTOM_SHADE_ENABLED))
            n(Keys.KEY_GLYPH_BOTTOM_SHADE).coerceIn(0,100)else 0
        PrefsHelper.glyphShadow=design && b(Keys.KEY_GLYPH_SHADOW)
        PrefsHelper.shadowOpacity=n(Keys.KEY_SHADOW_OPACITY)
        PrefsHelper.gradientOpacity=if(design && b(Keys.KEY_VOLUME_ENABLED))n(Keys.KEY_GRADIENT_OPACITY)else 0
        val tone=b(Keys.KEY_BLUR_TONE_ENABLED)
        val vibrancy=if(tone)n(Keys.KEY_BLUR_VIBRANCY)else 0
        saturation=if(tone)n(Keys.KEY_BLUR_SATURATION)else 100
        val lightening=if(tone)n(Keys.KEY_BLUR_LIGHTENING)else 50
        PrefsHelper.bgOpacity=if(tone)n(Keys.KEY_BG_OPACITY)else 0
        PrefsHelper.iconPalette.takeIf { it.autoLook >= 0 }?.let {
            PrefsHelper.bgOpacity=AutoIconStyle.opacity(appearance,it.autoLook,it.autoDark)
        }
        PrefsHelper.blurStyle=materialMode ?: MaterialMode.normalize(n(Keys.KEY_BLUR_STYLE))
        PrefsHelper.blurRadius=if(b(Keys.KEY_BLUR_RADIUS_ENABLED))n(Keys.KEY_BLUR_RADIUS)else if(materialSample)20 else 0
        PrefsHelper.blurQuality=if(b(Keys.KEY_DEVELOPER_MODE))n(Keys.KEY_BLUR_QUALITY)else 0
        PrefsHelper.gpuEffects=!b(Keys.KEY_DEVELOPER_MODE) || b(Keys.KEY_GPU_EFFECTS)
        if (scope == "app_icon") {
            PrefsHelper.artworkDetection = b(Keys.KEY_DEVELOPER_MODE)
            PrefsHelper.artworkTransparency = if (PrefsHelper.artworkDetection) n(Keys.KEY_ARTWORK_TRANSPARENCY)
                else SettingsDefaults.integer(Keys.KEY_ARTWORK_TRANSPARENCY)
        }
        PrefsHelper.blurColorFilter=PrefsHelper.backdropFilter(vibrancy,PrefsHelper.iconPalette)
        PrefsHelper.kyant=KyantOptics.read(bundle)
        if(PrefsHelper.iconPalette.autoLook>=0){
            PrefsHelper.blurStyle=materialMode ?: AutoIconStyle.materialMode(appearance.getInt(AutoIconStyle.MATERIAL,1),android.os.Build.VERSION.SDK_INT>=33)
            PrefsHelper.blurRadius=AutoIconStyle.blurRadius(appearance)
            PrefsHelper.kyant=KyantOptics.forAutomaticIcons(appearance,bundle)
            saturation=AutoIconStyle.plateSaturation(appearance)
            PrefsHelper.blurColorFilter=PrefsHelper.backdropFilter(AutoIconStyle.backdropVibrancy(appearance),PrefsHelper.iconPalette)
        }
        val auto=PrefsHelper.iconPalette.autoLook>=0
        PrefsHelper.christmas=ChristmasGlass.read(appearance)
        val snow = if (AutoIconStyle.enabled(appearance, AutoIconStyle.ICON_SNOW)) WeatherSnow.load(context) else null
        if (iconSnow != null && snow == null && frozenSettings == null) WeatherSnow.stop()
        iconSnow = snow
        val christmas=PrefsHelper.blurStyle==MaterialMode.CHRISTMAS
        if(christmas)PrefsHelper.blurRadius=PrefsHelper.christmas.blurRadius
        PrefsHelper.glassFinish=GlassFinish(
            MaterialMode.blurTransparency(PrefsHelper.blurStyle,auto,b(Keys.KEY_DEVELOPER_MODE),n(Keys.KEY_BLUR_TRANSPARENCY),
                AutoIconStyle.value(appearance,AutoIconStyle.TRANSPARENCY)),
            (auto || b(Keys.KEY_DEVELOPER_MODE)) && android.os.Build.VERSION.SDK_INT>=33 && b(Keys.KEY_HAZE_ENABLED),
            AutoIconStyle.bloomStrength(appearance),AutoIconStyle.value(appearance,AutoIconStyle.BLOOM_SPREAD),
            AutoIconStyle.value(appearance,AutoIconStyle.BLOOM_LAYER))
        FolderSettings.updateFolder(bundle)
        DockSettings.update(bundle)
        iconGlass=GlassStyle.icons().copy(plateColor=PrefsHelper.plateColor(PrefsHelper.iconPalette.background,saturation))
        iconProcessing=ScopedGlassSettings.Processing(iconGlass.radius,PrefsHelper.blurQuality,if(auto)AutoIconStyle.backdropVibrancy(appearance) else vibrancy,
            if(christmas && auto)AutoIconStyle.christmasBlurLightening(appearance)
            else if(auto)AutoIconStyle.blurBrightness(appearance) else lightening,
            iconGlass.liquid,iconGlass.kyant!=null,if(christmas)PrefsHelper.glassFinish.transparency else iconGlass.finish.transparency)
    }

    private fun backdrop(canvas:Canvas,processing:ScopedGlassSettings.Processing):Bitmap? {
        val raw=wallpaper ?: return null
        val request=Request(raw,processing,PrefsHelper.gpuEffects)
        processed[request]?.let {return WallpaperHelper.forCanvas(it,canvas)}
        if(canPrepareBackdrop && request !in pending){
            pending=pending+request
            worker.execute {
                val image=runCatching {prepareWallpaper(request)}.getOrNull()
                main.post {
                    pending=pending-request
                    if(image!=null){
                        if(wallpaper===request.source)processed=(processed+ (request to image)).entries.takeLastEntries(4)
                    }
                    if(image!=null || frozenSettings!=null)redraw()
                }
            }
        }
        val available = processed.entries.lastOrNull {it.key.source===raw}?.value ?: raw
        return WallpaperHelper.forCanvas(available, canvas)
    }

    private fun Set<Map.Entry<Request,Bitmap>>.takeLastEntries(count:Int):Map<Request,Bitmap> =
        toList().takeLast(count).associate {it.key to it.value}

    private fun prepareWallpaper(job:Request):Bitmap {
        val raw=job.source
        val options=job.processing
        val height=minOf(600+options.quality*12,raw.height)
        val width=(height*raw.width.toFloat()/raw.height).roundToInt().coerceAtLeast(1)
        val radius=LiquidOptics.blurRadius(options.radius,height,options.liquid)
        if(job.gpu){
            runCatching {GpuWallpaperBlur.blurFolder(raw,width,height,radius,options.lightening,options.vibrancy,options.transparency)}.getOrNull()?.let {return it}
        }
        val scaled=Bitmap.createScaledBitmap(raw,width,height,true)
        val vivid=BackdropVibrancy.applyCpu(scaled,options.vibrancy)
        val blur=BlurOpacity.blurCpu(vivid,radius,options.transparency)
        return ShadowTone.applyCpu(blur,options.lightening)
    }

    private fun scene(canvas:Canvas) {
        val w=width.toFloat();val h=height.toFloat()
        val frame=RectF(0f,0f,w,h)
        val radius=surfaceCorner ?: resources.displayMetrics.density*when {
            materialSample -> width / resources.displayMetrics.density * .24f
            iconGrid -> 14f
            else -> 24f
        }
        val save=canvas.save()
        try {
            canvas.clipPath(ContinuousCorners.path(Path(),frame,radius))
            val raw=wallpaper
            paint.color=Color.WHITE
            if(raw!=null)canvas.drawBitmap(WallpaperHelper.forCanvas(raw,canvas),footprint(raw,frame).toRect(),frame,paint)
            else {
                paint.shader=LinearGradient(0f,0f,w,h,0xff163e4c.toInt(),0xff0c211d.toInt(),Shader.TileMode.CLAMP)
                canvas.drawRect(frame,paint)
                paint.shader=null
            }
            val edge=minOf(h*.58f,w*.19f)
            val top=(h-edge)/2f
            when(scope){
                "dock" -> drawDock(canvas,w,h,top,edge)
                "widgets" -> drawAllWidgets(canvas, w, h)
                "folders" -> drawFolders(canvas,w,h)
                "preset_desktop" -> {
                    drawIconGrid(canvas,w,h*.79f)
                    drawDock(canvas,w,h,h*.87f,edge)
                }
                "app_icon" -> {
                    val bounds = appIconBounds()
                    val native = launcherIcon
                    if (native != null && iconMaterialEnabled()) drawProcessedIcon(canvas, bounds, native.icon)
                    else icons.firstOrNull()?.let { drawIconLayers(canvas, bounds, it) }
                }
                "tile_icons" -> {
                    val size = minOf(h * .65f, w * .33f)
                    val y = (h - size) / 2
                    val count = minOf(2, icons.size)
                    for (index in 0 until count) {
                        val x = (w - size) / 2 + (index - (count - 1) / 2f) * (size + w * .10f)
                        drawIcon(canvas, RectF(x, y, x + size, y + size), index)
                    }
                }
                else -> when {
                    materialSample -> drawIcon(canvas,frame,0)
                    iconGrid -> drawIconGrid(canvas,w,h)
                    else -> drawIconRow(canvas,w,top,edge)
                }
            }
            if(raw==null && !materialSample && scope!="app_icon" && onPreviewChanged==null){
                paint.color=Color.WHITE
                paint.textAlign=Paint.Align.CENTER
                paint.textSize=10 * resources.displayMetrics.density
                canvas.drawText(context.getString(R.string.ui_preview_fallback),w/2,h-10*resources.displayMetrics.density,paint)
            }
        }finally{canvas.restoreToCount(save)}
    }

    /** A preview is a crop of the wallpaper, with unchanged proportions and sample coordinates. */
    private fun footprint(image:Bitmap,bounds:RectF):RectF {
        launcherIcon?.source?.let { placement ->
            val display = resources.displayMetrics
            val left = WallpaperFootprint.source(image, display.widthPixels, display.heightPixels,
                RectF(placement.left * display.widthPixels, placement.top * display.heightPixels,
                    placement.right * display.widthPixels, placement.bottom * display.heightPixels))
            val icon = appIconBounds()
            val scale = minOf(left.width() / icon.width(), left.height() / icon.height())
            val w = bounds.width() * scale
            val h = bounds.height() * scale
            val x = (left.centerX() + (bounds.left - icon.centerX()) * scale).coerceIn(0f, (image.width - w).coerceAtLeast(0f))
            val y = (left.centerY() + (bounds.top - icon.centerY()) * scale).coerceIn(0f, (image.height - h).coerceAtLeast(0f))
            return RectF(x, y, (x + w).coerceAtMost(image.width.toFloat()), (y + h).coerceAtMost(image.height.toFloat()))
        }
        val density = resources.displayMetrics.density
        val sceneWidth = if (materialSample) resources.displayMetrics.widthPixels - 32 * density else width.toFloat()
        val sceneHeight = if (materialSample) sceneWidth * .67f else height.toFloat()
        val sceneScale=maxOf(sceneWidth/image.width,sceneHeight/image.height)
        val left=(image.width-sceneWidth/sceneScale)/2
        val top=(image.height-sceneHeight/sceneScale)*.58f
        val offsetX = if (materialSample) (sceneWidth - width) / 2 else 0f
        val offsetY = if (materialSample) (sceneHeight - height) / 2 else 0f
        return RectF(left+(bounds.left+offsetX)/sceneScale,top+(bounds.top+offsetY)/sceneScale,
            left+(bounds.right+offsetX)/sceneScale,top+(bounds.bottom+offsetY)/sceneScale)
    }

    private fun appIconBounds(): RectF {
        val edge = minOf(width, height) * .68f
        return RectF((width - edge) / 2, (height - edge) / 2, (width + edge) / 2, (height + edge) / 2)
    }

    private fun RectF.toRect()=Rect(left.roundToInt(),top.roundToInt(),right.roundToInt(),bottom.roundToInt())

    private fun drawIconRow(canvas:Canvas,w:Float,top:Float,edge:Float){
        val count=icons.size.coerceAtMost(4)
        val cell=w*.215f
        val left=(w-(count-1)*cell-edge)/2
        repeat(count){index->
            val x=left+index*cell
            drawIcon(canvas,RectF(x,top,x+edge,top+edge),index)
        }
    }

    private fun drawIconGrid(canvas: Canvas, w: Float, h: Float) {
        val cell = w / 4.16f
        val scale = if (desktopFeature(ModuleFeatures.LAYOUT)) n(DesktopSizing.ICON_SCALE) / 100f else 1f
        val edge = minOf(cell * .76f * scale, cell * .93f, h * .41f)
        repeat(minOf(icons.size, 8)) { index ->
            val x = w / 2 + (index % 4 - 1.5f) * cell - edge / 2
            val y = h * (if (index < 4) .29f else .71f)
            drawIcon(canvas, RectF(x, y - edge / 2, x + edge, y + edge / 2), index)
        }
    }

    private fun drawIcon(canvas:Canvas,bounds:RectF,index:Int){
        val sample=icons.getOrNull(index) ?: return
        val corner = bounds.width() * .24f
        iconOutline.rewind()
        iconOutline.addRoundRect(bounds, corner, corner, Path.Direction.CW)
        val clipped = canvas.save()
        canvas.clipPath(iconOutline)
        try {
            drawIconLayers(canvas, bounds, sample)
        } finally {
            canvas.restoreToCount(clipped)
        }
    }

    private fun iconMaterialEnabled() = when {
        automaticLook != null -> automaticLook != AutoIconStyle.OFF
        materialSample -> materialMode != null
        else -> b(Keys.KEY_ENABLED) && b(ModuleFeatures.ICONS) &&
            (n(AutoIconStyle.ENGINE) == 0 || AutoIconStyle.visibleLook(n(AutoIconStyle.LOOK)) != AutoIconStyle.OFF)
    }

    private fun drawIconLayers(canvas: Canvas, bounds: RectF, sample: AppearanceIcons.Sample) {
        var processedGlyph = false
        val icon = if (!iconMaterialEnabled()) null else {
            val glyph = sample.glyph
            val mask = sample.plate
            if (glyph == null || mask == null) {
                processedGlyph = true
                IconBitmapProcessor.getOrProcess(sample.stock)
            }
            else ProcessedIcon(glyph, mask, PrefsHelper.iconPalette.background)
        }
        if(icon==null){paint.color=Color.WHITE;canvas.drawBitmap(sample.stock,null,bounds,paint);return}
        val parts = if (processedGlyph) icon else icon.copy(glyphBitmap = tintGlyph(icon.glyphBitmap))
        drawProcessedIcon(canvas, bounds, parts)
    }

    private fun drawProcessedIcon(canvas: Canvas, bounds: RectF, icon: ProcessedIcon) {
        val iconBackdrop=iconGlass.christmas!=null || if(PrefsHelper.iconPalette.autoLook>=0)b(AutoIconStyle.BACKGROUND) else b(Keys.KEY_BLUR_ENABLED)
        val image=if((materialSample || iconBackdrop) && !IconMaterialRenderer.clearGlass(iconGlass))backdrop(canvas,iconProcessing)else null
        val source=image?.let {footprint(it,bounds)}
        val plateColor=if(image!=null)PrefsHelper.plateColor(icon.bgColor,saturation)else icon.bgColor
        val adjusted = if (scope == "app_icon") IconLogoTransform.apply(icon, logoPlacement) else icon
        val style = if (scope == "app_icon") iconGlass.copy(extendedLens = icon.plateMaskBitmap.width != icon.plateMaskBitmap.height)
            else iconGlass
        if (iconSnow != null) WeatherSnow.observe(this)
        IconMaterialRenderer.drawIcon(canvas, bounds.toRect(), adjusted, plateColor, style.opacity, image, source,
            style = style, snow = iconSnow)
    }

    private fun tintGlyph(glyph: Bitmap): Bitmap {
        val palette = PrefsHelper.iconPalette
        if (palette != tintedPalette) {
            tintedPalette = palette
            tintedGlyphs.clear()
        }
        return tintedGlyphs.getOrPut(glyph) {
            Bitmap.createBitmap(glyph.width, glyph.height, Bitmap.Config.ARGB_8888).also { bitmap ->
                val tint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = palette.filter }
                Canvas(bitmap).drawBitmap(glyph, 0f, 0f, tint)
            }
        }
    }

    private fun drawDock(canvas:Canvas,w:Float,h:Float,top:Float,edge:Float){
        if(desktopFeature(Keys.KEY_DOCK_ENABLED)){
            val side=edge*n(Keys.KEY_DOCK_SIDE_PADDING)/100f
            val padding=edge*n(Keys.KEY_DOCK_VERTICAL_PADDING)/100f
            val height=if(b(Keys.KEY_DEVELOPER_MODE))n(Keys.KEY_DOCK_BLUR_HEIGHT)else 100
            val (y0,y1)=DockGeometry.vertical(top,top+edge,padding,height)
            val extent=if(b(Keys.KEY_DOCK_AUTO_LENGTH))w*.42f else w*.45f
            val half=(extent+side).coerceAtMost(w*.48f)
            val bounds=RectF(w/2-half,y0.toFloat().coerceAtLeast(0f),w/2+half,y1.toFloat().coerceAtMost(h))
            val radius=DockGeometry.radius(edge,bounds.width(),bounds.height(),n(Keys.KEY_DOCK_RADIUS))
            val style=DockSettings.style().let {if(DockSettings.hasOwnAppearance)it else it.copy(plateColor=iconGlass.plateColor)}
            val image=if(!IconMaterialRenderer.clearGlass(style))backdrop(canvas,if(DockSettings.hasOwnAppearance)DockSettings.processing else iconProcessing)else null
            val path=ContinuousCorners.path(Path(),bounds,radius)
            dockRenderer.drawPlate(canvas,bounds.toRect(),path,radius,1f,image,image?.let {footprint(it,bounds)},style)
        }
        drawIconRow(canvas,w,top,edge)
    }

    private fun drawFolders(canvas:Canvas,w:Float,h:Float){
        val size=minOf(h*.79f,w*.42f)
        val left=(w-size)/2;val top=(h-size)/2
        val bounds=RectF(left,top,left+size,top+size)
        if(desktopFeature(Keys.KEY_FOLDER_BLUR_ENABLED)){
            val style=FolderSettings.regularStyle()
            drawPlate(canvas,bounds,style,FolderSettings.processingFor(style) ?: iconProcessing)
        }
        val edge=size*.34f
        repeat(minOf(icons.size,4)){index ->
            val x=left+size*.11f+index%2*size*.44f
            val y=top+size*.11f+index/2*size*.44f
            drawIcon(canvas,RectF(x,y,x+edge,y+edge),index)
        }
    }

    private fun drawAllWidgets(canvas: Canvas, width: Float, height: Float) {
        val gap = width * .045f
        val cardH = minOf(height * .76f, width * .34f)
        val weatherW = cardH * 1.48f
        val photoW = cardH * 1.24f
        val totalW = weatherW + gap + photoW
        val left = (width - totalW) / 2f
        val top = (height - cardH) / 2f
        drawWidgetCard(canvas, RectF(left, top, left + weatherW, top + cardH), isPhoto = false)
        drawWidgetCard(canvas, RectF(left + weatherW + gap, top, left + totalW, top + cardH), isPhoto = true)
    }

    private fun widgetStyle(): GlassStyle {
        val kyant = if (widgetMaterial.liquid && android.os.Build.VERSION.SDK_INT >= 33) {
            KyantOptics(
                width = widgetMaterial.width,
                distortion = widgetMaterial.distortion,
                highlight = 0,
                dispersion = widgetMaterial.dispersion,
                vibrancy = 100,
            )
        } else null
        val base = GlassStyle(
            liquid = widgetMaterial.liquid && kyant != null,
            width = widgetMaterial.width,
            distortion = widgetMaterial.distortion,
            radius = widgetMaterial.radius,
            opacity = widgetMaterial.backgroundTint?.opacity ?: 0,
            filter = widgetMaterial.effectiveBackdropFilter,
            plateColor = widgetMaterial.backgroundTint?.color ?: Color.WHITE,
            extendedLens = true,
            kyant = kyant,
            finish = GlassFinish(),
            widgetRefraction = true,
            widgetBackdrop = true,
        )
        if (widgetMaterial.christmas && android.os.Build.VERSION.SDK_INT >= 33) {
            return base.withChristmas(
                PrefsHelper.christmas.copy(
                    blur = widgetMaterial.radius > 0,
                    blurSize = widgetMaterial.radius,
                    plateOpacity = widgetMaterial.backgroundTint?.opacity ?: 0,
                )
            )
        }
        return base
    }

    private fun drawWidgetCard(canvas: Canvas, bounds: RectF, isPhoto: Boolean) {
        val styled = b(Keys.KEY_ENABLED) && b(ModuleFeatures.DESKTOP) &&
            widgetMaterial.enabled && (isPhoto || widgetMaterial.allWidgets)
        val radius = if (styled && widgetMaterial.customFrame) {
            minOf(bounds.width(), bounds.height()) * widgetMaterial.corner / 100f
        } else {
            bounds.height() * .20f
        }
        val mask = if (styled) {
            val h = bounds.height().roundToInt().coerceIn(140, 320)
            val w = (h * bounds.width() / bounds.height()).roundToInt().coerceAtLeast(1)
            val maskRadius = (radius * h / bounds.height()).roundToInt()
            val key = Triple(w, h, maskRadius)
            widgetMasks.get(key) ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                Canvas(it).drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), maskRadius.toFloat(), maskRadius.toFloat(), maskPaint)
                widgetMasks.put(key, it)
            }
        } else null

        val baseStyle = if (styled) widgetStyle() else null
        if (styled && mask != null && baseStyle != null) {
            val glass = when {
                baseStyle.christmas != null -> baseStyle.copy(
                    christmasScale = bounds.width() / mask.width,
                    christmasIdentity = if (isPhoto) 102 else 101,
                )
                baseStyle.liquid && baseStyle.kyant?.needsBackdrop == true ->
                    baseStyle.copy(cornerField = GlassGeometry.contourField(mask))
                else -> baseStyle
            }
            drawPlate(canvas, bounds, glass, widgetProcessing, mask)
        } else {
            widgetInk.reset()
            widgetInk.isAntiAlias = true
            widgetInk.color = 0xff26292f.toInt()
            canvas.drawRoundRect(bounds, radius, radius, widgetInk)
        }

        val rect = bounds.toRect()
        val contentSave = canvas.save()
        try {
            widgetPath.rewind()
            widgetPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            canvas.clipPath(widgetPath)
            if (styled) {
                val layerPaint = Paint().apply {
                    alpha = (widgetMaterial.opacity * 2.55f).roundToInt().coerceIn(0, 255)
                    if (!widgetMaterial.hasFade) colorFilter = widgetMaterial.tintFilter
                }
                canvas.saveLayer(bounds, layerPaint)
                if (widgetMaterial.hasFade && widgetMaterial.tintFilter != null) {
                    canvas.saveLayer(bounds, Paint().apply { colorFilter = widgetMaterial.tintFilter })
                }
            }
            if (isPhoto) {
                drawSamplePhotoContent(canvas, bounds)
            } else {
                drawSampleWeatherContent(canvas, bounds, drawElements = !styled || widgetElementsFollowBackground)
            }
            if (styled) {
                if (widgetMaterial.hasFade && widgetMaterial.tintFilter != null) {
                    canvas.restore()
                }
                if (widgetMaterial.hasFade) {
                    PhotoFade.apply(canvas, rect, widgetMaterial.fadeHeight, widgetMaterial.fade, widgetMaterial.fadeSmoothness)
                }
                canvas.restore()
            }
        } finally {
            canvas.restoreToCount(contentSave)
        }

        if (styled) {
            if (widgetMaterial.customFrame && widgetMaterial.shade > 0) {
                GlassFrame.draw(canvas, rect, radius, widgetMaterial.shade, 0, 0)
            }
            if (baseStyle?.christmas == null) {
                if (PrefsHelper.legacyGlassEdge) {
                    if (widgetMaterial.rim > 0 && mask != null) {
                        canvas.drawBitmap(GlassGeometry.rim(mask, opacity = widgetMaterial.rim), null, rect, paint)
                    }
                } else {
                    widgetPath.rewind()
                    widgetPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)
                    EdgeLight.drawPath(canvas, widgetPath, bounds, null, 1f, EdgeSettings.SURFACE_WIDGETS, highlight = widgetMaterial.liquid)
                }
            }
            if (!isPhoto && !widgetElementsFollowBackground) {
                val elemSave = canvas.save()
                try {
                    if (widgetElementPaint != null) canvas.saveLayer(bounds, widgetElementPaint)
                    drawWeatherElements(canvas, bounds)
                    if (widgetElementPaint != null) canvas.restore()
                } finally {
                    canvas.restoreToCount(elemSave)
                }
            }
        }
    }

    private fun drawSamplePhotoContent(canvas: Canvas, bounds: RectF) {
        widgetInk.reset()
        widgetInk.isAntiAlias = true
        widgetInk.shader = LinearGradient(
            bounds.left, bounds.top, bounds.left, bounds.bottom,
            intArrayOf(0xff3c7ec4.toInt(), 0xff7fb4df.toInt(), 0xff2b5349.toInt()),
            floatArrayOf(0f, .58f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(bounds, widgetInk)
        widgetInk.shader = null
        widgetInk.color = 0xfffde68a.toInt()
        canvas.drawCircle(bounds.right - bounds.width() * .26f, bounds.top + bounds.height() * .28f, bounds.height() * .11f, widgetInk)
        widgetPath.rewind()
        widgetPath.moveTo(bounds.left, bounds.bottom)
        widgetPath.lineTo(bounds.left + bounds.width() * .35f, bounds.top + bounds.height() * .56f)
        widgetPath.lineTo(bounds.left + bounds.width() * .68f, bounds.top + bounds.height() * .74f)
        widgetPath.lineTo(bounds.right, bounds.top + bounds.height() * .50f)
        widgetPath.lineTo(bounds.right, bounds.bottom)
        widgetPath.close()
        widgetInk.color = 0xff1e3a34.toInt()
        canvas.drawPath(widgetPath, widgetInk)
        val half = bounds.height() * .16f
        photoPlaceholder.setTint(0xc8ffffff.toInt())
        photoPlaceholder.bounds = RectF(
            bounds.centerX() - half, bounds.centerY() - half,
            bounds.centerX() + half, bounds.centerY() + half,
        ).toRect()
        photoPlaceholder.draw(canvas)
    }

    private fun drawSampleWeatherContent(canvas: Canvas, bounds: RectF, drawElements: Boolean) {
        widgetInk.reset()
        widgetInk.isAntiAlias = true
        widgetInk.shader = LinearGradient(
            bounds.left, bounds.top, bounds.right, bounds.bottom,
            intArrayOf(0xff23456b.toInt(), 0xff355c87.toInt()),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(bounds, widgetInk)
        widgetInk.shader = null
        if (drawElements) drawWeatherElements(canvas, bounds)
    }

    private fun drawWeatherElements(canvas: Canvas, bounds: RectF) {
        val size = bounds.height()
        val x = bounds.left + size * .38f
        val y = bounds.centerY() - size * .06f
        widgetInk.reset()
        widgetInk.isAntiAlias = true
        widgetInk.color = 0xffffdc81.toInt()
        canvas.drawCircle(x + size * .07f, y - size * .09f, size * .13f, widgetInk)
        widgetInk.color = Color.WHITE
        canvas.drawCircle(x - size * .05f, y, size * .115f, widgetInk)
        canvas.drawRoundRect(
            x - size * .18f, y - size * .01f,
            x + size * .17f, y + size * .11f,
            size * .06f, size * .06f, widgetInk,
        )
        widgetInk.textAlign = Paint.Align.LEFT
        widgetInk.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        widgetInk.textSize = size * .36f
        canvas.drawText("18°", bounds.left + size * .68f, y - (widgetInk.ascent() + widgetInk.descent()) / 2f, widgetInk)
        widgetInk.alpha = 210
        widgetInk.textSize = size * .15f
        canvas.drawText("Clear", bounds.left + size * .22f, bounds.bottom - size * .18f, widgetInk)
    }

    private fun drawPlate(canvas:Canvas,bounds:RectF,style:GlassStyle,processing:ScopedGlassSettings.Processing,mask:Bitmap=folderMask ?: defaultFolderMask){
        val image=if(!IconMaterialRenderer.clearGlass(style))backdrop(canvas,processing)else null
        val color=style.plateColor ?: PrefsHelper.plateColor()
        val alpha=style.opacity*255/100
        val rect=bounds.toRect()
        IconMaterialRenderer.draw(canvas,rect,mask,emptyGlyph,color,alpha,false,image,image?.let {footprint(it,bounds)},style=style.withoutEdgeHighlight()){target,rect,blurred ->
            if(!blurred)SurfaceMaterial.clearPlate(target,rect,mask,MaterialFinish.liftColor(color,style.finish.shaderBloom),
                alpha,style.christmas==null)
        }
        SurfaceMaterial.drawRims(canvas,rect,mask,style)
        if (style.folder && style.christmas == null && !PrefsHelper.legacyGlassEdge) {
            EdgeLight.draw(
                canvas, rect, mask, null, style.liquid,
                surface = EdgeSettings.SURFACE_FOLDERS,
                displayEdge = minOf(bounds.width(), bounds.height()),
                density = resources.displayMetrics.density,
            )
        }
    }
}
