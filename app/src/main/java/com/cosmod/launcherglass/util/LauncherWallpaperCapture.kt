package com.cosmod.launcherglass.util

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import com.cosmod.launcherglass.bridge.HookReflection
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import android.os.SystemClock
import android.app.WallpaperManager
import com.cosmod.launcherglass.xposed.PrefsHelper
import com.cosmod.launcherglass.ui.SettingsProvider
import java.lang.reflect.Method

/** One-shot use of the launcher's native behind-window bitmap factory. */
object LauncherWallpaperCapture {
    private data class CaptureApi(val type: Class<*>,val callback: Class<*>,val frameMethod: String,
        val start: Method,val stop: Method)
    private var captureApi: CaptureApi? = null
    private var apiResolved = false

    private fun isValidCaptureClass(type: Class<*>?): Boolean {
        if (type == null) return false
        val hasConstructor = type.declaredConstructors.any { c ->
            c.parameterTypes.size == 2 &&
                Context::class.java.isAssignableFrom(c.parameterTypes[0]) &&
                c.parameterTypes[1].name.contains("SurfaceControl")
        }
        if (!hasConstructor) return false

        return LauncherMethodResolver.wallpaperFactory(type,Bitmap::class.java)!=null
    }

    private fun findCaptureClass(context: Context): Class<*>? {
        val loader = context.classLoader

        // 1. Resolve from MaterialBlurAnimHelper factory field
        try {
            val helperClass = HookReflection.findClassIfExists(
                "com.android.launcher3.uioverrides.states.blurdrawable.MaterialBlurAnimHelper", loader
            )
            if (helperClass != null) {
                for (field in helperClass.declaredFields) {
                    if (field.name == "mStaticWallpaperBlurFactory" || field.name.endsWith("Factory", ignoreCase = true)) {
                        val cls = field.type
                        if (isValidCaptureClass(cls)) return cls
                    }
                }
            }
        } catch (_: Throwable) {}

        // 2. Resolve from ClockWallpaperObserver factory field
        try {
            val clockClass = HookReflection.findClassIfExists(
                "com.android.launcher3.inspirationclock.ClockWallpaperObserver", loader
            )
            if (clockClass != null) {
                for (field in clockClass.declaredFields) {
                    if (field.name.contains("Factory", ignoreCase = true)) {
                        val cls = field.type
                        if (isValidCaptureClass(cls)) return cls
                    }
                }
            }
        } catch (_: Throwable) {}

        // 3. Known obfuscated candidates across ColorOS launcher builds (e.g. un.c on 17.3.12, tn.c on 17.3.9)
        for (name in listOf("un.c", "tn.c", "vn.c", "wn.c", "sn.c", "rn.c")) {
            try {
                val cls = HookReflection.findClassIfExists(name, loader) ?: continue
                if (isValidCaptureClass(cls)) return cls
            } catch (_: Throwable) {}
        }
        return null
    }

    @Synchronized private fun api(context: Context): CaptureApi? {
        if(apiResolved)return captureApi
        apiResolved=true
        return try {
            val type = findCaptureClass(context) ?: error("Wallpaper factory class unavailable")
            val methods=LauncherMethodResolver.wallpaperFactory(type,Bitmap::class.java)
                ?: error("Wallpaper subscription API ambiguous or unavailable")
            val start=methods.subscribe
            val callback=start.parameterTypes[0]
            val frame=methods.frame
            val stop=methods.release
            start.isAccessible=true;stop.isAccessible=true
            CaptureApi(type,callback,frame.name,start,stop).also {
                captureApi=it
                GlassLogger.i("WallpaperCapture","Native capture: ${type.name}.${start.name} -> ${callback.name}.${frame.name}, release=${stop.name}")
            }
        } catch(t:Throwable) {
            GlassLogger.i("WallpaperCapture","Native capture API unavailable on this launcher: ${t.message}")
            null
        }
    }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var window: WeakReference<View>? = null
    private var focusListener:android.view.ViewTreeObserver.OnWindowFocusChangeListener?=null
    @Volatile private var motionFactory: Any? = null
    private var motionState = WallpaperMotionState()
    @Volatile private var motionEpoch = 0L
    private val frameBusy = AtomicBoolean(false)
    @Volatile private var lastFrameMs = 0L
    private var watchStartedMs = 0L
    private var surfaceRetries = 0
    private val captureGate = WallpaperCaptureGate()
    @Volatile private var gateInitialized = false
    internal val captureEpoch get() = captureGate.epoch
    internal val canCapture: Boolean get() {
        // A launcher process can start while the phone is already locked,
        // without ever receiving SCREEN_OFF itself.
        if (!gateInitialized && WallpaperHelper.appContext != null) synchronized(captureGate) {
            if (!gateInitialized) {
                if (keyguardLocked()) {
                    captureGate.screenOff()
                    captureGate.screenOn(locked = true)
                }
                gateInitialized = true
            }
        }
        return captureGate.ready()
    }
    // isKeyguardLocked is a synchronous binder call into system_server, and this is asked
    // on every home frame while waiting for the unlock - exactly when system_server is
    // busiest: an off-CPU profile of the launcher's main thread showed three of these calls
    // inside the first 25 ms after an unlock, ~1 ms each. One answer serves 40 ms; a stale
    // "locked" only delays the capture by that much. Errors still count as locked.
    private var keyguardAtMs = -1L
    private var keyguardValue = true
    private fun keyguardLocked(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (keyguardAtMs >= 0 && now - keyguardAtMs < 40) return keyguardValue
        keyguardValue = try {
            (WallpaperHelper.appContext?.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)
                ?.isKeyguardLocked ?: true
        } catch (_: Throwable) { true }
        keyguardAtMs = now
        return keyguardValue
    }
    internal fun acceptsCapture(epoch: Long) = captureGate.accepts(epoch)

    fun onScreenOff() {
        gateInitialized = true
        captureGate.screenOff()
        GlassLogger.i("WallpaperCapture","Screen off -> pause capture")
        stopMotionWatch()
    }
    fun prepareUnlock() {
        gateInitialized = true
        captureGate.screenOn(keyguardLocked())
        surfaceRetries=0
        resumeOnHomeFrame()
    }
    fun onUserPresent() {
        gateInitialized = true
        captureGate.userPresent()
        resumeOnHomeFrame()
    }

    private fun resumeOnHomeFrame() {
        val root = window?.get() ?: return
        fun homeVisible(): Boolean = window?.get() === root && root.isAttachedToWindow &&
            root.isShown && root.hasWindowFocus() && !keyguardLocked() &&
            ((root.context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isInteractive == true)
        if (!PrefsHelper.enabled || canCapture || !homeVisible()) return
        val ticket = captureGate.homeVisible() ?: return
        fun complete() {
            if (!captureGate.homeFrameSubmitted(ticket, homeVisible())) return
            GlassLogger.i("WallpaperCapture", "Unlocked launcher frame ready")
            com.cosmod.launcherglass.xposed.DesktopOffsets.onUnlocked(root)
            com.cosmod.launcherglass.xposed.DesktopCells.onUnlocked(root)
            if (!LiveBlurEngine.isResumed) LiveBlurEngine.onActivityResumed()
            startMotionWatch()
            WallpaperHelper.onHomeWallpaperVisible(motionFactory != null)
        }
        // Focus can be delivered while the fingerprint transition is still
        // presenting its last lock-screen buffer. Wait for fresh home draws.
        val observer = root.viewTreeObserver
        if (root.isHardwareAccelerated && observer.isAlive) {
            observer.registerFrameCommitCallback {
                root.postOnAnimation {
                    val currentObserver = root.viewTreeObserver
                    if (captureEpoch != ticket || !homeVisible() || !currentObserver.isAlive) complete()
                    else {
                        currentObserver.registerFrameCommitCallback { main.post { complete() } }
                        root.invalidate()
                    }
                }
            }
            root.invalidate()
            // Some OEM builds omit the commit callback when the window did
            // not get a new surface buffer. Only the same visible home can finish.
            main.postDelayed({ complete() }, 120L)
        } else {
            root.postOnAnimation { complete() }
        }
    }
    private val settleCheck = object : Runnable {
        override fun run() {
            if (motionFactory == null) return
            val now = SystemClock.uptimeMillis()
            if ((!wantsSharedMotion() && !wantsDockMotion()) ||
                (PrefsHelper.idlePause && !LiveBlurEngine.isDockFlightActive && motionState.isSettled(now)) ||
                (now - watchStartedMs > 2500L && lastFrameMs < watchStartedMs)) {
                stopMotionWatch()
            } else main.postDelayed(this, 100L)
        }
    }

    private fun wantsSharedMotion(): Boolean = PrefsHelper.enabled && PrefsHelper.backdropEnabled &&
        PrefsHelper.blurMode == SettingsProvider.BLUR_MODE_LIVE &&
        (!LiveBlurEngine.isWorkspaceBlurSuspended || PrefsHelper.drawerBlurEnabled) &&
        ((LiveBlurEngine.isResumed && !LiveBlurEngine.isAppLaunchInProgress) ||
            com.cosmod.launcherglass.xposed.NativeSurfaceLive.active)

    internal fun canSampleShared(): Boolean = wantsSharedMotion() && !LiveBlurEngine.freezeAnimationWallpaper

    internal fun wantsDockMotion(): Boolean = PrefsHelper.backdropEnabled &&
        com.cosmod.launcherglass.xposed.DockMaterial.liveBlurEnabled() && !LiveBlurEngine.isWorkspaceBlurSuspended &&
        ((LiveBlurEngine.isResumed && !LiveBlurEngine.isAppLaunchInProgress) || LiveBlurEngine.isDockFlightActive)

    fun setWindow(view: View) {
        if(window?.get()!==view || focusListener==null) {
            if (window?.get() !== view) captureGate.homeHidden()
            window?.get()?.viewTreeObserver?.takeIf {it.isAlive}?.let {old -> focusListener?.let {old.removeOnWindowFocusChangeListener(it)} }
            val weak=WeakReference(view)
            focusListener=android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                if (focused && weak.get() != null) {
                    LiveBlurEngine.onActivityResumed()
                    resumeOnHomeFrame()
                    com.cosmod.launcherglass.xposed.AutoMenuBridge.reconnect()
                    com.cosmod.launcherglass.xposed.PhotoWidgetMaterial.onLauncherFocused()
                } else if (!focused) captureGate.homeHidden()
            }.also {view.viewTreeObserver.addOnWindowFocusChangeListener(it)}
        }
        window = WeakReference(view)
        surfaceRetries = 0
        resumeOnHomeFrame()
        startMotionWatch()
    }
    fun onModuleDisabled(){
        stopMotionWatch()
        window?.get()?.viewTreeObserver?.takeIf {it.isAlive}?.let {observer -> focusListener?.let {observer.removeOnWindowFocusChangeListener(it)}}
        focusListener=null
    }
    fun onModuleEnabled(){if(focusListener==null)window?.get()?.let {setWindow(it)}}

    private fun isReadySurface(surface: Any, context: Context): Boolean {
        if (HookReflection.callMethod(surface, "isValid") != true) return false
        // The OEM factory parses this name without checking substring bounds.
        // A transition can expose a valid placeholder surface with no delimiter.
        val delimiter = try {
            val manager = HookReflection.findClass("com.oplus.posteffect.manager.BlurDrawableManager", context.classLoader)
            if (HookReflection.getStaticIntField(manager, "o") >= 40) '#' else ')'
        } catch (_:Throwable) { null }
        val name=surface.toString()
        return if(delimiter!=null) name.indexOf(delimiter)>=13 else
            name.indexOf('#')>=13 || name.indexOf(')')>=13
    }

    fun stopMotionWatch() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { stopMotionWatch() }
            return
        }
        motionEpoch++
        main.removeCallbacks(settleCheck)
        motionFactory?.let {
            try { captureApi?.stop?.invoke(it,true) } catch (_: Throwable) {}
            GlassLogger.i("WallpaperCapture", "Live wallpaper stopped -> frame capture paused")
        }
        motionFactory = null
        LiveBlurEngine.onWallpaperMotion(false)
    }

    fun startMotionWatch() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { startMotionWatch() }
            return
        }
        val context = WallpaperHelper.appContext ?: return
        if (!canCapture) return
        if (!wantsSharedMotion() && !wantsDockMotion()) return
        val now = SystemClock.uptimeMillis()
        // A static wallpaper needs no frame subscription. During fingerprint
        // unlock the native capture includes lock-screen dimming and zoom.
        // Keep the last clean texture; reload changed content after settling.
        if(!WallpaperHelper.isLiveWallpaper(context))return
        val api=api(context) ?: return
        if (motionFactory != null) {
            motionState.wake(now)
            return
        }
        val root = window?.get() ?: return
        if (!root.isAttachedToWindow) return
        try {
            val impl = HookReflection.callMethod(root, "getViewRootImpl") ?: return
            val surface = HookReflection.callMethod(impl, "getSurfaceControl") ?: return
            if (!isReadySurface(surface, context)) {
                if (surfaceRetries++ < 5) main.postDelayed({ startMotionWatch() }, 100L)
                return
            }
            surfaceRetries = 0
            val type = api.type
            val callback = api.callback
            val epoch = ++motionEpoch
            watchStartedMs = now
            lastFrameMs = 0L
            motionState = WallpaperMotionState().apply { wake(now) }
            val listener = Proxy.newProxyInstance(callback.classLoader, arrayOf(callback)) { proxy, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.firstOrNull()
                    "toString" -> "CosmodWallpaperMotion"
                    api.frameMethod -> {
                        val frame = args?.firstOrNull { it is Bitmap } as? Bitmap
                        val time = SystemClock.uptimeMillis()
                        val sharedFps = if (canSampleShared()) PrefsHelper.liveFps.coerceIn(1, 30) else 0
                        val dockFps = if (wantsDockMotion()) PrefsHelper.dockBlurFps else 0
                        val fps = maxOf(sharedFps, dockFps)
                        if (fps > 0 && canCapture && epoch == motionEpoch && frame != null && !frame.isRecycled &&
                            time - lastFrameMs >= 1000L / fps && frameBusy.compareAndSet(false, true)) {
                            if(lastFrameMs==0L)GlassLogger.i("WallpaperCapture","First motion frame received in ${time-watchStartedMs}ms")
                            lastFrameMs = time
                            try {
                                android.os.Trace.beginSection("CherryPick.retainWallpaperFrame")
                                val copy = try {HardwareBitmapLease.retain(frame)}finally{android.os.Trace.endSection()}
                                if (copy == null) frameBusy.set(false)
                                else WallpaperHelper.processLiveFrame(copy,{canCapture && epoch==motionEpoch}) { signature ->
                                    main.post {
                                        frameBusy.set(false)
                                        if (epoch == motionEpoch && motionFactory != null) {
                                            motionState.observe(signature, SystemClock.uptimeMillis())
                                            if (PrefsHelper.idlePause && !LiveBlurEngine.isDockFlightActive &&
                                                motionState.isSettled(SystemClock.uptimeMillis())) {
                                                stopMotionWatch()
                                            }
                                        }
                                    }
                                }
                            } catch (_: Throwable) { frameBusy.set(false) }
                        }
                        null
                    }
                    else -> null
                }
            }
            val instance = HookReflection.newInstance(type, context, surface)
            motionFactory = instance
            api.start.invoke(instance,listener)
            LiveBlurEngine.onWallpaperMotion(true)
            GlassLogger.i("WallpaperCapture", "Live wallpaper frame capture active")
            main.postDelayed(settleCheck, 100L)
        } catch (t: Throwable) {
            stopMotionWatch()
            GlassLogger.e("WallpaperCapture", "Failed to watch live wallpaper", t)
        }
    }

    fun capture(context: Context): Bitmap? {
        if(!PrefsHelper.backdropEnabled || !canCapture)return null
        val captureTicket = captureEpoch
        if (Looper.myLooper() == Looper.getMainLooper() || !LiveBlurEngine.isResumed ||
            LiveBlurEngine.isAppLaunchInProgress) return null
        val root = window?.get() ?: return null
        val api=api(context) ?: return null
        val finished = AtomicBoolean(false)
        val bitmap = AtomicReference<Bitmap?>()
        val factory = AtomicReference<Any?>()
        val ready = CountDownLatch(1)
        main.post {
            if (finished.get() || !acceptsCapture(captureTicket) || !root.isAttachedToWindow) {
                ready.countDown()
                return@post
            }
            try {
                val impl = HookReflection.callMethod(root, "getViewRootImpl") ?: error("No launcher root")
                val surface = HookReflection.callMethod(impl, "getSurfaceControl") ?: error("No launcher surface")
                if (!isReadySurface(surface, context)) {
                    ready.countDown()
                    return@post
                }
                val type = api.type
                val callback = api.callback
                val listener = Proxy.newProxyInstance(callback.classLoader, arrayOf(callback)) { proxy, method, args ->
                    when (method.name) {
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.firstOrNull()
                        "toString" -> "CosmodWallpaperCapture"
                        api.frameMethod -> {
                            if (!finished.get() && acceptsCapture(captureTicket) && bitmap.get() == null) {
                                val source = args?.firstOrNull { it is Bitmap } as? Bitmap
                                if (source != null && !source.isRecycled) {
                                    val copy = HardwareBitmapLease.retain(source)
                                    if (copy != null && !bitmap.compareAndSet(null, copy)) copy.recycle()
                                    ready.countDown()
                                }
                            }
                            null
                        }
                        else -> null
                    }
                }
                val instance = HookReflection.newInstance(type, context, surface)
                factory.set(instance)
                api.start.invoke(instance,listener)
            } catch (t: Throwable) {
                GlassLogger.e("WallpaperCapture", "Native wallpaper capture failed", t)
                ready.countDown()
            }
        }
        try {
            ready.await(1200L, TimeUnit.MILLISECONDS)
        } finally {
            finished.set(true)
            main.post {
                factory.get()?.let {
                    try { api.stop.invoke(it,true) } catch (_: Throwable) {}
                }
            }
        }
        return bitmap.get()?.let { if (acceptsCapture(captureTicket)) it else { it.recycle(); null } }
    }
}
