package com.cosmod.launcherglass.xposed

import android.content.res.Resources
import android.graphics.*
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.util.LruCache
import android.view.View
import com.cosmod.launcherglass.ui.EdgeSettings
import com.cosmod.launcherglass.util.*
import com.cosmod.launcherglass.bridge.HookReflection
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Shared wallpaper material for folder plates and photo widgets. */
internal object SurfaceMaterial {
    private data class Key(val width:Int,val height:Int,val radius:Int,val shape:Long,val native:Int)
    private class Shape(val mask:Bitmap)
    // Byte-sized: a 12-entry count limit let a few panel/cluster sizes evict
    // each other, so every drag frame rasterized a new mask, rim and overlay.
    private val shapes=object:LruCache<Key,Shape>(12*1024*1024){
        override fun sizeOf(key:Key,value:Shape)=value.mask.allocationByteCount+64
    }
    // The material cache keys on glyph identity only and surfaces never draw
    // it: one shared pixel replaces a full-size empty bitmap per shape.
    private val emptyGlyph:Bitmap by lazy {Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888)}
    private class Track(var key:Key,var family:Long,var shape:Shape,var builtAt:Long,var refreshAt:Long=0L)
    private val tracks=WeakHashMap<Any,Track>()
    private const val REBUILD_INTERVAL_MS=48L
    var geometryRevision=0L
        private set
    fun invalidateGeometry(){
        geometryRevision++;shapes.evictAll();tracks.clear();warmups.clear()
        widgetRims.evictAll()
        synchronized(widgetRimTracks){widgetRimTracks.clear()}
        FolderPreviewShape.reset()
    }
    /**
     * Translation- and size-independent description of how the OEM built a
     * contour. Hashing absolute path coordinates changed the key whenever a
     * plate moved or its bounds jittered by a pixel.
     */
    fun descriptor(vararg parts:Any?):Long {
        var hash=-3750763034362895579L
        for(part in parts){
            val value=when(part){
                null -> 0L
                is Float -> java.lang.Float.floatToIntBits(part).toLong()
                else -> part.hashCode().toLong()
            }
            hash=(hash xor value)*1099511628211L
        }
        return hash
    }
    private fun normalizedFingerprint(path:Path,bounds:Rect,w:Int,h:Int):Long {
        val sx=w.toFloat()/bounds.width();val sy=h.toFloat()/bounds.height()
        val points=path.approximate(.75f)
        var hash=-3750763034362895579L
        var i=0
        while(i+2<points.size){
            hash=(hash xor ((points[i+1]-bounds.left)*sx).roundToInt().toLong())*1099511628211L
            hash=(hash xor ((points[i+2]-bounds.top)*sy).roundToInt().toLong())*1099511628211L
            i+=3
        }
        return hash
    }
    private fun compatible(old:Track,key:Key,family:Long)=old.family==family && old.key.native==key.native &&
        key.width in old.key.width*4/5..old.key.width*5/4 && key.height in old.key.height*4/5..old.key.height*5/4
    private fun shape(bounds:Rect,radius:Float,path:Path?,native:android.graphics.drawable.Drawable?=null,nativeMask:Bitmap?=null,
                      pathFingerprint:Long?=null,identity:Any?=null,view:View?=null,maxResolution:Int=384):Shape {
        val longest=maxOf(bounds.width(),bounds.height()).coerceAtLeast(1)
        // Keep the cluster mask's aspect ratio and radius without snapping
        // to the 4 px buckets. Exact final clipping is a native vector path;
        // inflating this texture to full size only made cold builds expensive.
        val exact=view?.javaClass?.name=="com.android.launcher3.viewcontainer.GridRecyclerView"
        val scale=minOf(1f,maxResolution.toFloat()/longest)
        val rawW=bounds.width()*scale;val rawH=bounds.height()*scale
        // About 1% quantization absorbs sub-pixel layout and drag jitter; the
        // canvas scale in draw() maps the mask back onto the exact bounds.
        val step=if(exact)1 else (maxOf(rawW,rawH)/96f).roundToInt().coerceIn(1,4)
        val w=((rawW/step).roundToInt()*step).coerceAtLeast(1)
        val h=((rawH/step).roundToInt()*step).coerceAtLeast(1)
        val hasPath=path!=null && !path.isEmpty
        val family=when {
            nativeMask!=null || (!hasPath && native!=null) -> 0L
            pathFingerprint!=null -> pathFingerprint
            hasPath -> 2L
            else -> 1L
        }
        val fingerprint=if(family==2L)normalizedFingerprint(path!!,bounds,w,h)else family
        val key=Key(w,h,if(exact)java.lang.Float.floatToIntBits(radius)else (radius*scale*2f).roundToInt(),fingerprint,
            if(nativeMask!=null)31*System.identityHashCode(nativeMask)+nativeMask.generationId else if(hasPath)0 else System.identityHashCode(native?.constantState ?: native))
        val now=SystemClock.uptimeMillis()
        val track=identity?.let {tracks[it]}
        shapes[key]?.let {cached ->
            if(identity!=null){
                if(track==null)tracks[identity]=Track(key,family,cached,0L)else {track.key=key;track.family=family;track.shape=cached}
            }
            return cached
        }
        if(!exact && track!=null && view!=null && now-track.builtAt<REBUILD_INTERVAL_MS && compatible(track,key,family)){
            // Animated bounds (hover, resize, folder morph): reuse the recent
            // mask for a few frames instead of rasterizing mask, rim and
            // overlay on every frame. One delayed repaint restores the exact
            // contour after the size settles; a cache hit schedules nothing.
            if(track.refreshAt<=now){
                track.refreshAt=track.builtAt+REBUILD_INTERVAL_MS+8L
                view.postInvalidateDelayed((track.refreshAt-now).coerceAtLeast(1L))
            }
            return track.shape
        }
        val built=build(bounds,radius,if(hasPath)path else null,native,nativeMask,w,h)
        shapes.put(key,built)
        if(identity!=null){
            if(track==null)tracks[identity]=Track(key,family,built,now)else {track.key=key;track.family=family;track.shape=built;track.builtAt=now}
        }
        return built
    }
    private fun build(bounds:Rect,radius:Float,path:Path?,native:android.graphics.drawable.Drawable?,nativeMask:Bitmap?,w:Int,h:Int):Shape {
        val mask=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(mask);canvas.scale(w.toFloat()/bounds.width(),h.toFloat()/bounds.height())
        canvas.translate(-bounds.left.toFloat(),-bounds.top.toFloat())
        val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {color=Color.WHITE}
        if(nativeMask!=null){
            // OEM card masks include a one-pixel transparent guard border.
            // Cropping that border matches TitleCardView's bounds-1 placement.
            val bitmap=WallpaperHelper.forCanvas(nativeMask,canvas)
            canvas.drawBitmap(bitmap,Rect(1,1,bitmap.width-1,bitmap.height-1),RectF(bounds),paint)
        }else if(path!=null)canvas.drawPath(path,paint)
        else if(native!=null){
            val old=Rect(native.bounds)
            try {native.bounds=bounds;native.draw(canvas)}finally{native.bounds=old}
            val pixels=IntArray(w*h);mask.getPixels(pixels,0,w,0,0,w,h)
            val peak=pixels.maxOfOrNull {it ushr 24} ?: 0
            if(peak>0)for(i in pixels.indices)pixels[i]=(((pixels[i] ushr 24)*255/peak) shl 24) or 0x00ffffff
            mask.setPixels(pixels,0,w,0,0,w,h)
        }else canvas.drawRoundRect(RectF(bounds),radius,radius,paint)
        return Shape(mask)
    }
    /**
     * [local] overrides the [view]-local footprint of [bounds] when the canvas
     * carries an extra transform (a drag preview drawn by its DragView).
     * [fallback] is the native plate a drag preview draws if no material can.
     */
    fun draw(canvas:Canvas,bounds:Rect,view:View,identity:android.graphics.drawable.Drawable,radius:Float,path:Path?=null,decorate:Boolean=true,alpha:Int=255,style:GlassStyle=GlassStyle.icons(),nativeShape:android.graphics.drawable.Drawable?=null,nativeMask:Bitmap?=null,pathFingerprint:Long?=null,
             local:RectF?=null,fallback:android.graphics.drawable.Drawable?=null,drawContour:Boolean=true,
             folderPreviewSource: View? = null, folderPreviewSpan: Int = 0, repaintTarget: View? = null):Boolean {
        if(bounds.isEmpty)return false
        if(canvas.quickReject(bounds.left.toFloat(),bounds.top.toFloat(),bounds.right.toFloat(),bounds.bottom.toFloat()))return true
        // Even an owner awaiting its first wallpaper needs the ready event.
        // Otherwise its cached native fallback can survive until it is dragged.
        IconGlassHook.registerMaterialView(view)
        // Clear glass (blur off) needs no wallpaper sample at all.
        val clear=IconMaterialRenderer.clearGlass(style)
        val sourceWallpaper=if(clear)null else (when {
            style.widgetBackdrop -> WallpaperHelper.getWidgetWallpaper(view.context)
            style.folder -> WallpaperHelper.getFolderWallpaper(view.context,style.folderBackdrop)
            else -> WallpaperHelper.getBlurredWallpaper(view.context)
        }) ?: return false
        // Native drag preview Picture: leave the footprint empty; the DragView
        // draws this material live (see DragPreviewMaterial).
        if(DragPreviewMaterial.captures(canvas) && DragPreviewMaterial.captureSurface(canvas,view,
                DragPreviewMaterial.Surface(Rect(bounds),radius,path?.let(::Path),decorate,alpha,style,nativeShape,nativeMask,pathFingerprint,identity,fallback,drawContour)))return true
        // The launcher may render a drag shadow to a software Canvas. A GPU
        // wallpaper cannot be sampled there; use the shared software snapshot.
        val throttleTarget = repaintTarget ?: view
        val shape=shape(bounds,radius,path,nativeShape,nativeMask,pathFingerprint,identity,throttleTarget)
        if (folderPreviewSource != null) FolderPreviewShape.report(folderPreviewSource, shape.mask, bounds, folderPreviewSpan)
        // A native destination clip owns the silhouette. Reuse its path for
        // a narrow rim, with no extra inner bevel or rounded lens.
        val contourMask=if(!drawContour && path!=null && !path.isEmpty)
            shape(bounds,radius,path,pathFingerprint=pathFingerprint,identity=null,view=throttleTarget).mask else shape.mask
        val footprint=local ?: RectF(bounds)
        val metrics=view.resources.displayMetrics
        val rimlessStyle=style.withoutEdgeHighlight().let {
            if (it.christmas==null) it else {
                val owner=folderPreviewSource ?: repaintTarget ?: view
                val item=owner.tag
                val itemId=item?.let { tag -> (NativeIconAccess.field(tag,"id") as? Number)?.toLong() }
                val widgetId=(owner as? android.appwidget.AppWidgetHostView)?.appWidgetId
                val identity=widgetId?.takeIf { id -> id>0 } ?: itemId?.takeIf { id -> id>=0 }?.hashCode()
                    ?: (owner.javaClass.name.hashCode()*31 + owner.id)
                it.copy(christmasScale=bounds.width().toFloat()/shape.mask.width,christmasIdentity=identity)
            }
        }
        val plateStyle=if (style.widgetRefraction && style.liquid && style.kyant?.needsBackdrop == true &&
            (nativeMask != null || (path != null && !path.isEmpty)))
            rimlessStyle.copy(cornerField=GlassGeometry.contourField(contourMask)) else rimlessStyle
        fun drawRims(target:Canvas) {
            if (!decorate || style.christmas != null) return
            if (PrefsHelper.legacyGlassEdge) {
                contour(target,bounds,radius,path,nativeMask.takeIf {drawContour || path==null},
                    style,nativeShape,pathFingerprint)
            } else if (style.folder) {
                val snapshot = TransitionCapture.captures(target) || NativeSurfaceLive.drawingFlight
                val edgeView = view.takeUnless { snapshot }
                EdgeLight.draw(
                    target, bounds, contourMask, edgeView, style.liquid,
                    shareRim = !snapshot && !ForeignDraw.isForeign(view),
                    surface = EdgeSettings.SURFACE_FOLDERS,
                    displayEdge = minOf(bounds.width(), bounds.height()).toFloat(),
                    density = metrics.density,
                )
            }
        }
        if(canvas.isHardwareAccelerated && !TransitionCapture.captures(canvas) && NativeSurfaceLive.materialSource==null && !ForeignDraw.isForeign(view))
            ParentBackdrop.record(view,identity,footprint,contourMask,radius,plateStyle,decorate)
        if(!style.colorOnly && (TransitionCapture.captures(canvas) || NativeSurfaceLive.materialSource!=null)){
            val capturedBounds=Rect(bounds)
            val resting=RectF(footprint)
            val world=Matrix()
            HookReflection.callMethod(view,"transformMatrixToGlobal",world);world.mapRect(resting)
            val screenW=metrics.widthPixels;val screenH=metrics.heightPixels
            val plateColor=style.plateColor ?: PrefsHelper.plateColor(SurfaceTone.base())
            if(NativeSurfaceLive.capture(canvas,shape.mask.width,shape.mask.height){target ->
                val retained=if(clear)null else ((when {
                    style.widgetBackdrop -> WallpaperHelper.getWidgetWallpaper()
                    style.folder -> WallpaperHelper.getFolderWallpaper(backdrop=style.folderBackdrop)
                    else -> WallpaperHelper.getBlurredWallpaper()
                })
                    ?.takeUnless {it.isRecycled} ?: sourceWallpaper?.takeUnless {it.isRecycled})
                val image=retained?.let {WallpaperHelper.forCanvas(it,target)}
                val screen=NativeSurfaceLive.sampleBounds(capturedBounds) ?: resting
                val source=image?.let {WallpaperFootprint.source(it,screenW,screenH,screen)}
                val saved=if(alpha<255)target.saveLayerAlpha(RectF(capturedBounds),alpha)else target.save()
                try {
                    if(!drawContour && path!=null)target.clipPath(path)
                    val plateSave=target.save()
                    try {
                        target.translate(capturedBounds.left.toFloat(),capturedBounds.top.toFloat())
                        target.scale(capturedBounds.width().toFloat()/shape.mask.width,capturedBounds.height().toFloat()/shape.mask.height)
                        val rect=Rect(0,0,shape.mask.width,shape.mask.height)
                        IconMaterialRenderer.draw(target,rect,shape.mask,emptyGlyph,plateColor,style.opacity*255/100,!decorate,
                            image,source,null,decorate,plateStyle,contourMask){out,area,blurred ->
                            if(!blurred)clearPlate(out,area,shape.mask,MaterialFinish.liftColor(plateColor,style.finish.shaderBloom),
                                style.opacity*255/100,decorate && style.christmas==null)
                        }
                    }finally{target.restoreToCount(plateSave)}
                    drawRims(target)
                }finally{target.restoreToCount(saved)}
            })return true
        }
        val wallpaper=if(sourceWallpaper==null)null else try {WallpaperHelper.forCanvas(sourceWallpaper,canvas)}catch(_:Exception){return false}
        if(wallpaper!=null && !canvas.isHardwareAccelerated && wallpaper.config==Bitmap.Config.HARDWARE)return false
        val source=if(wallpaper==null)null else {
            val world=Matrix()
            try {WallpaperSampleCoordinates.world(view,world)}catch(_:Throwable){return false}
            val screen=RectF(footprint);world.mapRect(screen)
            WallpaperFootprint.source(wallpaper,metrics.widthPixels,metrics.heightPixels,screen)
        }
        val plateColor=style.plateColor ?: PrefsHelper.plateColor(SurfaceTone.base())
        val save=if(alpha<255)canvas.saveLayerAlpha(RectF(bounds),alpha)else canvas.save()
        try {
            val plateSave=canvas.save()
            try {
                canvas.translate(bounds.left.toFloat(),bounds.top.toFloat())
                canvas.scale(bounds.width().toFloat()/shape.mask.width,bounds.height().toFloat()/shape.mask.height)
                val local=Rect(0,0,shape.mask.width,shape.mask.height)
                IconMaterialRenderer.draw(canvas,local,shape.mask,emptyGlyph,plateColor,
                    style.opacity*255/100,!decorate,wallpaper,source,
                    IconMaterialRenderer.Binding(view,identity,RectF(footprint),metrics.widthPixels,metrics.heightPixels,alpha=alpha,
                        foreign=ForeignDraw.isForeign(view) || TransitionCapture.renderingSnapshot),decorate,plateStyle,contourMask) {target,rect,blurred ->
                    if(!blurred)clearPlate(target,rect,shape.mask,MaterialFinish.liftColor(plateColor,style.finish.shaderBloom),
                        style.opacity*255/100,decorate && style.christmas==null)
                }
            }finally{canvas.restoreToCount(plateSave)}
            drawRims(canvas)
        }finally{canvas.restoreToCount(save)}
        return true
    }
    /** Clear-glass plate: the tint and the volume of the material, without a wallpaper sample. */
    fun clearPlate(target:Canvas,rect:Rect,mask:Bitmap,color:Int,tintAlpha:Int,volume:Boolean){
        val save=target.saveLayer(RectF(rect),null)
        try {
            val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            // The mask defines the layer's coverage; a zero tint keeps it invisible.
            paint.colorFilter=PorterDuffColorFilter((tintAlpha.coerceIn(0,255) shl 24) or (color and 0xffffff),PorterDuff.Mode.SRC_IN)
            target.drawBitmap(WallpaperHelper.forCanvas(mask,target),null,rect,paint)
            if(volume && PrefsHelper.gradientOpacity>0){
                paint.colorFilter=null
                // The volume must be confined to the plate even with a fully clear tint.
                paint.shader=ComposeShader(GlassVolume.shader(rect.height().toFloat(),PrefsHelper.gradientOpacity),
                    BitmapShader(WallpaperHelper.forCanvas(mask,target),Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(Matrix().apply {setRectToRect(RectF(0f,0f,mask.width.toFloat(),mask.height.toFloat()),RectF(rect),Matrix.ScaleToFit.FILL)})
                    },PorterDuff.Mode.DST_IN)
                target.drawRect(rect,paint)
            }
        }finally{target.restoreToCount(save)}
    }
    private fun highlight(style:GlassStyle):Int = when {
        !style.liquid || style.colorOnly -> 0
        style.folder -> style.kyant?.highlight ?: 0
        PrefsHelper.iconPalette.autoLook>=0 -> PrefsHelper.kyant.highlight
        else -> style.kyant?.highlight ?: 0
    }
    private fun stroke()=if(PrefsHelper.iconStroke)PrefsHelper.strokeOpacity else 0
    private val rimWorker=java.util.concurrent.Executors.newSingleThreadExecutor { work ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            work.run()
        },"CherryPickRims").apply {isDaemon=true}
    }
    private data class RimWarmup(val mask:Bitmap,val stroke:Int,val highlight:Int)
    private val warmups=WeakHashMap<View,RimWarmup>()
    fun preparePanelContour(view:View,bounds:Rect,radius:Float,path:Path?,nativeMask:Bitmap?,
        nativeShape:android.graphics.drawable.Drawable?,pathFingerprint:Long?,style:GlassStyle) {
        if(!PrefsHelper.optimizeFolderRendering || bounds.isEmpty || Looper.myLooper()!=Looper.getMainLooper())return
        val stroke=stroke()
        val highlight=highlight(style)
        if(stroke<=0 && highlight<=0)return
        val mask=shape(bounds,radius,path,native=nativeShape,nativeMask=nativeMask,
            pathFingerprint=pathFingerprint,maxResolution=768).mask
        val warmup=RimWarmup(mask,stroke,highlight)
        if(warmups[view]==warmup)return
        warmups[view]=warmup
        rimWorker.execute {
            try {
                if(stroke>0)GlassGeometry.rim(mask,opacity=stroke)
                if(highlight>0)GlassGeometry.rim(mask,edgeOnly=true,opacity=highlight,optical=true)
            }catch(t:Throwable){
                GlassLogger.animationLimited("FolderMaterial","contour-warmup"){ "Contour warmup failed: ${t.message}" }
            }
        }
    }
    fun contour(canvas:Canvas,bounds:Rect,radius:Float,path:Path?,nativeMask:Bitmap?,style:GlassStyle,
        nativeShape:android.graphics.drawable.Drawable?=null,pathFingerprint:Long?=null,alpha:Float=1f) {
        if(!PrefsHelper.legacyGlassEdge || style.christmas!=null || bounds.isEmpty || alpha<=0f || (stroke()<=0 && highlight(style)<=0))return
        // Keep the wallpaper sample small. Only the cached rim uses the
        // physical plate resolution, so the edge stays sharp independently.
        val mask=shape(bounds,radius,path,native=nativeShape,nativeMask=nativeMask,
            pathFingerprint=pathFingerprint,maxResolution=768).mask
        drawRims(canvas,bounds,mask,style,alpha)
    }
    fun drawRims(canvas:Canvas,bounds:Rect,mask:Bitmap,style:GlassStyle,alpha:Float=1f) {
        if(!PrefsHelper.legacyGlassEdge || style.christmas!=null)return
        val stroke=stroke()
        val highlight=highlight(style)
        if(stroke<=0 && highlight<=0)return
        val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {this.alpha=(alpha*255).roundToInt()}
        if(stroke>0)canvas.drawBitmap(GlassGeometry.rim(mask,opacity=stroke),null,bounds,paint)
        if(highlight>0)canvas.drawBitmap(GlassGeometry.rim(mask,edgeOnly=true,opacity=highlight,optical=true),null,bounds,paint)
    }
    fun edge(
        canvas: Canvas, bounds: Rect, radius: Float, path: Path?, nativeMask: Bitmap?,
        view: View?, alpha: Float, liquid: Boolean,
    ) {
        if (PrefsHelper.legacyGlassEdge || bounds.isEmpty || alpha <= 0f) return
        val mask = shape(bounds, radius, path, nativeMask = nativeMask, maxResolution = 512).mask
        val density = view?.resources?.displayMetrics?.density ?: Resources.getSystem().displayMetrics.density
        val save = if (alpha < 0.999f) canvas.saveLayerAlpha(RectF(bounds), (alpha * 255f).roundToInt().coerceIn(0, 255)) else -1
        try {
            EdgeLight.draw(
                canvas, bounds, mask, view, liquid,
                surface = EdgeSettings.SURFACE_WIDGETS,
                displayEdge = minOf(bounds.width(), bounds.height()).toFloat(),
                density = density,
            )
        } finally {
            if (save >= 0) canvas.restoreToCount(save)
        }
    }

    private data class WidgetRimKey(
        val w: Int,
        val h: Int,
        val radiusBits: Int,
        val fingerprint: Long,
        val nativeKey: Int,
        val opacity: Int,
    )

    private class WidgetRimTrack(
        var lastBitmap: Bitmap? = null,
        var pendingKey: WidgetRimKey? = null,
        var lastScheduledAt: Long = 0L,
        var debounceTask: Runnable? = null,
    )

    private val widgetRims = object : LruCache<WidgetRimKey, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: WidgetRimKey, value: Bitmap) = value.allocationByteCount + 64
    }
    private val widgetRimTracks = WeakHashMap<Any, WidgetRimTrack>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val contourPaint = ThreadLocal.withInitial { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }

    fun contour(
        canvas: Canvas, bounds: Rect, radius: Float, path: Path? = null, nativeMask: Bitmap? = null, opacity: Int,
        pathFingerprint: Long? = null, identity: Any? = null, view: View? = null,
    ) {
        if (opacity <= 0 || bounds.isEmpty) return
        val clampedOpacity = opacity.coerceIn(0, 100)
        val longest = maxOf(bounds.width(), bounds.height()).coerceAtLeast(1)
        val scale = minOf(1f, 1440f / longest)
        val w = (bounds.width() * scale).roundToInt().coerceAtLeast(1)
        val h = (bounds.height() * scale).roundToInt().coerceAtLeast(1)
        val hasPath = path != null && !path.isEmpty
        val effectiveMask = if (hasPath) null else nativeMask?.takeUnless { it.isRecycled }
        val family = when {
            effectiveMask != null -> 0L
            pathFingerprint != null -> pathFingerprint
            hasPath -> 2L
            else -> 1L
        }
        val fingerprint = if (family == 2L) normalizedFingerprint(path!!, bounds, w, h) else family
        val nativeKey = if (effectiveMask != null) {
            31 * System.identityHashCode(effectiveMask) + effectiveMask.generationId
        } else 0
        val key = WidgetRimKey(w, h, java.lang.Float.floatToIntBits(radius), fingerprint, nativeKey, clampedOpacity)
        val paint = contourPaint.get()!!

        widgetRims.get(key)?.let { cached ->
            if (identity != null) {
                synchronized(widgetRimTracks) {
                    val track = widgetRimTracks.getOrPut(identity) { WidgetRimTrack() }
                    track.lastBitmap = cached
                    track.pendingKey = null
                    track.debounceTask?.let(mainHandler::removeCallbacks)
                    track.debounceTask = null
                }
            }
            canvas.drawBitmap(cached, null, bounds, paint)
            return
        }

        val previous = identity?.let {
            synchronized(widgetRimTracks) { widgetRimTracks[it]?.lastBitmap?.takeUnless(Bitmap::isRecycled) }
        }
        if (previous != null) {
            canvas.drawBitmap(previous, null, bounds, paint)
        } else {
            val fastMask = shape(
                bounds, radius, path, nativeMask = effectiveMask,
                pathFingerprint = pathFingerprint, identity = identity, view = view, maxResolution = 256,
            ).mask
            canvas.drawBitmap(GlassGeometry.rim(fastMask, opacity = clampedOpacity), null, bounds, paint)
        }

        val track = identity?.let {
            synchronized(widgetRimTracks) { widgetRimTracks.getOrPut(it) { WidgetRimTrack() } }
        }
        val shouldSchedule = synchronized(widgetRimTracks) {
            if (track != null && track.pendingKey == key) false
            else {
                track?.debounceTask?.let(mainHandler::removeCallbacks)
                track?.debounceTask = null
                track?.pendingKey = key
                true
            }
        }
        if (!shouldSchedule) return

        val boundsCopy = Rect(bounds)
        val pathCopy = if (hasPath) Path(path) else null
        val maskCopy = if (!hasPath && effectiveMask != null) {
            runCatching {
                if (effectiveMask.config == Bitmap.Config.HARDWARE) effectiveMask.copy(Bitmap.Config.ARGB_8888, false)
                else Bitmap.createBitmap(effectiveMask)
            }.getOrNull()
        } else null
        val weakView = view?.let(::WeakReference)

        fun submitBake() {
            rimWorker.execute {
                try {
                    if (widgetRims.get(key) != null) return@execute
                    val baked = bakeWidgetRim(boundsCopy, radius, pathCopy, maskCopy, w, h, clampedOpacity)
                    val finalBitmap = synchronized(widgetRims) {
                        widgetRims.get(key)?.also { baked.recycle() } ?: baked.also { widgetRims.put(key, it) }
                    }
                    if (track != null) {
                        synchronized(widgetRimTracks) {
                            if (track.pendingKey == key) {
                                track.lastBitmap = finalBitmap
                                track.pendingKey = null
                            }
                        }
                    }
                    weakView?.get()?.let { target ->
                        if (target.isAttachedToWindow) target.postInvalidate()
                    }
                } catch (t: Throwable) {
                    if (track != null) {
                        synchronized(widgetRimTracks) {
                            if (track.pendingKey == key) track.pendingKey = null
                        }
                    }
                    GlassLogger.animationLimited("PhotoWidget", "widget-contour-bake") {
                        "Widget contour bake failed: ${t.message}"
                    }
                } finally {
                    if (maskCopy != null && !maskCopy.isRecycled) maskCopy.recycle()
                }
            }
        }

        val now = SystemClock.uptimeMillis()
        val debounce = synchronized(widgetRimTracks) {
            val recent = track != null && track.lastScheduledAt > 0L && now - track.lastScheduledAt < 90L
            if (!recent) {
                track?.lastScheduledAt = now
                false
            } else {
                val task = Runnable {
                    synchronized(widgetRimTracks) {
                        if (track?.pendingKey != key) return@Runnable
                        track.debounceTask = null
                        track.lastScheduledAt = SystemClock.uptimeMillis()
                    }
                    submitBake()
                }
                track!!.debounceTask = task
                mainHandler.postDelayed(task, 90L)
                true
            }
        }
        if (!debounce) submitBake()
    }

    private fun bakeWidgetRim(
        bounds: Rect,
        radius: Float,
        path: Path?,
        nativeMask: Bitmap?,
        w: Int,
        h: Int,
        opacity: Int,
    ): Bitmap {
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val alpha = ByteArray(w * h)
        try {
            val canvas = Canvas(mask)
            canvas.scale(w.toFloat() / bounds.width(), h.toFloat() / bounds.height())
            canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
            when {
                nativeMask != null && !nativeMask.isRecycled && nativeMask.width > 2 && nativeMask.height > 2 ->
                    canvas.drawBitmap(nativeMask, Rect(1, 1, nativeMask.width - 1, nativeMask.height - 1), RectF(bounds), paint)
                path != null -> canvas.drawPath(path, paint)
                else -> canvas.drawRoundRect(RectF(bounds), radius, radius, paint)
            }
            val maskPixels = IntArray(w * h)
            mask.getPixels(maskPixels, 0, w, 0, 0, w, h)
            for (i in maskPixels.indices) alpha[i] = (maskPixels[i] ushr 24).toByte()
        } finally {
            mask.recycle()
        }

        val depth = EuclideanDistance.subpixelDepth(alpha, w, h)

        val pixels = IntArray(w * h)
        val edge = min(w, h).toFloat()
        val strength = opacity * .016f
        val ringScale = max(.7f, edge * .010f)
        val bevelScale = max(1f, edge * .085f)
        val steps = (edge * 4f + 16f).toInt()
        val ringTable = FloatArray(steps) { exp(-(it / 8f) / ringScale) }
        val bevelTable = FloatArray(steps) { exp(-(it / 8f) / bevelScale) }
        val halfW = w * .5f
        val halfH = h * .5f
        for (y in 0 until h) {
            val row = y * w
            val cy = (y + .5f - halfH) / halfH
            for (x in 0 until w) {
                val i = row + x
                val coverage = (alpha[i].toInt() and 255) / 255f
                if (coverage == 0f) continue
                val cx = (x + .5f - halfW) / halfW
                val d = max(depth[i] - .5f, 0f)
                val index = (d * 8f).toInt()
                val ring = if (index < steps) ringTable[index] else exp(-d / ringScale)
                val bevel = if (index < steps) bevelTable[index] else exp(-d / bevelScale)
                val diagonalCoord = .5f + .5f * (cx * .65f + cy * .76f) / 1.41f
                val fade = ((diagonalCoord - .12f) / .76f).coerceIn(0f, 1f)
                val shade = fade * fade * (3f - 2f * fade)
                val white = ((ring * (.32f - .285f * shade) + bevel * .018f * (1f - shade)) * strength * coverage).coerceIn(0f, .95f)
                val dark = (ring * (.01f + .14f * shade) * strength * coverage).coerceIn(0f, .8f)
                val outAlpha = white + dark * (1f - white)
                if (outAlpha < .002f) continue
                val c = (white / outAlpha * 255).roundToInt().coerceIn(0, 255)
                pixels[i] = Color.argb((outAlpha * 255).roundToInt(), c, c, c)
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}
