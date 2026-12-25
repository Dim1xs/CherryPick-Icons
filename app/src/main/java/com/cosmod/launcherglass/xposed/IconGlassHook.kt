package com.cosmod.launcherglass.xposed

import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import com.cosmod.launcherglass.util.*
import com.cosmod.launcherglass.bridge.*
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Material-only integration. Native launcher owns visibility, timing and transforms. */
object IconGlassHook {
    @Volatile var appContext:Context?=null
    private val recording=ThreadLocal<Boolean>()
    internal fun isRecordingNative()=recording.get()==true
    private val drawingView=ThreadLocal<View?>()
    private val folderPreviewOwner=ThreadLocal<View?>()
    private val loadingView=ThreadLocal<View?>()
    private val previewTransform=ThreadLocal<Matrix?>()
    private val previewCanvas=ThreadLocal<Canvas?>()
    private val folderPreview=ThreadLocal<Boolean>()
    private val previewPage=ThreadLocal<PreviewPagePose>()
    internal fun previewCaptureMatrix(canvas:Canvas):Matrix? =
        if(folderPreview.get()==true)PreviewCoordinates.matrix(canvas,previewCanvas.get(),previewTransform.get())else null
    private val previewSizeLogs=HashSet<String>()
    private val previewPages=WeakHashMap<Drawable,PreviewPagePose>()
    private val returnedPreviewOwners=WeakHashMap<View,Boolean>()
    private val logoPackages=java.util.Collections.synchronizedMap(WeakHashMap<Drawable,String>())
    private fun rememberLogoPackage(drawable:Drawable,item:Any?){
        val name=item?.let(SpecialIconSupport::appPackage).orEmpty()
        if(name.isNotEmpty())logoPackages[drawable]=name
    }
    internal fun logoPlacement(drawable:Drawable,owner:View?=null):com.cosmod.launcherglass.util.IconLogoOverrides.Placement? {
        val overrides=PrefsHelper.iconLogoOverrides
        if(overrides.isEmpty())return null
        val view=owner ?: host(drawable)
        val name=if(folderPreview.get()==true)logoPackages[drawable]
            else view?.tag?.let(SpecialIconSupport::appPackage)?.takeIf {it.isNotEmpty()}
        return (name ?: logoPackages[drawable] ?: SpecialIconSupport.packageOf(drawable))?.let(overrides::get)
    }
    private fun bindPreviewItem(params:Any,owner:View?,depth:Int=0){
        if(depth>3)return
        val item=NativeIconAccess.field(params,"item")
        val drawable=NativeIconAccess.field(params,"drawable") as? Drawable
        val container=drawable!=null && SpecialIconSupport.isContainer(drawable)
        if(container){
            bindPreviewContainer(drawable!!,owner,depth+1)
        }
        if(!container && item!=null && drawable!=null)rememberLogoPackage(drawable,item)
        if(!container && item!=null && drawable!=null && SpecialIconSupport.bind(drawable,item,{recording.get()==true}) {icon,canvas -> drawMaterial(icon,canvas,icon.bounds)}){
            if(owner!=null){hosts[drawable]=WeakReference(owner);registerLiveView(owner)}
        }
        val nested=NativeIconAccess.call(params,"getCurrentStackedParams") as? Iterable<*>
        nested?.forEach {if(it!=null)bindPreviewItem(it,owner,depth+1)}
    }
    private fun bindPreviewContainer(drawable:Drawable,owner:View?,depth:Int=0) {
        if(depth>4)return
        (NativeIconAccess.field(drawable,"mItemParamsList") as? Iterable<*>)?.forEach {if(it!=null)bindPreviewItem(it,owner,depth+1)}
        for(name in listOf("mPreviewItemsPram","mLastPreviewItemsPram")) {
            NativeIconAccess.field(drawable,name)?.let {bindPreviewItem(it,owner,depth+1)}
        }
    }
    private data class FloatingMaterial(val source:Drawable,val native:Drawable,val palette:IconPalette,val revision:Long,val material:Drawable)
    private val floatingMaterials=WeakHashMap<View,FloatingMaterial>()
    private val hosts=WeakHashMap<Drawable,WeakReference<View>>()
    private val liveViews=WeakHashMap<View,Boolean>()
    private var liveSnapshot=emptyList<WeakReference<View>>()
    private var liveSnapshotDirty=true
    private fun registeredViews():List<WeakReference<View>> {
        if(liveSnapshotDirty){liveSnapshot=liveViews.keys.weakSnapshot().map(::WeakReference);liveSnapshotDirty=false}
        return liveSnapshot
    }
    private val liveRoots=WeakHashMap<View,ViewTreeObserver.OnPreDrawListener>()
    // Passive counters only: never create a timer or a frame for diagnostics.
    private var idleSince=0L
    private var lastRecoverMs=0L
    private var idlePreDraws=0
    private var idleInvalidations=0
    private var idleRestorations=0
    private var idleFrameRequests=0
    private var idleDeferredSamples=0
    private data class FolderSweep(val wallpaper:Long,val revision:Long,val at:Long)
    private val folderSweeps=WeakHashMap<View,FolderSweep>()

    private fun allowSampleSweep(root:View,now:Long):Boolean {
        if(!PrefsHelper.optimizeFolderRendering || !FolderMaterialMotion.isSettled(root) ||
            LiveBlurEngine.hasRecentMotion || LiveBlurEngine.isEditing || LiveBlurEngine.isWorkspaceScrolling){
            folderSweeps.remove(root)
            return true
        }
        val wallpaper=WallpaperHelper.stamp()
        val previous=folderSweeps[root]
        if(previous!=null && previous.wallpaper==wallpaper && previous.revision==revision && now-previous.at<100L)return false
        folderSweeps[root]=FolderSweep(wallpaper,revision,now)
        return true
    }
    internal fun noteDeferredSampleFrame(){if(!LiveBlurEngine.isMoving)idleDeferredSamples++}
    private fun reportIdleFrame(recovered:Int) {
        if(LiveBlurEngine.isMoving || !LiveBlurEngine.isResumed){
            idleSince=0L;idlePreDraws=0;idleInvalidations=0;idleRestorations=0
            idleFrameRequests=0;idleDeferredSamples=0
            return
        }
        val now=android.os.SystemClock.uptimeMillis()
        if(idleSince==0L)idleSince=now
        idlePreDraws++
        idleRestorations+=recovered
        if(now-idleSince>=10_000L){
            GlassLogger.i("IdleFrames","${now-idleSince}ms preDraw=$idlePreDraws moduleInvalidations=$idleInvalidations restored=$idleRestorations wallpaperRequests=$idleFrameRequests deferredSamples=$idleDeferredSamples")
            idleSince=now;idlePreDraws=0;idleInvalidations=0;idleRestorations=0;idleFrameRequests=0;idleDeferredSamples=0
        }
    }
    private fun registerLiveView(view:View){
        if(Looper.myLooper()!=Looper.getMainLooper()){view.post {registerLiveView(view)};return}
        if(liveViews.put(view,true)==null)liveSnapshotDirty=true
        val root=view.rootView
        if(!root.isAttachedToWindow)return
        if(liveRoots.containsKey(root))return
        val weak=WeakReference(root)
        val listener=ViewTreeObserver.OnPreDrawListener {
            val current=weak.get()
            var recovered=0
            if(current!=null && PrefsHelper.enabled && PrefsHelper.backdropEnabled) {
                ParentBackdrop.beginFrame()
                IconMaterialRenderer.beginFrame()
                // OEM trim/snapshot teardown also discards nested nodes in
                // static mode, sometimes before the resume callback arrives.
                // Restore those lists without changing the crop or FPS clock.
                // The scan walks every registered icon, so it cannot run at the
                // display refresh rate. Motion needs a fast cadence, a settled
                // screen only a periodic sweep.
                val nowMs=android.os.SystemClock.uptimeMillis()
                val interval=if(LiveBlurEngine.hasRecentMotion)120L else 500L
                if(nowMs-lastRecoverMs>=interval){lastRecoverMs=nowMs;recovered=recoverDiscardedIcons(current)}
                // Lifted backdrops follow this frame's final DragView transform.
                LiftedBackdrop.prepare()
                IconMaterialRenderer.updateLifted(current)
            }
            if(current!=null && PrefsHelper.enabled && PrefsHelper.backdropEnabled &&
                PrefsHelper.blurMode==com.cosmod.launcherglass.ui.SettingsProvider.BLUR_MODE_LIVE &&
                current.isShown && (!LiveBlurEngine.isAppLaunchInProgress || NativeSurfaceLive.active) &&
                (!NativeSurfaceLive.hasStaticFlight || LiveBlurEngine.isWorkspaceScrolling || LiveBlurEngine.isEditing) &&
                allowSampleSweep(current,android.os.SystemClock.uptimeMillis())) {
                // Animation/scroll transforms are final now; sample the same
                // position that this frame will present, not the previous tick.
                android.os.Trace.beginSection("CherryPick.sampleBeforeDraw")
                try {invalidateActiveIcons(onlyChangedDrawerSamples=true,beforeDraw=current,
                    correctWorkspacePose=LiveBlurEngine.finalWorkspaceFrame(current))}finally{
                    android.os.Trace.endSection()
                    LiveBlurEngine.onWorkspaceFrameSampled(current)
                }
            }
            if(current!=null && PrefsHelper.enabled && PrefsHelper.backdropEnabled)reportIdleFrame(recovered)
            true
        }
        liveRoots[root]=listener;root.viewTreeObserver.addOnPreDrawListener(listener)
    }
    internal fun registerMaterialView(view:View){registerLiveView(view)}
    internal fun onModuleDisabled(){
        for((root,listener) in liveRoots.strongSnapshot()){
            if(root.viewTreeObserver.isAlive)root.viewTreeObserver.removeOnPreDrawListener(listener)
            root.invalidate()
        }
        liveRoots.clear()
        folderSweeps.clear()
        for(reference in registeredViews())reference.get()?.invalidate()
        liveViews.clear();liveSnapshot=emptyList();liveSnapshotDirty=true
        ForeignDraw.reset()
        IconMaterialRenderer.clear();ParentBackdrop.clear();DynamicIconForeground.clear()
    }
    internal fun recoverDiscardedIcons(root:View):Int {
        var recovered=0
        val visible=Rect()
        for(reference in registeredViews()){
            val view=reference.get() ?: continue
            if(!IconMaterialRenderer.needsRecording(view))continue
            if(view.rootView!==root || !view.isAttachedToWindow || !view.isShown)continue
            // Recover as soon as a page becomes visible, including static mode.
            // A discarded sample on a hidden page is not a reason to redraw it.
            if(!view.getGlobalVisibleRect(visible))continue
            if(IconMaterialRenderer.restoreDiscardedSamples(view)){view.invalidate();recovered++}
        }
        return recovered
    }
    fun requestLiveFrame(){
        if(!LiveBlurEngine.isMoving)idleFrameRequests++
        if(Looper.myLooper()==Looper.getMainLooper())folderSweeps.clear()
        liveRoots.keys.weakSnapshot().filter {it.isAttachedToWindow && it.isShown}.forEach {it.postInvalidateOnAnimation()}
    }
    internal fun allowDeferredSample(root:View){folderSweeps.remove(root)}
    private val anchors=WeakHashMap<Bitmap,Anchor>()
    private val viewAnchors=WeakHashMap<View,Anchor>()
    private val nativeDrawables=WeakHashMap<Drawable,Boolean>()
    private val rawFrames=WeakHashMap<Drawable,RawFrame>()
    private data class PreviewStamp(val revision:Long,val wallpaper:Bitmap?,val x:Int,val y:Int)
    private val previews=WeakHashMap<Drawable,PreviewStamp>()
    private val previewNext=WeakHashMap<Drawable,Long>()
    private var revision=0L
    private var transitionDrawLogs=0
    private var scrollDrawLogs=0
    private val preparationFailures=HashSet<String>()
    private data class Anchor(val x:Float,val y:Float,val screenW:Int,val screenH:Int,val folder:Boolean,val drawer:Boolean,val iconW:Float,val iconH:Float)
    private data class RawFrame(val bitmap:Bitmap,val tick:Long,val generation:Int,val width:Int,val height:Int)
    private fun hook(action:(HookCallback.MethodHookParam)->Unit)=object:HookCallback(){
        override fun beforeHookedMethod(param:MethodHookParam){
            CompatTrace.event("hookEntry:"+(param.method?.name ?: "?")+":"+(param.thisObject?.javaClass?.simpleName ?: "?"))
            if(PrefsHelper.enabled && recording.get()!=true)try {action(param)}
            catch(t:Throwable){if(preparationFailures.add(t.javaClass.name+":"+t.message))GlassLogger.e("MaterialEngine","Material preparation failed",t)}
        }
    }
    private fun host(drawable:Drawable):View? {
        (drawingView.get() ?: loadingView.get())?.let {hosts[drawable]=WeakReference(it);registerLiveView(it);return it}
        var callback=drawable.callback
        repeat(8){
            if(callback is View){
                val view=callback as View
                hosts[drawable]=WeakReference(view);registerLiveView(view)
                return view
            }
            callback=(callback as? Drawable)?.callback
        }
        return hosts[drawable]?.get()?.takeIf {it.isAttachedToWindow}
    }
    private fun drawerHost(name:String)=name.contains("allapps.") || name.contains("AllApps")
    private fun isDrawer(view:View?):Boolean {
        var current=view
        repeat(16) {
            val node=current ?: return false
            if(drawerHost(node.javaClass.name))return true
            current=node.parent as? View
        }
        return false
    }
    internal fun mayStyle(drawable:Drawable,owner:View?=null)=FeaturePolicy.icons &&
        (FeaturePolicy.drawerStyling || !isDrawer(owner ?: host(drawable)))
    internal fun displayedIconBounds(view:View):Rect? = try {
        Rect().also {HookReflection.callMethod(view,"getIconBounds",it)}.takeUnless {it.isEmpty}
    }catch(_:Throwable){null}
    private fun anchor(view:View,bounds:Rect):Anchor {
        val previous=viewAnchors[view]
        var transformNode:View?=view
        var scaled=false
        repeat(16){
            val current=transformNode ?: return@repeat
            if(kotlin.math.abs(current.scaleX-1f)>.002f || kotlin.math.abs(current.scaleY-1f)>.002f)scaled=true
            transformNode=current.parent as? View
        }
        val transition=LiveBlurEngine.isAppLaunchInProgress || !LiveBlurEngine.isResumed
        // Freeze only the native surface's own footprint. Ordinary workspace
        // draws must sample their CURRENT position during page transforms.
        if(NativeSurfaceLive.materialSource===view && previous!=null)return previous
        val original=try {HookReflection.callMethod(view,"getIcon") as? Drawable}catch(_:Throwable){null}
        val originalBitmap=try {original?.let {HookReflection.getObjectField(it,"mBitmap") as? Bitmap}}catch(_:Throwable){null}
        val displayed=displayedIconBounds(view)
        val expected=displayed?.width() ?: originalBitmap?.width ?: original?.intrinsicWidth?.takeIf {it>0} ?: bounds.width()
        val iconWidth=expected.coerceAtMost((view.width-view.paddingLeft-view.paddingRight).coerceAtLeast(1))
        val iconHeight=displayed?.height() ?: (originalBitmap?.height ?: expected).coerceAtMost(iconWidth)
        val location=IntArray(2);view.getLocationOnScreen(location)
        var folder=false;var drawer=false;var node:View?=view
        repeat(16){
            val current=node ?: return@repeat
            val name=current.javaClass.name
            if(name.contains("folder.") || name.contains("FolderIcon"))folder=true
            if(drawerHost(name))drawer=true
            node=current.parent as? View
        }
        val metrics=view.resources.displayMetrics
        return Anchor((location[0]+(displayed?.left ?: ((view.width-iconWidth)/2).coerceAtLeast(0))).toFloat(),
            (location[1]+(displayed?.top ?: view.paddingTop)).toFloat(),metrics.widthPixels,metrics.heightPixels,folder,drawer,iconWidth.toFloat(),iconHeight.toFloat())
            .also {if(!transition && !scaled)viewAnchors[view]=it}
    }
    fun invalidateFolderPreviews(){revision++}
    internal fun reRecordPreparedFolderPreview(view:View) {
        if(view.javaClass.simpleName.contains("FolderIcon"))returnedPreviewOwners[view]=true
    }
    fun invalidateShaders(){IconMaterialRenderer.clear();ParentBackdrop.clear();GlyphMaterialRenderer.clear();revision++}
    private data class RepaintStamp(val x:Int,val y:Int,val w:Int,val h:Int,val scroll:Int,val wallpaper:Bitmap?,val revision:Long)
    private val repaintStamps=WeakHashMap<View,RepaintStamp>()
    internal fun onNativeIconReturned(view:View?,fadeFromStatic:Boolean,backdrop:NativeSurfaceLive.StaticBackdrop?) {
        if(view==null)return
        val refresh=Runnable {
            repaintStamps.remove(view)
            fun prepare(child:View) {
                val needsRecording=IconMaterialRenderer.prepareReturn(child,fadeFromStatic,if(child===view)backdrop else null)
                // Final transforms are available in pre-draw. Do not build
                // the effects here and then repeat that work in the same frame.
                if(needsRecording)child.invalidate()
            }
            if(view.javaClass.name.let {it.contains("GridRecyclerView") || it.contains("ShortcutContainer")}){
                fun repair(child:View,depth:Int){
                    prepare(child)
                    if(depth<8 && child is android.view.ViewGroup)for(i in 0 until child.childCount)repair(child.getChildAt(i),depth+1)
                }
                repair(view,0)
            }else prepare(view)
            var ancestor=view.parent as? View
            repeat(12) {
                val parent=ancestor ?: return@repeat
                if(parent.javaClass.name.contains("FolderIcon")){
                    returnedPreviewOwners[parent]=true
                    prepare(parent);parent.invalidate()
                }
                ancestor=parent.parent as? View
            }
            // Repair other visible owners once, with the final transforms in
            // pre-draw, rather than traversing/rebuilding every icon here too.
            requestLiveFrame()
        }
        if(Looper.myLooper()==Looper.getMainLooper())refresh.run()else view.post(refresh)
    }
    fun invalidateActiveIcons(onlyChangedDrawerSamples:Boolean=false,beforeDraw:View?=null,
        workspace:View?=null,correctWorkspacePose:Boolean=false){
        if(!PrefsHelper.enabled)return
        val appearance=AutoMenuBridge.transition?.takeIf {Looper.myLooper()==Looper.getMainLooper() && it.preparing}
        if(appearance!=null && (!appearance.collecting || onlyChangedDrawerSamples))return
        // Icon config resets may clear drawable associations while native
        // RenderNodes keep their display lists. Keep view registration separate
        // so the next live tick can force those lists to be recorded again.
        val wallpaper=if(PrefsHelper.iconBackdropEnabled)WallpaperHelper.getBlurredWallpaper(appContext)else null
        val location=IntArray(2)
        val visible=Rect()
        val world=Matrix()
        val full=RectF()
        val scroll=(LiveBlurEngine.wallpaperScrollRatio*10000).toInt()
        val moving=LiveBlurEngine.canBoostWorkspaceSamples
        val roots=LinkedHashSet<View>()
        for(reference in registeredViews()){
            val view=reference.get() ?: continue
            if(beforeDraw!=null && view.rootView!==beforeDraw)continue
            if(onlyChangedDrawerSamples && !FeaturePolicy.drawerStyling && isDrawer(view))continue
            if(workspace!=null && !IconMaterialRenderer.isWorkspaceSample(view,null,workspace))continue
            if(NativeSurfaceLive.ownsSource(view) || !view.isAttachedToWindow || !view.isShown)continue
            world.reset()
            try {HookReflection.callMethod(view,"transformMatrixToGlobal",world)}catch(_:Throwable){continue}
            full.set(0f,0f,view.width.toFloat(),view.height.toFloat());world.mapRect(full)
            val metrics=view.resources.displayMetrics
            // The override permits sampling a partially visible icon; it must
            // not invalidate the entire adjacent page on every unlock/launch
            // frame or bypass retained samplers and their material FPS clocks.
            val movingWorkspace=moving && (workspace!=null || IconMaterialRenderer.isWorkspaceSample(view,null))
            if(!LiveSamplePolicy.refresh(full.left,full.top,full.right,full.bottom,
                    metrics.widthPixels,metrics.heightPixels,view.javaClass.name.contains("BubbleTextView"),
                    !onlyChangedDrawerSamples || PrefsHelper.disableEdgeOptimization || movingWorkspace))continue
            if(onlyChangedDrawerSamples && IconMaterialRenderer.hasBindings(view)){
                if(IconMaterialRenderer.updateSamplers(view,wallpaper,world,
                        correctWorkspacePose=correctWorkspacePose && movingWorkspace)){
                    if(beforeDraw==null)roots.add(view.rootView)
                    continue
                }
                if(beforeDraw!=null && !LiveBlurEngine.isMoving)idleInvalidations++
                view.invalidate()
                continue
            }
            if(onlyChangedDrawerSamples && PrefsHelper.gpuEffects && PhotoWidgetMaterial.hasBoundContent(view))continue
            if(!view.getGlobalVisibleRect(visible))continue
            view.getLocationOnScreen(location)
            val stamp=RepaintStamp(location[0],location[1],visible.width(),visible.height(),scroll,wallpaper,revision)
            if(!onlyChangedDrawerSamples || repaintStamps[view]!=stamp || IconMaterialRenderer.needsRecording(view)){
                repaintStamps[view]=stamp
                if(beforeDraw!=null && !LiveBlurEngine.isMoving)idleInvalidations++
                if(appearance!=null)appearance.prepare(view) else view.invalidate()
            }
        }
        if(beforeDraw==null)roots.forEach {it.invalidate()}
    }
    fun onIconThemeChanged(){
        contextualIcons.clear()
        FolderMaterialHook.invalidateGeometry()
        SurfaceMaterial.invalidateGeometry()
        anchors.clear();viewAnchors.clear();hosts.clear();rawFrames.clear();rawCaptures.clear();failedRawCaptures.clear();layerCache.clear();previews.clear();previewNext.clear();IconBitmapProcessor.clearCache();DynamicIconForeground.clear();SurfaceTone.clear()
        invalidateShaders()
    }
    fun reloadNativeIcons(){
        val context=appContext ?: return
        try {
            val type=HookReflection.findClass("com.android.launcher3.LauncherAppState",context.classLoader)
            val state=HookReflection.callStaticMethod(type,"getInstanceNoCreate") ?: return
            val cache=HookReflection.callMethod(state,"getIconCache")
            val worker=HookReflection.getObjectField(cache,"mWorkerHandler") as? Handler
            val work=Runnable {
                try {HookReflection.callMethod(cache,"clearIconsCacheAndDb")}catch(_:Throwable){}
                Handler(Looper.getMainLooper()).post {
                    try {HookReflection.callMethod(state,"refreshAndReloadLauncher")}
                    catch(_:Throwable){HookReflection.callMethod(HookReflection.callMethod(state,"getModel"),"forceReload")}
                }
            }
            if(worker!=null)worker.post(work)else work.run()
        }catch(t:Throwable){GlassLogger.e("MaterialEngine","Native refresh unavailable",t)}
    }
    private val rawCaptures=WeakHashMap<Drawable,Any>()
    private val rawCaptureSince=WeakHashMap<Drawable,Long>()
    private val failedRawCaptures=WeakHashMap<Drawable,Boolean>()

    private fun rasterIcon(node:RenderNode,width:Int,height:Int):Bitmap? {
        try {
            val hardware=try {HookReflection.callStaticMethod(HardwareRenderer::class.java,"createHardwareBitmap",node,width,height)}
                catch(_:Throwable){HookReflection.callStaticMethod(Class.forName("android.view.ThreadedRenderer"),"createHardwareBitmap",node,width,height)} as? Bitmap
            return try {hardware?.copy(Bitmap.Config.ARGB_8888,false)}finally{hardware?.recycle()}
        } finally {node.discardDisplayList()}
    }

    private fun raw(drawable:Drawable):Bitmap? {
        if(drawable is BitmapDrawable)return drawable.bitmap.takeUnless {it.isRecycled}
        val bitmap=try {HookReflection.getObjectField(drawable,"mBitmap") as? Bitmap}catch(_:Throwable){null}
        val specialTick=SpecialIconSupport.tick(drawable)
        val dynamic=specialTick!=null || drawable.javaClass.name.let {it.contains("Clock") || it.contains("Calendar")}
        if(bitmap!=null && !dynamic)return bitmap.takeUnless {it.isRecycled}
        val gpuDynamic=PrefsHelper.gpuEffects && SpecialIconSupport.dynamic(drawable) && android.os.Build.VERSION.SDK_INT>=33
        val tick=if(gpuDynamic)0L else specialTick ?: if(dynamic)System.currentTimeMillis()/1000 else 0L
        val generation=bitmap?.generationId ?: 0
        val retained=rawFrames[drawable]
        retained?.takeIf {it.tick==tick && it.generation==generation && it.width==drawable.bounds.width() && it.height==drawable.bounds.height()}?.let {return it.bitmap}
        val owner=folderPreviewOwner.get() ?: drawingView.get()
        if(rawCaptures.containsKey(drawable)) {
            val since=rawCaptureSince[drawable] ?: 0L
            if(android.os.SystemClock.uptimeMillis()-since>2500L) {
                rawCaptures.remove(drawable);rawCaptureSince.remove(drawable);failedRawCaptures[drawable]=true
                CompatTrace.note("capture-timeout:${drawable.javaClass.simpleName}") {
                    "Icon ${drawable.javaClass.simpleName}: background capture did not finish; reading it synchronously"
                }
            }
        }
        val async=!NativeSurfaceLive.isSampling && WorkspaceIconWarmup.canCaptureOffThread(owner) && failedRawCaptures[drawable]!=true
        if(async && rawCaptures.containsKey(drawable))return retained?.bitmap
        val old=Rect(drawable.bounds)
        val nativeWidth=old.width().takeIf {it>0} ?: drawable.intrinsicWidth.takeIf {it>0} ?: 210
        val nativeHeight=old.height().takeIf {it>0} ?: drawable.intrinsicHeight.takeIf {it>0} ?: nativeWidth
        val scale=minOf(1f,768f/maxOf(nativeWidth,nativeHeight))
        val width=(nativeWidth*scale).toInt().coerceAtLeast(1)
        val height=(nativeHeight*scale).toInt().coerceAtLeast(1)
        android.os.Trace.beginSection("CherryPick.captureNativeIcon")
        recording.set(true)
        return try {
            val node=RenderNode("CherryPickSource");node.setPosition(0,0,width,height)
            try {
                // Retain native bounds and Flux path. Changing bounds to a square
                // distorts wide icons and can notify the OEM animation controller.
                val canvas=node.beginRecording(width,height)
                try {canvas.scale(scale,scale);canvas.translate(-old.left.toFloat(),-old.top.toFloat());drawable.draw(canvas)}finally{node.endRecording()}
                if(async){
                    val marker=Any()
                    val accepted=WorkspaceIconWarmup.capture({rasterIcon(node,width,height)}) { result ->
                        if(rawCaptures[drawable]===marker){
                            rawCaptures.remove(drawable)
                            rawCaptureSince.remove(drawable)
                            if(result==null)failedRawCaptures[drawable]=true
                            else rawFrames[drawable]=RawFrame(result,tick,generation,old.width(),old.height())
                            layerCache.remove(drawable)
                            owner?.let(WorkspaceIconWarmup::repaintPrepared)
                        } else result?.recycle()
                    }
                    if(accepted){rawCaptures[drawable]=marker;rawCaptureSince[drawable]=android.os.SystemClock.uptimeMillis()}
                    else node.discardDisplayList()
                    return retained?.bitmap
                }
                val result=rasterIcon(node,width,height)
                result?.also {rawFrames[drawable]=RawFrame(it,tick,generation,old.width(),old.height())}
            }catch(t:Throwable){node.discardDisplayList();throw t}
        }catch(_:Throwable){bitmap}
        finally{recording.remove();android.os.Trace.endSection()}
    }
    private fun layers(drawable:Drawable):ProcessedIcon? {
        SpecialIconSupport.packageOf(drawable)?.let {pkg ->
            val bitmap=raw(drawable) ?: return null
            if(pkg=="com.geteit.andwobble")return SpecialIconSupport.legacyLayers(bitmap)
            IconBitmapProcessor.markLayeredSource(bitmap)
            return if(PrefsHelper.gpuEffects && android.os.Build.VERSION.SDK_INT>=33)IconBitmapProcessor.nativeLayers(bitmap)
                else IconBitmapProcessor.getOrProcess(bitmap)
        }
        try {
            val mono=HookReflection.getObjectField(drawable,"mMonoIcon") as? Bitmap
            val mask=HookReflection.getObjectField(drawable,"mBgBitmap") as? Bitmap
            val bg=HookReflection.getObjectField(drawable,"mBgPaint") as? Paint
            val foreground=HookReflection.getObjectField(drawable,"mMonoPaint") as? Paint
            if(mono!=null && mask!=null && !mono.isRecycled && !mask.isRecycled){
                val palette=PrefsHelper.iconPalette
                val output=Bitmap.createBitmap(mono.width,mono.height,Bitmap.Config.ARGB_8888)
                val paint=Paint(foreground ?: Paint()).apply {
                    alpha=255
                    if(palette.colorsLogo)colorFilter=palette.filter
                }
                Canvas(output).drawBitmap(WallpaperHelper.forCanvas(mono,Canvas(output)),0f,0f,paint)
                return ProcessedIcon(output,WallpaperHelper.forCanvas(mask,Canvas(output)),if(palette.usesThemeColors)palette.background else bg?.color ?: Color.TRANSPARENT)
            }
        }catch(_:Throwable){}
        Oxygen16IconSupport.background(drawable)?.let {return it}
        val bitmap=raw(drawable) ?: run {CompatTrace.reject("rawNull:${drawable.javaClass.simpleName}");return null}
        if(!NativeSurfaceLive.isSampling && allowDefer(drawable,bitmap) &&
            WorkspaceIconWarmup.deferColdIcon(bitmap,
                folderPreviewOwner.get() ?: drawingView.get()))return null
        val parts=IconBitmapProcessor.getOrProcess(bitmap)
        // A view whose display list was recorded while the icon was deferred
        // keeps that native recording until something marks it dirty. The
        // worker's completion invalidates the view; the synchronous fallback
        // must do the same, exactly once, or the screen keeps the old pixels.
        val budget=deferBudgets[drawable]
        if(parts!=null && budget!=null && budget.attempts>2 && !budget.invalidated){
            budget.invalidated=true
            val owner=folderPreviewOwner.get() ?: drawingView.get()
            if(owner!=null){
                owner.postInvalidateOnAnimation()
                CompatTrace.note("sync-invalidate:${drawable.javaClass.simpleName}") {
                    "Icon ${drawable.javaClass.simpleName}: draw-thread extraction succeeded after the deferral budget; requested one view redraw"
                }
            }
        }
        return parts
    }
    private class DeferBudget(var attempts:Int,var invalidated:Boolean=false)
    private val deferBudgets=WeakHashMap<Drawable,DeferBudget>()
    private var deferTotal=0
    private const val DEFER_LIMIT=400
    /**
     * Background preparation may only delay an icon, never own it.
     *
     * The budget is keyed by drawable identity only, never by the bitmap: a
     * build that hands out a fresh bitmap (or a new generation) per draw would
     * otherwise reset the budget forever. Icons that are still unprepared
     * after two draws are extracted on the draw thread, and a process-wide cap
     * covers builds that recreate the drawable itself on every draw.
     */
    private fun allowDefer(drawable:Drawable,bitmap:Bitmap):Boolean {
        if(deferTotal>=DEFER_LIMIT) {
            CompatTrace.note("defer-limit") {
                "Background icon preparation budget exhausted after $deferTotal deferrals; icons are extracted on the draw thread"
            }
            return false
        }
        val budget=deferBudgets.getOrPut(drawable) {DeferBudget(0)}
        budget.attempts++
        if(budget.attempts<=2){deferTotal++;return true}
        CompatTrace.note("defer-budget:${drawable.javaClass.simpleName}") {
            "Icon ${drawable.javaClass.simpleName} ${bitmap.width}x${bitmap.height}: background preparation did not finish "+
                "within two draws; extracting on the draw thread"
        }
        return false
    }
    private data class LayerCache(val revision:Long,val source:Bitmap?,val generation:Int,val palette:IconPalette,val layers:ProcessedIcon?,val width:Int,val height:Int,val compatibility:Long,val specialPackage:String?)
    private val layerCache=WeakHashMap<Drawable,LayerCache>()
    private fun cachedLayers(drawable:Drawable):ProcessedIcon? {
        val source=try {HookReflection.getObjectField(drawable,"mBitmap") as? Bitmap}catch(_:Throwable){(drawable as? BitmapDrawable)?.bitmap}
        val specialTick=SpecialIconSupport.tick(drawable)
        val dynamic=specialTick!=null || drawable.javaClass.name.contains("Clock") || drawable.javaClass.name.contains("Calendar")
        val gpuDynamic=PrefsHelper.gpuEffects && SpecialIconSupport.dynamic(drawable) && android.os.Build.VERSION.SDK_INT>=33
        val stamp=revision+(if(gpuDynamic)0 else specialTick ?: if(dynamic)System.currentTimeMillis()/1000 else 0)
        val palette=PrefsHelper.iconPalette
        val compatibility=Oxygen16IconSupport.stamp(drawable)
        val specialPackage=SpecialIconSupport.packageOf(drawable)
        layerCache[drawable]?.takeIf {it.revision==stamp && it.source===source && it.generation==(source?.generationId ?: 0) && it.palette==palette && it.width==drawable.bounds.width() && it.height==drawable.bounds.height() && it.compatibility==compatibility && it.specialPackage==specialPackage}?.let {
            if(it.layers==null)CompatTrace.reject("layerCacheNullHit:${drawable.javaClass.simpleName}:${source?.width}")
            return it.layers
        }
        val result=layers(drawable)
        if(result!=null)deferBudgets.remove(drawable)
        if(result!=null && SpecialIconSupport.packageOf(drawable)==null)SpecialIconSupport.rememberMask(result.plateMaskBitmap)
        SurfaceTone.record(drawable,result)
        if(result!=null || (!gpuDynamic && rawCaptures[drawable]==null && !WorkspaceIconWarmup.waiting(rawFrames[drawable]?.bitmap ?: source))) {
            if(result==null)CompatTrace.reject("cacheNullStored:${drawable.javaClass.simpleName}:${source?.width}")
            layerCache[drawable]=LayerCache(stamp,source,source?.generationId ?: 0,palette,result,drawable.bounds.width(),drawable.bounds.height(),compatibility,specialPackage)
        }
        return result
    }
    private fun sourceRect(bitmap:Bitmap,a:Anchor?,bounds:Rect):RectF {
        if(a==null)return RectF(0f,0f,bitmap.width.toFloat(),bitmap.height.toFloat())
        return WallpaperFootprint.source(bitmap,a.screenW,a.screenH,RectF(a.x,a.y,a.x+a.iconW,a.y+a.iconH))
    }

    internal fun editorPreview(packageName: String): LauncherIconPreview.Sample? {
        if (!PrefsHelper.enabled || !FeaturePolicy.icons) return null
        val candidates = hosts.entries.mapNotNull { (icon, reference) ->
            val view = reference.get()?.takeIf { it.isAttachedToWindow } ?: return@mapNotNull null
            val name = view.tag?.let(SpecialIconSupport::appPackage)?.takeIf { it.isNotEmpty() }
                ?: logoPackages[icon] ?: SpecialIconSupport.packageOf(icon)
            if (name != packageName || SpecialIconSupport.isContainer(icon)) return@mapNotNull null
            val position = viewAnchors[view] ?: anchor(view, icon.bounds)
            Triple(icon, position, view.isShown)
        }.sortedBy { (_, position, shown) -> (if (shown) 0 else 4) + when {
            position.drawer -> 2
            position.folder -> 1
            else -> 0
        } }
        for ((icon, position) in candidates) {
            val parts = Oxygen16IconSupport.snapshotParts(icon) ?: cachedLayers(icon) ?: continue
            fun scaled(bitmap: Bitmap): Bitmap {
                val readable = if (bitmap.config == Bitmap.Config.HARDWARE)
                    bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: error("Cannot read launcher icon") else bitmap
                val scale = minOf(1f, LauncherIconPreview.MAX_SIDE.toFloat() / maxOf(readable.width, readable.height))
                return Bitmap.createScaledBitmap(readable, (readable.width * scale).toInt().coerceAtLeast(1),
                    (readable.height * scale).toInt().coerceAtLeast(1), true)
            }
            val source = if (position.drawer || position.folder || position.screenW <= 0 || position.screenH <= 0) null
                else RectF((position.x / position.screenW).coerceIn(0f, 1f),
                    (position.y / position.screenH).coerceIn(0f, 1f),
                    ((position.x + position.iconW) / position.screenW).coerceIn(0f, 1f),
                    ((position.y + position.iconH) / position.screenH).coerceIn(0f, 1f)).takeUnless { it.isEmpty }
            return LauncherIconPreview.Sample(parts.copy(glyphBitmap = scaled(parts.glyphBitmap),
                plateMaskBitmap = scaled(parts.plateMaskBitmap), artwork = null), source)
        }
        return null
    }

    private fun christmasIdentity(drawable: Drawable, owner: View?, glyph: Bitmap): Int? {
        if (PrefsHelper.blurStyle != com.cosmod.launcherglass.util.MaterialMode.CHRISTMAS &&
            PrefsHelper.iconSnow == null) return null
        val fromItem = owner?.tag?.let(SpecialIconSupport::appPackage)?.takeIf(String::isNotEmpty)
        val name = if (folderPreview.get() == true || owner?.javaClass?.name?.endsWith("FolderIcon") == true) {
            logoPackages[drawable] ?: SpecialIconSupport.packageOf(drawable)
        } else fromItem ?: logoPackages[drawable] ?: SpecialIconSupport.packageOf(drawable)
        return name?.hashCode() ?: ChristmasMaterial.glyphKey(glyph)
    }

    private fun render(canvas:Canvas,bounds:Rect,parts:ProcessedIcon,a:Anchor?,wallpaper:Bitmap?,
        binding:IconMaterialRenderer.Binding?=null,glassMix:Float=1f,
        christmasIdentity:Int?=null,christmasAnchor:Anchor?=a,christmasWidth:Float?=null) {
        // The native surface can be screen-wide. Reuse the desktop material
        // texture and let the GPU scale it, instead of rebuilding all effects
        // into a 1200px CPU bitmap for every new native drawable.
        val width=parts.plateMaskBitmap.width
        val height=parts.plateMaskBitmap.height
        if(bounds.width()>width*1.1f || bounds.height()>height*1.1f){
            if(binding!=null && !binding.foreign)GlassLogger.limited("MaterialEngine","enlarged-binding") {
                "Retained material ${width}x$height at ${bounds.width()}x${bounds.height()}, bound footprint=${binding.local.width()}x${binding.local.height()}"
            }
            val save=canvas.save()
            canvas.translate(bounds.left.toFloat(),bounds.top.toFloat())
            canvas.scale(bounds.width().toFloat()/width,bounds.height().toFloat()/height)
            try {render(canvas,Rect(0,0,width,height),parts,a,wallpaper,binding,glassMix,christmasIdentity,christmasAnchor,christmasWidth)}finally{canvas.restoreToCount(save)}
            return
        }
        val compatible=wallpaper?.takeUnless {glassMix<=0f || it.isRecycled}?.let {
            WallpaperHelper.forCanvas(it,canvas)
        }
        val plateMask=parts.plateMaskBitmap
        // Native surface capture enlarges a 210px icon to e.g. 1200px.
        // Material geometry scales, but the sampled wallpaper footprint must
        // stay the size of the original icon, not the offscreen surface.
        val footprint=Rect(0,0,parts.plateMaskBitmap.width,parts.plateMaskBitmap.height)
        val source=compatible?.let {sourceRect(it,a,footprint)}
        val plateColor=if(compatible!=null)PrefsHelper.plateColor(parts.bgColor)else parts.bgColor
        val plateOpacity=if(PrefsHelper.colorOnly)100 else PrefsHelper.bgOpacity
        val baseStyle=GlassStyle.icons().copy(extendedLens=width!=height, christmasIdentity=christmasIdentity).let { style ->
            if (style.christmas == null) style else style.copy(
                christmasScale = (christmasWidth ?: christmasAnchor?.iconW ?: bounds.width().toFloat()) / bounds.width()
            )
        }
        fun drawFlat(){
            val flatStyle=baseStyle.copy(liquid=false,radius=0,colorOnly=true,kyant=null,christmas=null)
            IconMaterialRenderer.drawIcon(canvas,bounds,parts,PrefsHelper.plateColor(parts.bgColor),60,
                null,null,style=flatStyle,snow=null)
        }
        if(glassMix<=0f){drawFlat();return}
        val blend=glassMix<1f
        val layerBounds=if(blend)RectF(bounds)else null
        val mixedLayer=if(blend)canvas.saveLayer(layerBounds,null)else -1
        if(blend){
            val tintLayer=canvas.saveLayerAlpha(layerBounds,((1f-glassMix)*255f).toInt())
            try {drawFlat()}finally{canvas.restoreToCount(tintLayer)}
        }
        val glassLayer=if(blend)canvas.saveLayer(layerBounds,Paint().apply {
            alpha=(glassMix*255f).toInt()
            blendMode=BlendMode.PLUS
        })else -1
        if(binding==null && compatible!=null && source!=null)
            NativeSurfaceLive.rememberFlightBackdrop(compatible,source,plateMask,baseStyle)
        try {
            IconMaterialRenderer.drawIcon(canvas,bounds,parts,plateColor,if(baseStyle.christmas!=null)baseStyle.opacity else plateOpacity,compatible,source,binding,baseStyle)
        }finally {
            if(blend){
                canvas.restoreToCount(glassLayer)
                canvas.restoreToCount(mixedLayer)
            }
        }
    }
    private fun flatFolderPreview(owner:View?,mini:Boolean):Boolean {
        return mini && PrefsHelper.colorOnlySmallFolderIcons && owner!=null && FolderMaterialMotion.isSmallIcon(owner)
    }
    private var selfTestDone=false
    /**
     * Render the material of the first styled desktop icon into an offscreen
     * bitmap. A report from a device that shows no change then says whether the
     * renderer produced pixels at all, independently of a screenshot.
     */
    private fun selfTestMaterial(parts:ProcessedIcon,wallpaper:Bitmap?,owner:View?,icon:Drawable,bounds:Rect) {
        if(selfTestDone)return
        val width=parts.plateMaskBitmap.width
        val height=parts.plateMaskBitmap.height
        if(width<=0 || height<=0)return
        selfTestDone=true
        try {
            val target=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            try {
                render(Canvas(target),Rect(0,0,width,height),parts,null,wallpaper)
                val pixels=IntArray(width*height)
                target.getPixels(pixels,0,width,0,0,width,height)
                var covered=0
                var sumR=0L;var sumG=0L;var sumB=0L
                for(pixel in pixels) {
                    if(pixel ushr 24<=16)continue
                    covered++
                    sumR+=(pixel ushr 16) and 0xff;sumG+=(pixel ushr 8) and 0xff;sumB+=pixel and 0xff
                }
                val coverage=covered*100f/(width*height)
                CompatTrace.note("selftest") {
                    "Material self-test ${width}x$height: coverage=${"%.1f".format(java.util.Locale.ROOT,coverage)}% "+
                        "mean=(${if(covered>0)sumR/covered else 0},${if(covered>0)sumG/covered else 0},${if(covered>0)sumB/covered else 0}) "+
                        "plate=#${Integer.toHexString(parts.bgColor and 0xffffff)}opacity=${PrefsHelper.bgOpacity} "+
                        "wallpaper=${wallpaper?.width}x${wallpaper?.height} origin=${parts.origin} "+
                        "icon=${icon.javaClass.simpleName} owner=${owner?.javaClass?.simpleName} bounds=$bounds "+
                        "style=${PrefsHelper.blurStyle} colorOnly=${PrefsHelper.colorOnly} look=${PrefsHelper.iconPalette.autoLook}"
                }
            } finally {target.recycle()}
        } catch(t:Throwable) {
            CompatTrace.note("selftest-fail") {"Material self-test failed: ${t.javaClass.simpleName}: ${t.message}"}
        }
    }
    private fun wallpaper(a:Anchor?):Bitmap? {
        if(!PrefsHelper.iconBackdropEnabled)return null
        if(a?.folder==true && !PrefsHelper.folderIconsBlurEnabled)return null
        if(a?.drawer==true && !PrefsHelper.drawerBlurEnabled)return null
        return WallpaperHelper.getBlurredWallpaper(appContext)
    }
    /** Live complete material for one native animation. No global last-app state. */
    private fun snapshot(original:Drawable,backgroundOnly:Boolean=false,explicitHost:View?=null):Drawable? {
        if(!mayStyle(original,explicitHost))return null
        val complete=Oxygen16IconSupport.snapshotParts(original) ?: cachedLayers(original) ?: run {
            GlassLogger.i("MaterialEngine","No material layers for animation: ${original.javaClass.name}, raw=${raw(original)?.width}")
            return null
        }
        val decorated=IconLogoTransform.apply(complete,logoPlacement(original,explicitHost))
        val parts=if(backgroundOnly)complete.copy(glyphBitmap=Bitmap.createBitmap(complete.glyphBitmap.width,
            complete.glyphBitmap.height,Bitmap.Config.ARGB_8888),christmasGlyph=decorated.glyphBitmap)else decorated
        val bitmap=raw(original)
        val owner=explicitHost ?: host(original)
        val bounds=Rect(0,0,bitmap?.width ?: 210,bitmap?.height ?: 210)
        val a=owner?.let {viewAnchors[it] ?: anchor(it,bounds)} ?: bitmap?.let {anchors[it]}
        val iceIdentity=christmasIdentity(original,owner,complete.glyphBitmap)
        // The native renderer may request repeated draws of this material.
        // Keep the shared wallpaper live, not baked into a snapshot.
        return object:Drawable(){
            private val paint=Paint()
            override fun draw(canvas:Canvas){
                if(!PrefsHelper.enabled || !mayStyle(original,owner)){
                    val old=Rect(original.bounds)
                    try {original.bounds=this.bounds;original.draw(canvas)}finally{original.bounds=old}
                    return
                }
                val layer=if(paint.alpha<255)canvas.saveLayerAlpha(RectF(this.bounds),paint.alpha)else canvas.save()
                val materialBounds=Rect(this.bounds)
                val materialAlpha=paint.alpha
                // Legacy setDrawable uses this wrapper directly instead of a
                // FastBitmapDrawable draw hook. Keep the 17 renderer unchanged.
                if(!PrefsHelper.colorOnly && NativeSurfaceLive.usesLegacyRenderer)NativeSurfaceLive.capture(canvas,parts.plateMaskBitmap.width,parts.plateMaskBitmap.height) {target ->
                    val saved=if(materialAlpha<255)target.saveLayerAlpha(RectF(materialBounds),materialAlpha)else target.save()
                    val rect=NativeSurfaceLive.sampleBounds(materialBounds)
                    val sample=if(rect!=null && a!=null)a.copy(x=rect.left,y=rect.top,iconW=rect.width(),iconH=rect.height())else a
                    try {render(target,materialBounds,parts,sample,wallpaper(sample),christmasIdentity=iceIdentity,christmasAnchor=a)}finally{target.restoreToCount(saved)}
                }
                try {render(canvas,this.bounds,parts,a,wallpaper(a),christmasIdentity=iceIdentity)}finally{canvas.restoreToCount(layer)}
            }
            override fun setAlpha(value:Int){paint.alpha=value}
            override fun getAlpha()=paint.alpha
            override fun setColorFilter(filter:ColorFilter?){paint.colorFilter=filter}
            @Deprecated("Deprecated in Java")override fun getOpacity()=PixelFormat.TRANSLUCENT
            override fun getIntrinsicWidth()=bounds.width()
            override fun getIntrinsicHeight()=bounds.height()
        }.apply {setBounds(bounds)}.also {nativeDrawables[it]=true}
    }
    private class FloatingBackground(val inner:Drawable,val material:Drawable,val view:View):Drawable(){
        override fun draw(canvas:Canvas){
            val clip=try {HookReflection.getObjectField(view,"mClipPath") as? Path}catch(_:Throwable){null}
            val rect=RectF(inner.bounds)
            if(clip!=null && !clip.isEmpty)clip.computeBounds(rect,true)
            if(rect.isEmpty){inner.draw(canvas);return}
            val save=canvas.save()
            try {
                if(clip!=null && !clip.isEmpty)canvas.clipPath(clip)
                material.bounds=Rect(rect.left.toInt(),rect.top.toInt(),rect.right.toInt(),rect.bottom.toInt())
                material.alpha=inner.alpha
                material.draw(canvas)
            }finally{canvas.restoreToCount(save)}
        }
        override fun setAlpha(alpha:Int){inner.alpha=alpha}
        override fun getAlpha()=inner.alpha
        override fun setColorFilter(filter:ColorFilter?){inner.colorFilter=filter}
        @Deprecated("Deprecated in Java")override fun getOpacity()=PixelFormat.TRANSLUCENT
    }
    private fun drawMaterial(drawable:Drawable,canvas:Canvas,bounds:Rect):Boolean {
                if(!FeaturePolicy.icons)return false
                val drawableBitmap=try {HookReflection.getObjectField(drawable,"mBitmap") as? Bitmap}catch(_:Throwable){null}
                val draws=CompatTrace.countDraw(drawable.javaClass.simpleName+":"+(drawableBitmap?.width ?: 0)+"x"+(drawableBitmap?.height ?: 0))
                if(draws%240==0)CompatTrace.note("summary:$draws") {
                    "Icon path totals after $draws draws: ${CompatTrace.counts()}, icon-drawables=${deferBudgets.size}, "+
                        "deferrals=$deferTotal"
                }
                // Never extract an icon from a composed drag preview snapshot.
                val drawableClass=drawable.javaClass.simpleName
                if(nativeDrawables.containsKey(drawable) || DragPreviewMaterial.isPreview(drawable)){CompatTrace.reject("nativeOrPreview:$drawableClass");return false}
                if(bounds.isEmpty){CompatTrace.reject("emptyBounds:$drawableClass");return false}
                if(SpecialIconSupport.dynamic(drawable) && drawable.alpha<255 && rawFrames[drawable]==null){CompatTrace.reject("dynamicAlpha:$drawableClass");return false}
                // FolderPagedView records the adjacent page during opening.
                // Reject fully clipped icons before reading pixels, extracting
                // layers or baking glyph shadows/contours for that hidden page.
                if(canvas.quickReject(bounds.left.toFloat(),bounds.top.toFloat(),bounds.right.toFloat(),bounds.bottom.toFloat())) {
                    CompatTrace.reject("quickReject:$drawableClass")
                    return true
                }
                // OEM surface snapshots already contain desktop glass. Process
                // the clicked icon's original layers, never extract/tint that
                // composed snapshot for a second time.
                val surfaceSource=NativeSurfaceLive.materialSource
                val owner=surfaceSource ?: host(drawable)
                if(!mayStyle(drawable,owner)){
                    CompatTrace.note("mayStyle") {"Icon draw not styled: ${drawable.javaClass.simpleName} owner=${owner?.javaClass?.simpleName} icons=${FeaturePolicy.icons} drawerStyling=${FeaturePolicy.drawerStyling}"}
                    return false
                }
                // OEM edit-mode select dots record this icon again into their
                // own node, often as a fresh constantState copy per draw. Show
                // the element's own material: no per-copy layers or sampler.
                val foreign=surfaceSource==null && owner!=null && (ForeignDraw.isForeign(owner) || TransitionCapture.renderingSnapshot)
                val identity=if(foreign)ForeignDraw.original(owner!!,drawable)else drawable
                // The OEM can record an adjacent page before it becomes
                // visible. A screen-space visibility rejection would cache an
                // empty icon until an unrelated invalidation (e.g. unlock).
                // Only the recording canvas may reject its own local content.
                val sourceIcon=surfaceSource?.let {try {HookReflection.callMethod(it,"getIcon") as? Drawable}catch(_:Throwable){null}} ?: identity
                if(SpecialIconSupport.isContainer(sourceIcon)){CompatTrace.reject("container:$drawableClass");return false}
                val nativeParts=cachedLayers(sourceIcon) ?: run {
                    val bmp=try {HookReflection.getObjectField(sourceIcon,"mBitmap") as? Bitmap}catch(_:Throwable){null}
                    val deferred=WorkspaceIconWarmup.waiting(bmp)
                    CompatTrace.reject("noLayers:${if(deferred)"deferred" else "sync"}:$drawableClass:${bmp?.width}x${bmp?.height}/${bmp?.config}")
                    CompatTrace.note("layers:${sourceIcon.javaClass.name}:${if(deferred)"deferred" else "sync"}") {
                        "No icon layers (${if(deferred)"waiting for background preparation" else "draw-thread extraction returned nothing"}): "+
                            "${CompatTrace.describe(sourceIcon)} owner=${owner?.javaClass?.simpleName} "+
                            "bounds=$bounds enabled=${PrefsHelper.enabled} icons=${FeaturePolicy.icons} "+
                            "colorOnly=${PrefsHelper.colorOnly} style=${PrefsHelper.blurStyle} "+
                            "look=${PrefsHelper.iconPalette.autoLook} backdrop=${PrefsHelper.iconBackdropEnabled} "+
                            "canvas=${canvas.isHardwareAccelerated}"
                    }
                    return false
                }
                val capturingDrag=surfaceSource==null && DragPreviewMaterial.captures(canvas)
                val preview=folderPreview.get()==true || owner?.javaClass?.name?.endsWith("FolderIcon")==true
                @Suppress("DEPRECATION")
                val localRect=if(surfaceSource==null && (canvas.isHardwareAccelerated || capturingDrag ||
                        (preview && PrefsHelper.colorOnlySmallFolderIcons))){
                    val local=PreviewCoordinates.matrix(canvas,previewCanvas.get(),previewTransform.get())
                    RectF(bounds).apply {local.mapRect(this)}
                }else null
                val mini=localRect!=null && MiniIconRefresh.isMini(preview,localRect.width(),localRect.height(),bounds.width(),bounds.height())
                val flatMini=flatFolderPreview(owner,mini)
                val glassMix=if(flatMini)0f else FolderMaterialMotion.glassMix(owner)
                if(flatMini)GlassLogger.animationLimited("MaterialEngine","color-only-small-preview"){
                    "Small-folder miniature uses Color only"
                }
                // Native drag preview Picture: leave this plate's footprint
                // empty and draw the same live material inside the DragView.
                if(capturingDrag){
                    if(DragPreviewMaterial.captureIcon(canvas,sourceIcon,bounds,owner,drawable.alpha,mini,nativeParts.plateMaskBitmap)){CompatTrace.reject("dragCapture:$drawableClass");return true}
                }
                val gpuDynamic=PrefsHelper.gpuEffects && SpecialIconSupport.dynamic(sourceIcon) && android.os.Build.VERSION.SDK_INT>=33 && canvas.isHardwareAccelerated && surfaceSource==null
                val placement=logoPlacement(sourceIcon,owner)
                val parts=if(gpuDynamic)DynamicIconForeground.plate(nativeParts).let { plate ->
                    if(PrefsHelper.blurStyle!=com.cosmod.launcherglass.util.MaterialMode.CHRISTMAS)plate
                    else plate.copy(christmasGlyph=IconLogoTransform.apply(nativeParts,placement).glyphBitmap)
                }else IconLogoTransform.apply(nativeParts,placement)
                val bitmap=raw(sourceIcon)
                val saved=bitmap?.let {anchors[it]}
                val displayed=owner?.let(::displayedIconBounds)
                val capture=bitmap!=null && IconFootprint.isCapture(bounds.width(),bounds.height(),
                    displayed?.width() ?: bitmap.width,displayed?.height() ?: bitmap.height)
                val inTransition=LiveBlurEngine.isAppLaunchInProgress || !LiveBlurEngine.isResumed
                val a=if(surfaceSource!=null)anchor(surfaceSource,Rect(0,0,bitmap?.width ?: 210,bitmap?.height ?: 210)) else if(capture && saved!=null)saved else owner?.let {
                    val nativeBounds=if(bitmap!=null)Rect(0,0,bitmap.width,bitmap.height)else bounds
                    anchor(it,nativeBounds)
                } ?: saved
                if((LiveBlurEngine.isAppLaunchInProgress || !LiveBlurEngine.isResumed) && transitionDrawLogs++<16)
                    GlassLogger.i("MaterialEngine","Transition draw: ${drawable.javaClass.simpleName}, host=${owner?.javaClass?.simpleName}, bounds=$bounds, source=${sourceIcon.javaClass.simpleName}/${bitmap?.width}, anchor=$a, blur=${wallpaper(a)?.width}, hardware=${canvas.isHardwareAccelerated}")
                if(a!=null && bitmap!=null && !capture && !inTransition)anchors[bitmap]=a
                if(LiveBlurEngine.isWorkspaceScrolling && scrollDrawLogs++<24)
                    GlassLogger.i("MaterialEngine","Scroll sample: host=${owner?.javaClass?.simpleName}, anchor=$a")
                val materialBounds=Rect(bounds)
                val iceIdentity=christmasIdentity(sourceIcon,owner,nativeParts.glyphBitmap)
                val iceAnchor=if(inTransition)owner?.let {viewAnchors[it]} ?: saved ?: a else a
                val iceWidth=localRect?.width()?.takeIf {mini && it>0}
                if(!flatMini && surfaceSource==null && a!=null)
                    NativeSurfaceLive.prewarm(parts.plateMaskBitmap.width,a.screenW,owner?.rootView?.javaClass)
                val materialAlpha=drawable.alpha
                val retainedWallpaper=if(flatMini)null else wallpaper(a)
                selfTestMaterial(parts,retainedWallpaper,owner,sourceIcon,bounds)
                if(!PrefsHelper.colorOnly && NativeSurfaceLive.capture(canvas,parts.plateMaskBitmap.width,parts.plateMaskBitmap.height) { target ->
                    val layer=if(materialAlpha<255)target.saveLayerAlpha(RectF(materialBounds),materialAlpha)else target.save()
                    val rect=NativeSurfaceLive.sampleBounds(materialBounds)
                    val sample=if(rect!=null && a!=null)a.copy(x=rect.left,y=rect.top,iconW=rect.width(),iconH=rect.height())else a
                    val image=if(flatMini)null else wallpaper(sample)?.takeUnless {it.isRecycled}
                        ?: retainedWallpaper?.takeUnless {it.isRecycled}
                    try {render(target,materialBounds,parts,sample,image,glassMix=glassMix,
                        christmasIdentity=iceIdentity,christmasAnchor=iceAnchor,christmasWidth=iceWidth)}finally{target.restoreToCount(layer)}
                }){
                    // A cluster scene captures the plate as a live recipe;
                    // its native GPU-only clock/calendar artwork stays in
                    // the separate adornment layer, with no software redraw.
                    if(gpuDynamic && bitmap!=null)DynamicIconForeground.draw(sourceIcon,canvas,bounds,nativeParts.bgColor,bitmap,
                        reuse=true,placement=placement,mask=nativeParts.plateMaskBitmap){target ->
                        val prior=recording.get();recording.set(true)
                        try {sourceIcon.draw(target)}finally{recording.set(prior)}
                    }
                    CompatTrace.reject("surfaceCapture:$drawableClass")
                    return true
                }
                val binding=if(!flatMini && owner!=null && a!=null && canvas.isHardwareAccelerated && localRect!=null){
                    val rect=localRect
                    if(preview && PrefsHelper.optimizeMiniIcons && previewSizeLogs.add("${owner.javaClass.name}:${owner.width}x${owner.height}:$mini:${folderPreview.get()==true}"))
                        GlassLogger.i("MaterialEngine","Folder preview pacing: host=${owner.javaClass.simpleName}/${owner.width}x${owner.height}, local=${rect.width()}x${rect.height()}, native=${bounds.width()}x${bounds.height()}, mini=$mini, limit=${MiniIconRefresh.fps(PrefsHelper.liveFps,mini,PrefsHelper.optimizeMiniIcons)} FPS")
                    IconMaterialRenderer.Binding(owner,identity,rect,a.screenW,a.screenH,mini,materialAlpha,
                        foreign=foreign, previewPage=previewPage.get())
                }else null
                val layer=if(materialAlpha<255)canvas.saveLayerAlpha(RectF(bounds),materialAlpha)else canvas.save()
                if (PrefsHelper.iconSnow != null && glassMix > 0f && owner != null && !foreign && surfaceSource == null)
                    WeatherSnow.observe(owner)
                try {render(canvas,bounds,parts,a,retainedWallpaper,binding,glassMix,iceIdentity,iceAnchor,iceWidth)}finally{canvas.restoreToCount(layer)}
                if(gpuDynamic) {
                    DynamicIconForeground.draw(sourceIcon,canvas,bounds,nativeParts.bgColor,bitmap ?: return true,
                        reuse=foreign,placement=placement,mask=nativeParts.plateMaskBitmap) {target ->
                        val prior=recording.get();recording.set(true)
                        try {sourceIcon.draw(target)}finally{recording.set(prior)}
                    }
                }
                CompatTrace.countMaterial(sourceIcon.javaClass.simpleName+":"+(bitmap?.width ?: 0)+"x"+(bitmap?.height ?: 0))
                CompatTrace.note("first-material") {
                    "First desktop icon material: ${sourceIcon.javaClass.name} ${nativeParts.plateMaskBitmap.width}x${nativeParts.plateMaskBitmap.height} "+
                        "origin=${nativeParts.origin} owner=${owner?.javaClass?.simpleName} anchor=$a wallpaper=${retainedWallpaper?.width}"
                }
                return true
    }
    /**
     * One icon of a native drag preview, drawn live inside the DragView. The
     * material is the source icon's own (never extracted from the snapshot)
     * and binds to [owner], the view that draws the preview, so samples and
     * lifted backdrops follow the dragged position.
     */
    internal fun drawDragIcon(icon:Drawable,canvas:Canvas,bounds:Rect,owner:View,alpha:Int,mini:Boolean,lift:Boolean=!mini):Boolean {
        if(!mayStyle(icon,DragPreviewMaterial.sourceContext()))return false
        if(bounds.isEmpty)return false
        if(canvas.quickReject(bounds.left.toFloat(),bounds.top.toFloat(),bounds.right.toFloat(),bounds.bottom.toFloat()))return true
        if(SpecialIconSupport.isContainer(icon))return false
        val nativeParts=cachedLayers(icon) ?: return false
        val gpuDynamic=PrefsHelper.gpuEffects && SpecialIconSupport.dynamic(icon) && android.os.Build.VERSION.SDK_INT>=33 && canvas.isHardwareAccelerated
        val placement=logoPlacement(icon)
        val parts=if(gpuDynamic)DynamicIconForeground.plate(nativeParts).let { plate ->
            if(PrefsHelper.blurStyle!=com.cosmod.launcherglass.util.MaterialMode.CHRISTMAS)plate
            else plate.copy(christmasGlyph=IconLogoTransform.apply(nativeParts,placement).glyphBitmap)
        }else IconLogoTransform.apply(nativeParts,placement)
        val bitmap=raw(icon)
        registerLiveView(owner)
        val a=anchor(owner,if(bitmap!=null)Rect(0,0,bitmap.width,bitmap.height)else bounds)
        @Suppress("DEPRECATION")
        val flatMini=flatFolderPreview(DragPreviewMaterial.sourceContext(),mini)
        val binding=if(!flatMini && canvas.isHardwareAccelerated){
            val local=Matrix().also {canvas.getMatrix(it)}
            val rect=RectF(bounds);local.mapRect(rect)
            // Folder preview items and items of a dragged cluster keep their
            // resting wallpaper sample, at the full rate: the dragged preview
            // moves every frame.
            IconMaterialRenderer.Binding(owner,icon,rect,a.screenW,a.screenH,false,alpha,lift=lift)
        }else null
        val layer=if(alpha<255)canvas.saveLayerAlpha(RectF(bounds),alpha)else canvas.save()
        try {render(canvas,bounds,parts,a,if(flatMini)null else wallpaper(a),binding,if(flatMini)0f else 1f,
            christmasIdentity(icon,DragPreviewMaterial.sourceContext(),nativeParts.glyphBitmap))}finally{canvas.restoreToCount(layer)}
        if(gpuDynamic && bitmap!=null){
            DynamicIconForeground.draw(icon,canvas,bounds,nativeParts.bgColor,bitmap,
                placement=placement,mask=nativeParts.plateMaskBitmap) {target ->
                val prior=recording.get();recording.set(true)
                try {icon.draw(target)}finally{recording.set(prior)}
            }
        }
        return true
    }
    /** Stock icon pixels for a drag preview element when no material can be drawn. */
    internal fun drawNativeIcon(icon:Drawable,canvas:Canvas,bounds:Rect,alpha:Float){
        val prior=recording.get();recording.set(true)
        val layer=if(alpha<1f)canvas.saveLayerAlpha(RectF(bounds),(alpha*255).toInt().coerceIn(0,255))else canvas.save()
        try {
            val internal=try {HookReflection.findMethodBestMatch(icon.javaClass,"drawInternal",Canvas::class.java,Rect::class.java)}catch(_:Throwable){null}
            if(internal!=null)internal.invoke(icon,canvas,bounds)else icon.draw(canvas)
        }catch(_:Throwable){}
        finally{canvas.restoreToCount(layer);recording.set(prior)}
    }
    fun init(lpparam:HookEntry.LoadPackageParam) {
        val loader=lpparam.classLoader
        val version=try {appContext?.let {it.packageManager.getPackageInfo(it.packageName,0).versionName}}catch(_:Throwable){null}
        CompatTrace.launcher(loader,version)
        // Icon drawing is the feature this module exists for: it must not
        // depend on the optional preview/drag adapters below installing first.
        // A new OEM build can reject one of those classes and abort the rest
        // of the setup, which left only folders, dock and widgets styled.
        try {installIconHostHooks(loader)}
        catch(t:Throwable){GlassLogger.e("Compat","Icon host hooks unavailable; icon material stays native",t)}
        try {installIconDrawHooks(loader)}
        catch(t:Throwable){GlassLogger.e("Compat","Icon draw hooks unavailable; icon material stays native",t)}
        for((name,install) in listOf<Pair<String,()->Unit>>(
            "NativeSurface" to {NativeSurfaceLive.install(loader)},
            "AppWindowTilt" to {if(Build.VERSION.SDK_INT>=33)AppWindowTilt.install(loader)},
            "DragPreview" to {DragPreviewMaterial.install(loader)},
            "Folders" to {FolderMaterialHook.install(loader)},
            "LiftedBackdrop" to {LiftedBackdrop.install(loader)},
            "MultiIcons" to {MultiIconMaterialHook.install(loader)},
            "Dock" to {DockMaterial.install(loader)},
            "Transition" to {TransitionCapture.install(loader)},
            "ForeignDraw" to {ForeignDraw.install(loader)},
            "PhotoWidget" to {PhotoWidgetMaterial.install(loader)}
        ))try {
            install()
            GlassLogger.i("Compat","$name setup completed")
        }catch(t:Throwable){GlassLogger.e("Compat","$name setup failed; remaining features continue",t)}
        // Carry the source view through native asynchronous icon preparation.
        // The anchor belongs to this load request, never to a global last click.
        val modernLoader=HookReflection.findClassIfExists("com.android.launcher3.anim.iconsurfacemanager.loader.IconDrawableLoader",loader)
        val iconLoader=modernLoader ?: HookReflection.findClassIfExists("com.android.launcher3.anim.iconsurfacemanager.IconSurfaceRecord",loader)
        val loadMethods=if(modernLoader!=null)listOf("getIconResultForAsync","getIconResult","loadIcon")else listOf("onIconLoaded")
        if(iconLoader!=null)for(method in loadMethods) {
            ModuleHooks.hookAllMethods(iconLoader,method,object:HookCallback(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    val source=param.args.filterIsInstance<View>().firstOrNull {view ->
                        view.tag!=null && !view.javaClass.name.contains("Floating")
                    } ?: return
                    param.setObjectExtra("previousSource",loadingView.get());param.setObjectExtra("materialSource",source)
                    loadingView.set(source)
                }
                override fun afterHookedMethod(param:MethodHookParam){
                    val source=param.getObjectExtra("materialSource") as? View ?: return
                    try {
                        val result=param.result
                        val values=ArrayList<Any?>()
                        values.add(result)
                        if(result!=null)for(field in result.javaClass.declaredFields) {
                            if(java.lang.reflect.Modifier.isStatic(field.modifiers))continue
                            if(Drawable::class.java.isAssignableFrom(field.type) || Bitmap::class.java.isAssignableFrom(field.type)) {
                                field.isAccessible=true;values.add(field.get(result))
                            }
                        }
                        for(value in values)when(value){
                            is Drawable -> {
                                hosts[value]=WeakReference(source)
                                rememberLogoPackage(value,source.tag)
                                raw(value)?.let {bitmap -> anchors[bitmap]=anchor(source,Rect(0,0,bitmap.width,bitmap.height))}
                            }
                            is Bitmap -> anchors[value]=anchor(source,Rect(0,0,value.width,value.height))
                        }
                    }catch(_:Throwable){}
                    finally {loadingView.set(param.getObjectExtra("previousSource") as? View)}
                }
            })
        }
        // Adapt PLE's floating-background principle: wrap the native ClipIconView
        // background while preserving native draw, clipping and motion.
        for(name in listOf("com.android.launcher3.views.ClipIconView","com.android.launcher3.views.OplusClipIconView")) {
            val cls=HookReflection.findClassIfExists(name,loader) ?: continue
            ModuleHooks.hookAllMethods(cls,"draw",object:HookCallback(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    if(!PrefsHelper.enabled)return
                    val view=param.thisObject as? View ?: return
                    val background=try {HookReflection.getObjectField(view,"mBackground") as? Drawable}catch(_:Throwable){null} ?: return
                    if(background is FloatingBackground)return
                    var parent=view.parent as? View
                    var source:View?=null
                    repeat(8){
                        val current=parent ?: return@repeat
                        val candidate=try {HookReflection.getObjectField(current,"mOriginalIcon") as? View}catch(_:Throwable){null}
                        if(candidate!=null)source=candidate
                        parent=current.parent as? View
                    }
                    val owner=source ?: return
                    val original=try {HookReflection.callMethod(owner,"getIcon") as? Drawable}catch(_:Throwable){null} ?: return
                    val previous=floatingMaterials[view]
                    val material=if(previous!=null && previous.source===original && previous.native===background &&
                        previous.palette==PrefsHelper.iconPalette && previous.revision==revision)previous.material
                    else (snapshot(original,true,owner) ?: return).also {
                        floatingMaterials[view]=FloatingMaterial(original,background,PrefsHelper.iconPalette,revision,it)
                    }
                    param.setObjectExtra("nativeBackground",background)
                    HookReflection.setObjectField(view,"mBackground",FloatingBackground(background,material,view))
                }
                override fun afterHookedMethod(param:MethodHookParam){
                    val background=param.getObjectExtra("nativeBackground") as? Drawable ?: return
                    HookReflection.setObjectField(param.thisObject,"mBackground",background)
                }
            })
            // Probe: an explicitly declared callback (not the shared hook{} helper).
            ModuleHooks.hookAllMethods(cls,"drawInternal",object:HookCallback(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    val drawable=param.thisObject as? Drawable ?: return
                    val bm=try {HookReflection.getObjectField(drawable,"mBitmap") as? Bitmap}catch(_:Throwable){null}
                    CompatTrace.event("drawInternalExplicit:${drawable.javaClass.simpleName}:${bm?.width}x${bm?.height}")
                }
            })
        }
        val previewManager=HookReflection.findClassIfExists("com.android.launcher3.folder.PreviewItemManager",loader)
        if(previewManager!=null)ModuleHooks.hookAllMethods(previewManager,"draw",object:HookCallback(){
            override fun beforeHookedMethod(param:MethodHookParam){
                if(!PrefsHelper.enabled || !FeaturePolicy.icons || recording.get()==true ||
                    param.args.firstOrNull() !is Canvas)return
                val owner=NativeIconAccess.field(param.thisObject,"mIcon") as? View ?: return
                // Native folder tiles are recorded into a Drawable's RenderNode, without a
                // BubbleTextView draw scope. Queue their cold hardware bitmaps with the folder.
                param.setObjectExtra("priorPreviewOwner",folderPreviewOwner.get())
                param.setObjectExtra("previewOwnerSet",true)
                folderPreviewOwner.set(owner)
            }
            override fun afterHookedMethod(param:MethodHookParam){
                if(param.getObjectExtra("previewOwnerSet")==true)
                    folderPreviewOwner.set(param.getObjectExtra("priorPreviewOwner") as? View)
            }
        })
        if(previewManager!=null)ModuleHooks.hookAllMethods(previewManager,"drawPreviewItem",object:HookCallback(){
            override fun beforeHookedMethod(param:MethodHookParam){
                if(!PrefsHelper.enabled || recording.get()==true)return
                val params=param.args.getOrNull(1) ?: return
                val owner=try {HookReflection.getObjectField(param.thisObject,"mIcon") as? View}catch(_:Throwable){null}
                bindPreviewItem(params,owner)
            }
        })
        val stacked=HookReflection.findClassIfExists("com.android.launcher3.folder.big.stacked.StackedDrawable",loader)
        if(stacked!=null)ModuleHooks.hookAllMethods(stacked,"draw",object:HookCallback(){
            override fun beforeHookedMethod(param:MethodHookParam){
                if(!PrefsHelper.enabled || recording.get()==true)return
                val drawable=param.thisObject as? Drawable ?: return
                bindPreviewContainer(drawable,host(drawable))
            }
        })
        val preview=HookReflection.findClassIfExists("com.android.launcher3.folder.FolderPreviewDrawable",loader)
        if(preview!=null)ModuleHooks.hookAllMethods(preview,"draw",object:HookCallback(){
            @Suppress("DEPRECATION")
            override fun beforeHookedMethod(param:MethodHookParam){
                if(!PrefsHelper.enabled || recording.get()==true)return
                val canvas=param.args.firstOrNull() as? Canvas ?: return
                val prior=previewTransform.get()
                val matrix=PreviewCoordinates.matrix(canvas,previewCanvas.get(),prior)
                param.setObjectExtra("priorPreviewTransform",prior)
                param.setObjectExtra("priorPreviewCanvas",previewCanvas.get())
                param.setObjectExtra("previewTransformSet",true)
                param.setObjectExtra("priorFolderPreview",folderPreview.get())
                param.setObjectExtra("priorPreviewPage",previewPage.get())
                folderPreview.set(true)
                previewTransform.set(matrix)
                previewCanvas.set(canvas)
                try {
                    val drawable=param.thisObject as? Drawable ?: return
                    val owner=host(drawable) ?: folderPreviewOwner.get() ?: return
                    val snapshot=TransitionCapture.captures(canvas)
                    if(canvas.isHardwareAccelerated && !snapshot && Looper.myLooper()==Looper.getMainLooper()){
                        val page=previewPages.getOrPut(drawable,::PreviewPagePose)
                        if(page.update(matrix) && NativeIconAccess.call(owner,"isScrolling")!=true)
                            owner.rootView.postInvalidateOnAnimation()
                        previewPage.set(page)
                    }else previewPage.remove()
                    val old=previews[drawable]
                    // Native page transforms advance independently. Only its wallpaper nodes need new samples.
                    if(old==null || old.revision!=revision || returnedPreviewOwners.remove(owner)==true || snapshot){
                        bindPreviewContainer(drawable,owner)
                        HookReflection.setBooleanField(drawable,"mInvalid",true)
                        previews[drawable]=PreviewStamp(revision,null,0,0)
                    } else if(NativeIconAccess.field(drawable,"mInvalid")==true){
                        bindPreviewContainer(drawable,owner)
                    }
                }catch(t:Throwable){GlassLogger.e("MaterialEngine","Preview material refresh failed",t)}
            }
            override fun afterHookedMethod(param:MethodHookParam){
                if(param.getObjectExtra("previewTransformSet")==true){
                    previewTransform.set(param.getObjectExtra("priorPreviewTransform") as? Matrix)
                    previewCanvas.set(param.getObjectExtra("priorPreviewCanvas") as? Canvas)
                    folderPreview.set(param.getObjectExtra("priorFolderPreview") as? Boolean)
                    previewPage.set(param.getObjectExtra("priorPreviewPage") as? PreviewPagePose)
                }
            }
        })
        // Change only icon material inputs. Stock setDrawable/onDraw, corner
        // extensions, app-window morphing, visibility and completion stay native.
        val floating=HookReflection.findClassIfExists("com.android.launcher3.anim.floatingdrawable.IconDrawableView",loader)
        if(floating!=null)ModuleHooks.hookAllMethods(floating,"setDrawable",hook {param ->
            GlassLogger.i("MaterialEngine","Native setDrawable: ${param.args.firstOrNull()?.javaClass?.name}")
            val original=param.args.firstOrNull() as? Drawable ?: return@hook
            // A multi-icon launch/return floats a snapshot of the whole
            // composed view, already with its plate and items. Extracting an
            // icon from it stretched the items onto a dark plate.
            if(TransitionCapture.isViewCapture(original)){
                // OEM setDrawable replaces a hardware Bitmap in this SAME
                // BitmapDrawable with a software copy. Its scene must follow
                // drawable identity, not the discarded Bitmap wrapper.
                TransitionCapture.rememberDrawable(original)
                return@hook
            }
            val material=snapshot(original) ?: return@hook
            param.args[0]=material
            if(param.args.getOrNull(1) is Drawable)param.args[1]=ColorDrawable(Color.TRANSPARENT)
            if(param.args.getOrNull(2) is Drawable)param.args[2]=material.constantState?.newDrawable()?.also {nativeDrawables[it]=true} ?: material
        })
        GlassLogger.i("MaterialEngine","Next engine installed: native transitions, leased live icon material")
    }

    /** Host scope: registers the view and binds special (clock/calendar) drawables. */
    private fun installIconHostHooks(loader:ClassLoader) {
        for(name in listOf("com.android.launcher3.BubbleTextView","com.android.launcher3.OplusBubbleTextView","com.android.launcher3.folder.big.BigFolderItemIcon","com.android.launcher3.folder.FolderIcon","com.android.launcher3.folder.FlexibleFolderIcon")) {
            val cls=HookReflection.findClassIfExists(name,loader)
            CompatTrace.note("hostClass:$name") {
                if(cls==null)"Icon host class absent: $name"
                else "Icon host class $name draw=${
                    cls.declaredMethods.count {it.name=="draw" || it.name=="onDraw"}
                }"
            }
            cls ?: continue
            for(method in listOf("draw","onDraw"))ModuleHooks.hookAllMethods(cls,method,object:HookCallback(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    val view=param.thisObject as? View
                    if(view!=null){
                        CompatTrace.event("onDraw:${view.javaClass.simpleName}:${view.width}x${view.height}")
                        registerLiveView(view)
                        bindSpecialView(view)
                        // Probe each view once: the drawable class decides
                        // whether any installed draw hook can run at all.
                        if(probedViews.put(view,true)==null)
                            traceIconDrawable(view,runCatching {NativeIconAccess.call(view,"getIcon") as? Drawable}.getOrNull())
                    }
                    param.setObjectExtra("priorMaterialHost",drawingView.get());drawingView.set(view)
                }
                override fun afterHookedMethod(param:MethodHookParam){drawingView.set(param.getObjectExtra("priorMaterialHost") as? View)}
            })
        }
    }

    private val iconDrawableNames=setOf(
        "com.oplus.icons.OplusFastBitmapDrawable",
        "com.android.launcher3.icons.FastBitmapDrawable",
        "com.android.launcher3.icons.ThemedIconDrawable",
        "com.android.launcher3.icons.OplusThemedIconDrawable")
    private val discoveredDrawables=java.util.Collections.synchronizedSet(HashSet<Class<*>>())
    private val tracedHosts=java.util.Collections.synchronizedSet(HashSet<Class<*>>())
    private val probedViews=java.util.Collections.synchronizedMap(WeakHashMap<View,Boolean>())
    private const val DISCOVERY_LIMIT=8

    private fun traceIconDrawable(view:View,icon:Drawable?) {
        icon ?: return
        if(tracedHosts.add(view.javaClass))CompatTrace.host(view,icon)
        discoverIconDrawable(view,icon)
    }

    private fun desktopHost(view:View):Boolean = desktopHosts.getOrPut(view) {computeDesktopHost(view)}
    private val desktopHosts=java.util.Collections.synchronizedMap(WeakHashMap<View,Boolean>())

    private fun computeDesktopHost(view:View):Boolean {
        var node=view.parent as? View
        repeat(13) {
            val current=node ?: return false
            val name=current.javaClass.simpleName
            if(name.contains("Workspace") || name.contains("Hotseat"))return true
            if(name.contains("FolderPagedView") || name.contains("DragView"))return false
            node=current.parent as? View
        }
        return false
    }

    /**
     * A new OEM build can draw workspace icons with its own Drawable subclass.
     * Styling only the known Flux classes would leave every icon native on such
     * a build while folders, the dock and widgets keep their glass. Attach to
     * the unknown class's own draw entry once, with the generic extractor; a
     * failed extraction still returns the native icon.
     */
    private fun discoverIconDrawable(view:View,icon:Drawable?) {
        icon ?: return
        val type=icon.javaClass
        if(type.name in iconDrawableNames)return
        // OEM morph/fancy icons render through their own native controller;
        // an extracted plate would draw a second, wrong material over it.
        if(type.name.contains("fancyicon") || type.name.endsWith("IconFancyDrawable")) {
            if(discoveredDrawables.add(type))CompatTrace.note("discover-native:${type.name}") {
                "Native-rendered icon drawable ${type.name} left to its OEM controller"
            }
            return
        }
        if(!discoveredDrawables.add(type))return
        if(discoveredDrawables.size>DISCOVERY_LIMIT)return
        if(!desktopHost(view))return
        val method=try {type.getDeclaredMethod("draw",Canvas::class.java)}catch(_:Throwable){null}
        if(method==null) {
            CompatTrace.note("discover-skip:${type.name}") {
                "Unknown desktop icon drawable ${type.name} has no own draw(Canvas); kept native"
            }
            return
        }
        try {
            ModuleHooks.hookMethod(method,object:HookCallback(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    if(!PrefsHelper.enabled || !FeaturePolicy.icons || recording.get()==true)return
                    val drawable=param.thisObject as? Drawable ?: return
                    val canvas=param.args.firstOrNull() as? Canvas ?: return
                    if(drawable.bounds.isEmpty)return
                    try {if(drawMaterial(drawable,canvas,drawable.bounds))param.result=null}
                    catch(t:Throwable){if(preparationFailures.add(t.javaClass.name+":"+t.message))
                        GlassLogger.e("Compat","Unknown icon drawable material failed",t)}
                }
            })
            CompatTrace.note("discover:${type.name}") {
                "Unknown desktop icon drawable ${type.name} styled through its own draw(Canvas)"
            }
        } catch(t:Throwable) {
            GlassLogger.e("Compat","Cannot hook ${type.name}.draw",t)
        }
    }

    /** The actual icon material: every native Flux/themed plate class this build has. */
    private fun installIconDrawHooks(loader:ClassLoader) {
        for(name in listOf("com.oplus.icons.OplusFastBitmapDrawable","com.android.launcher3.icons.FastBitmapDrawable","com.android.launcher3.icons.ThemedIconDrawable","com.android.launcher3.icons.OplusThemedIconDrawable")) {
            val cls=HookReflection.findClassIfExists(name,loader)
            CompatTrace.note("drawable:$name") {
                if(cls==null)"Icon drawable absent: $name"
                else "Icon drawable $name drawInternal=${cls.declaredMethods.count {it.name=="drawInternal"}}"
            }
            cls ?: continue
            // Native drag previews draw their live materials first; the native
            // snapshot (badges, labels, dots) then draws on top, also when the
            // module was switched off after the preview had been recorded.
            ModuleHooks.hookAllMethods(cls,"drawInternal",object:HookCallback(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    val drawable=param.thisObject as? Drawable ?: return
                    if(recording.get()==true || !DragPreviewMaterial.isPreview(drawable))return
                    val canvas=param.args.firstOrNull() as? Canvas ?: return
                    val bounds=param.args.getOrNull(1) as? Rect ?: drawable.bounds
                    try {DragPreviewMaterial.replay(drawable,canvas,bounds,if(PrefsHelper.enabled)host(drawable)else null)}
                    catch(t:Throwable){if(preparationFailures.add(t.javaClass.name+":"+t.message))GlassLogger.e("MaterialEngine","Drag preview material failed",t)}
                }
            })
            ModuleHooks.hookAllMethods(cls,"drawInternal",hook {param ->
                val drawable=param.thisObject as? Drawable ?: return@hook
                internalHookCalls.incrementAndGet()
                runCatching {
                    val bm=HookReflection.getObjectField(drawable,"mBitmap") as? Bitmap
                    CompatTrace.event("drawInternal:${drawable.javaClass.simpleName}:${bm?.width}x${bm?.height}")
                }
                if(DragPreviewMaterial.isPreview(drawable))return@hook
                // Keep the 16.6.8 cover's native clipping/shine. Replace its
                // base bitmap below, leaving independent sub-layer motion intact.
                if(name=="com.oplus.icons.OplusFastBitmapDrawable" && Oxygen16IconSupport.background(drawable)!=null)return@hook
                val canvas=param.args.firstOrNull() as? Canvas ?: return@hook
                val bounds=param.args.getOrNull(1) as? Rect ?: drawable.bounds
                if(drawMaterial(drawable,canvas,bounds))param.result=null
            })
            CompatTrace.note("hooked:$name") {"Icon draw hook installed on $name"}
            // Some builds never enter the drawInternal hook (it appears to be
            // devirtualised into draw on the pad's 16.6.17 launcher). draw(Canvas)
            // is still reached, so after a short probe without any drawInternal
            // callback, render the material here instead, with the same
            // translation/scale the stock FastBitmapDrawable.draw applies.
            ModuleHooks.hookAllMethods(cls,"draw",object:HookCallback(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    val drawable=param.thisObject as? Drawable ?: return
                    val bm=try {HookReflection.getObjectField(drawable,"mBitmap") as? Bitmap}catch(_:Throwable){null}
                    CompatTrace.event("draw:${drawable.javaClass.simpleName}:${bm?.width}x${bm?.height}")
                    val calls=drawEntryCalls.incrementAndGet()
                    if(!drawEntryFallback && internalHookCalls.get()==0L && calls>=30L){
                        drawEntryFallback=true
                        CompatTrace.note("drawEntryFallback") {
                            "drawInternal hook was not entered for $calls draw(Canvas) calls; rendering icon material at the draw(Canvas) entry"
                        }
                        runCatching { invalidateActiveIcons() }
                    }
                    if(!drawEntryFallback || !PrefsHelper.enabled || recording.get()==true || drawEntryActive.get()==true)return
                    val canvas=param.args.firstOrNull() as? Canvas ?: return
                    drawEntryActive.set(true)
                    try {
                        if(renderAtDrawEntry(drawable,canvas))param.result=null
                    }catch(t:Throwable){
                        if(preparationFailures.add(t.javaClass.name+":"+t.message))GlassLogger.e("MaterialEngine","Draw-entry material failed",t)
                    }finally{drawEntryActive.set(false)}
                }
            })
        }
    }
    private val internalHookCalls=java.util.concurrent.atomic.AtomicLong()
    private val drawEntryCalls=java.util.concurrent.atomic.AtomicLong()
    @Volatile private var drawEntryFallback=false
    private val drawEntryActive=ThreadLocal<Boolean>()
    /** Mirror FastBitmapDrawable.draw(canvas): translate, optional press scale, material, badge, sub-layer. */
    private fun renderAtDrawEntry(drawable:Drawable,canvas:Canvas):Boolean {
        val bounds=Rect(drawable.bounds)
        if(bounds.isEmpty)return false
        val tx=try{HookReflection.getFloatField(drawable,"mTransX")}catch(_:Throwable){0f}
        val ty=try{HookReflection.getFloatField(drawable,"mTransY")}catch(_:Throwable){0f}
        val scale=try{HookReflection.getFloatField(drawable,"mScale")}catch(_:Throwable){1f}
        val save=canvas.save()
        var handled=false
        try {
            if(tx!=0f || ty!=0f)canvas.translate(tx,ty)
            if(scale!=1f && scale>0f)canvas.scale(scale,scale,bounds.exactCenterX(),bounds.exactCenterY())
            handled=drawMaterial(drawable,canvas,bounds)
            if(handled){
                val badge=try{HookReflection.getObjectField(drawable,"mBadge") as? Drawable}catch(_:Throwable){null}
                val show=try{HookReflection.getBooleanField(drawable,"mIsShowBadge")}catch(_:Throwable){false}
                if(show && badge!=null)runCatching{badge.draw(canvas)}
                val sub=try{HookReflection.getObjectField(drawable,"mSubLayerBitmap") as? Bitmap}catch(_:Throwable){null}
                if(sub!=null)runCatching{HookReflection.callMethod(drawable,"drawSubLayerInternal",canvas,bounds)}
            }
        } finally {canvas.restoreToCount(save)}
        return handled
    }

    internal fun bindSpecialView(view:View){
        if(PrefsHelper.enabled && recording.get()!=true)SpecialIconSupport.bind(view,{recording.get()==true}) {icon,canvas ->
            drawMaterial(icon,canvas,icon.bounds)
        }
    }
    internal fun bindContextView(view:View){
        bindSpecialView(view)
        // A cluster can mix app items with pinned shortcuts. Both can use
        // drawables with a native shape outside their cached bitmap.
        val type=view.tag?.let {NativeIconAccess.field(it,"itemType") as? Number}?.toInt()
        if(view.tag!=null && type!=0 && type!=1 && type!=6)return
        val icon=NativeIconAccess.call(view,"getIcon") as? Drawable ?: return
        // Standalone clocks/calendars have their own dynamic renderer. Their
        // shortcut buttons can share the same package but still need the fallback.
        if(type==0 && SpecialIconSupport.packageOf(icon)!=null)return
        if(contextualHosts[icon]?.get()===view)return
        hosts[icon]=WeakReference(view)
        registerLiveView(view)
        val reference=WeakReference(view)
        contextualHosts[icon]=reference
        SpecialIconSupport.bindContext(icon,{recording.get()==true}) {drawable,canvas ->
            val owner=reference.get()
            FeaturePolicy.icons && owner!=null && (drawMaterial(drawable,canvas,drawable.bounds) ||
                drawContextualIcon(drawable,canvas,owner))
        }
    }

    private val contextualHosts=WeakHashMap<Drawable,WeakReference<View>>()
    private data class ContextualIcon(val width:Int,val height:Int,val source:Bitmap)
    private val contextualIcons=WeakHashMap<Drawable,ContextualIcon>()
    /** Shortcut drawables can keep the circle outside mBitmap; capture that layer too. */
    private fun drawContextualIcon(drawable:Drawable,canvas:Canvas,view:View):Boolean {
        if(!PrefsHelper.enabled || !mayStyle(drawable,view))return false
        val bounds=drawable.bounds
        if(bounds.isEmpty || drawable is ColorDrawable)return false
        val source=contextualIcons[drawable]?.takeIf {it.width==bounds.width() && it.height==bounds.height()}?.source
            ?: run {
                val node=RenderNode("CherryPick.shortcutSource")
                node.setPosition(0,0,bounds.width(),bounds.height())
                val previous=recording.get();recording.set(true)
                try {
                    val target=node.beginRecording(bounds.width(),bounds.height())
                    try {target.translate(-bounds.left.toFloat(),-bounds.top.toFloat());drawable.draw(target)}finally{node.endRecording()}
                    val hardware=HookReflection.callStaticMethod(HardwareRenderer::class.java,"createHardwareBitmap",node,bounds.width(),bounds.height()) as? Bitmap
                        ?: return false
                    val result=try {hardware.copy(Bitmap.Config.ARGB_8888,false)}finally{hardware.recycle()}
                    result?.also {contextualIcons[drawable]=ContextualIcon(bounds.width(),bounds.height(),it)} ?: return false
                }finally{recording.set(previous);node.discardDisplayList()}
            }
        val parts=IconBitmapProcessor.getOrProcess(source) ?: return false
        val a=anchor(view,Rect(0,0,source.width,source.height))
        render(canvas,bounds,IconLogoTransform.apply(parts,logoPlacement(drawable,view)),a,wallpaper(a),
            christmasIdentity=christmasIdentity(drawable,view,parts.glyphBitmap))
        return true
    }
}
