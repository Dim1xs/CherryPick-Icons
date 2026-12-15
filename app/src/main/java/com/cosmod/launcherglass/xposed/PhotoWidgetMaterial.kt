package com.cosmod.launcherglass.xposed

import android.appwidget.AppWidgetHostView
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import com.cosmod.launcherglass.bridge.HookCallback
import com.cosmod.launcherglass.bridge.HookReflection
import com.cosmod.launcherglass.bridge.HookRuntime
import com.cosmod.launcherglass.util.GlassLogger
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Wallpaper glass below remote photo content; contour above; no volume. */
internal object PhotoWidgetMaterial {
    private val identities = WeakHashMap<View, ColorDrawable>()
    private val contourIdentities = WeakHashMap<View, Any>()
    private val hosts = WeakHashMap<View, Boolean>()
    private var hostSnapshot: List<WeakReference<View>> = emptyList()
    private var hostsDirty = false
    private var lastWatchMs = 0L

    private fun recordHost(view: View, enabled: Boolean) {
        val previous = hosts.put(view, enabled)
        if (previous != enabled) hostsDirty = true
    }

    private fun activeHosts(): List<WeakReference<View>> {
        if (hostsDirty) {
            val list = ArrayList<WeakReference<View>>(hosts.size)
            for ((view, enabled) in hosts) if (enabled) list.add(WeakReference(view))
            hostSnapshot = list
            hostsDirty = false
        }
        return hostSnapshot
    }

    internal fun appearanceHosts() = hosts.keys.weakSnapshot()
    internal fun hasBoundContent(host: View): Boolean {
        if (hosts[host] != true) return false
        val child = content(host)
        return child !== host && IconMaterialRenderer.hasBindings(child)
    }

    private data class WidgetReturn(var startAfter: Long, var native: Boolean, var firstDrawAt: Long = -1L)
    private val returns = java.util.Collections.synchronizedMap(WeakHashMap<View, WidgetReturn>())
    private val transitionDraw = ThreadLocal<Boolean>()
    @Volatile private var launchHost: WeakReference<View>? = null
    private const val NATIVE_RETURN_WAIT_MS = 550L
    private const val HOME_RETURN_WAIT_MS = 90L
    private const val RETURN_FADE_MS = 420f

    fun onAppLaunched(source: View?) {
        val host = transitionHost(source)?.takeIf { styled(it, PrefsHelper.widgets) }
        if (host == null && source == null) return
        launchHost = host?.let(::WeakReference)
        if (host != null && returns.remove(host) != null) host.postInvalidateOnAnimation()
    }

    fun onHomeReturned() {
        val host = launchHost?.get()
        launchHost = null
        if (host != null) armReturn(host, HOME_RETURN_WAIT_MS, existing = false, native = false)
        for (ref in activeHosts()) {
            val view = ref.get() ?: continue
            if (hosts[view] == true && !(PrefsHelper.gpuEffects && hasBoundContent(view))) {
                view.postInvalidateOnAnimation()
            }
        }
    }

    private fun armReturn(source: View?, delay: Long, existing: Boolean, native: Boolean) {
        val host = transitionHost(source) ?: return
        if (!styled(host, PrefsHelper.widgets) || !android.animation.ValueAnimator.areAnimatorsEnabled()) return
        val time = SystemClock.uptimeMillis() + delay
        synchronized(returns) {
            val state = returns[host]
            if (state == null) {
                if (existing) return
                returns[host] = WidgetReturn(time, native)
            } else if (native && state.firstDrawAt < 0L) {
                state.native = true
                state.startAfter = if (delay == 0L) minOf(state.startAfter, time) else maxOf(state.startAfter, time)
            }
        }
        if (native && delay == 0L && launchHost?.get() === host) launchHost = null
        host.postInvalidateOnAnimation()
    }

    private fun returnProgress(view: View, canvas: Canvas): Float {
        if (transitionDraw.get() == true || !canvas.isHardwareAccelerated) return 1f
        var needsFrame = false
        val progress = synchronized(returns) {
            val state = returns[view] ?: return 1f
            if (!view.isShown || view.windowVisibility != View.VISIBLE || view.alpha <= .01f ||
                !state.native && !view.hasWindowFocus()
            ) 0f else {
                val now = SystemClock.uptimeMillis()
                needsFrame = true
                if (now < state.startAfter) return@synchronized 0f
                if (state.firstDrawAt < 0L) state.firstDrawAt = now
                ((now - state.firstDrawAt) / RETURN_FADE_MS).coerceIn(0f, 1f).also {
                    if (it >= 1f) returns.remove(view)
                }
            }
        }
        if (needsFrame && progress < 1f) view.postInvalidateOnAnimation()
        return progress * progress * (3f - 2f * progress)
    }

    fun onBackdropChanged() {
        var needsGpuRefresh = false
        for (ref in activeHosts()) {
            val view = ref.get() ?: continue
            if (hosts[view] != true) continue
            if (PrefsHelper.gpuEffects && hasBoundContent(view)) {
                needsGpuRefresh = true
            } else {
                view.postInvalidateOnAnimation()
            }
        }
        if (needsGpuRefresh) IconGlassHook.requestLiveFrame()
    }

    fun onLauncherFocused() {
        synchronized(returns) {
            for ((view, state) in returns) {
                if (!state.native && state.firstDrawAt < 0L && view.hasWindowFocus()) {
                    view.postInvalidateOnAnimation()
                }
            }
        }
    }

    internal fun invalidateAppearanceHost(host: View) {
        content(host).invalidate()
        host.invalidate()
    }

    fun onSettingsChanged(deferRedraw: Boolean = false) {
        PhotoFade.clear()
        if (!deferRedraw) hosts.keys.weakSnapshot().forEach { host ->
            content(host).invalidate()
            host.postInvalidateOnAnimation()
        }
        if (!PrefsHelper.enabled || !PrefsHelper.widgetGlassEnabled) {
            launchHost = null
            returns.clear()
            for ((root, listener) in roots.strongSnapshot()) {
                if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(listener)
            }
            roots.clear()
            stamps.clear()
            hostSnapshot = emptyList()
            hostsDirty = false
            lastWatchMs = 0L
        }
    }

    private fun style(settings: WidgetMaterialSettings): GlassStyle {
        val kyant = if (settings.liquid && Build.VERSION.SDK_INT >= 33) {
            KyantOptics(
                width = settings.width,
                distortion = settings.distortion,
                highlight = 0,
                dispersion = settings.dispersion,
                vibrancy = 100,
            )
        } else null
        val base = GlassStyle(
            liquid = settings.liquid && kyant != null,
            width = settings.width,
            distortion = settings.distortion,
            radius = settings.radius,
            opacity = settings.backgroundTint?.opacity ?: 0,
            filter = settings.effectiveBackdropFilter,
            plateColor = settings.backgroundTint?.color ?: Color.WHITE,
            extendedLens = true,
            kyant = kyant,
            finish = GlassFinish(),
            widgetRefraction = true,
            widgetBackdrop = true,
        )
        if (settings.christmas && Build.VERSION.SDK_INT >= 33) {
            return base.withChristmas(
                PrefsHelper.christmas.copy(
                    blur = settings.radius > 0,
                    blurSize = settings.radius,
                    plateOpacity = settings.backgroundTint?.opacity ?: 0,
                )
            )
        }
        return base
    }

    private val logged = HashSet<String>()
    private data class WidgetType(val photo: Boolean = false, val clock: Boolean = false, val search: Boolean = false)
    private data class PhotoHost(val info: WeakReference<Any>, val type: WidgetType)
    private val photoHosts = WeakHashMap<View, PhotoHost>()
    private val cardClasses = HashMap<Class<*>, Boolean>()
    private val contentPaint = ThreadLocal.withInitial { Paint() }
    private val fallbackTintPaint = ThreadLocal.withInitial { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val elementLayers = WeakHashMap<View, com.cosmod.launcherglass.util.WidgetTextLayer>()
    private val captionLayers = WeakHashMap<View, com.cosmod.launcherglass.util.WidgetTextLayer>()
    private val tintPaint = Paint()

    private fun isCard(view: View) = cardClasses.getOrPut(view.javaClass) {
        generateSequence(view.javaClass as Class<*>?) { it.superclass }.any { it.name == "com.android.launcher3.card.LauncherCardView" }
    }

    fun transitionHost(source: View?): View? {
        var view = source
        repeat(8) {
            val candidate = view ?: return null
            if (candidate is AppWidgetHostView || isCard(candidate) ||
                candidate.javaClass.name.startsWith("com.android.launcher3.inspirationclock.")
            ) return candidate
            view = candidate.parent as? View
        }
        return null
    }

    private val drawMethods = HashSet<java.lang.reflect.Method>()
    private val drawing = ThreadLocal<MutableSet<View>>()
    private val roots = WeakHashMap<View, android.view.ViewTreeObserver.OnPreDrawListener>()
    private val stamps = WeakHashMap<View, Int>()

    private fun content(view: View): View {
        val child = if (view is AppWidgetHostView) view.getChildAt(0)
        else runCatching { NativeIconAccess.call(view, "getSmartView") as? View }.getOrNull()
        // Global Gallery can draw mSnapshot before its smart subtree is laid out.
        return child?.takeIf { it.width > 0 && it.height > 0 } ?: view
    }

    private val noCardBounds = Any()
    private fun transform(host: View, child: View, matrix: Matrix = Matrix(), cardBounds: Any? = noCardBounds) = matrix.apply {
        reset()
        if (child !== host) {
            setTranslate((child.left - host.scrollX).toFloat(), (child.top - host.scrollY).toFloat())
            preConcat(child.matrix)
        }
        if (host !is AppWidgetHostView) try {
            // Match clipSmoothRoundCorner's mask transform, including the OEM
            // press/hover spring, which is not necessarily a View scale property.
            val bounds = (if (cardBounds === noCardBounds) NativeIconAccess.call(host, "getCardBounds") else cardBounds) as? Rect ?: return@apply
            reset()
            if (child !== host) setTranslate(bounds.left.toFloat(), bounds.top.toFloat())
            if (NativeIconAccess.call(host, "hasHoverFlag") == true && child !== host) {
                val manager = NativeIconAccess.call(host, "getFocusFrameAnimManager")
                if (manager != null) {
                    postConcat(
                        HookReflection.callMethod(
                            manager,
                            "getHoverBitmapMatrix",
                            scratchHoverRectF.get()!!.apply { set(bounds) },
                        ) as Matrix
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    private class MethodSlot(val method: java.lang.reflect.Method?)
    private class IconUtilsMethods(val round: java.lang.reflect.Method?, val defaultRound: java.lang.reflect.Method?)
    private class OplusPathBridge(val ctor: java.lang.reflect.Constructor<*>, val addSmoothRoundRect: java.lang.reflect.Method)
    private val smoothPathMethods = WeakHashMap<ClassLoader, MethodSlot>()
    private val customRadiusMethods = WeakHashMap<Class<*>, MethodSlot>()
    private val iconUtilsCache = WeakHashMap<ClassLoader, IconUtilsMethods>()
    private val oplusPathCache = WeakHashMap<ClassLoader, OplusPathBridge?>()
    private val scratchHoverRectF = ThreadLocal.withInitial { RectF() }
    private val scratchSmoothRectF = ThreadLocal.withInitial { RectF() }
    private val scratchAlphaRectF = ThreadLocal.withInitial { RectF() }
    private val scratchFootprintRectF = ThreadLocal.withInitial { RectF() }
    private val scratchLayerRectF = ThreadLocal.withInitial { RectF() }
    private val scratchClipBoundsRectF = ThreadLocal.withInitial { RectF() }
    private val scratchRoundedPath = ThreadLocal.withInitial { Path() }
    private val scratchFootprintPath = ThreadLocal.withInitial { Path() }
    private val scratchClipPath = ThreadLocal.withInitial { Path() }
    private val scratchOutline = ThreadLocal.withInitial { Outline() }

    private fun smoothPathMethod(loader: ClassLoader): java.lang.reflect.Method? {
        smoothPathMethods[loader]?.let { return it.method }
        val method = runCatching {
            HookReflection.findMethodBestMatch(
                HookReflection.findClass("com.android.launcher3.util.SmoothRoundedManager", loader),
                "createSmoothPath",
                Path::class.java, RectF::class.java,
                Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                Path.Direction::class.java,
            ).apply { isAccessible = true }
        }.getOrNull()
        smoothPathMethods[loader] = MethodSlot(method)
        return method
    }

    private fun isRoundIconUtils(loader: ClassLoader): Boolean {
        val methods = iconUtilsCache[loader] ?: run {
            val cls = HookReflection.findClassIfExists("com.android.common.util.IconUtils", loader)
            val round = cls?.let { runCatching { it.getMethod("isIconRadiusRound").apply { isAccessible = true } }.getOrNull() }
            val defRound = cls?.let { runCatching { it.getMethod("isOOSDefaultRoundRadius").apply { isAccessible = true } }.getOrNull() }
            IconUtilsMethods(round, defRound).also { iconUtilsCache[loader] = it }
        }
        return runCatching {
            methods.round?.invoke(null) == true || methods.defaultRound?.invoke(null) == true
        }.getOrDefault(false)
    }

    private fun oplusPathBridge(loader: ClassLoader): OplusPathBridge? {
        if (oplusPathCache.containsKey(loader)) return oplusPathCache[loader]
        val bridge = runCatching {
            val cls = HookReflection.findClass("com.oplus.graphics.OplusPath", loader)
            val ctor = cls.getConstructor(Path::class.java).apply { isAccessible = true }
            val add = cls.getMethod(
                "addSmoothRoundRect",
                Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType, Path.Direction::class.java,
            ).apply { isAccessible = true }
            OplusPathBridge(ctor, add)
        }.getOrNull()
        oplusPathCache[loader] = bridge
        return bridge
    }

    private data class CardOutline(val bounds: Rect, val radius: Float, val smoothing: Float, val path: Path)
    private val cardOutlines = WeakHashMap<View, CardOutline>()
    private val nativeCardPaths = WeakHashMap<View, CardOutline>()
    private val customPaths = WeakHashMap<View, CardOutline>()

    private fun cachedRoundPath(view: View, bounds: Rect, radius: Float, mode: Float, direction: Path.Direction): Path {
        customPaths[view]?.takeIf { it.bounds == bounds && it.radius == radius && it.smoothing == mode }?.let { return it.path }
        val path = Path().apply { addRoundRect(RectF(bounds), radius, radius, direction) }
        customPaths[view] = CardOutline(Rect(bounds), radius, mode, path)
        return path
    }

    private fun colorOs16Outline(
        host: View,
        child: View,
        bounds: Rect,
        childRadius: Float,
        loader: ClassLoader,
    ): CardOutline {
        val small = NativeIconAccess.call(host, "is1x2Card") == true
        val systemRadius = if (small) {
            val grid = NativeIconAccess.call(host, "getCellLayoutParent")
            val columns = (grid?.let { NativeIconAccess.call(it, "getCountX") } as? Number)?.toInt() ?: 0
            val rows = (grid?.let { NativeIconAccess.call(it, "getCountY") } as? Number)?.toInt() ?: 0
            runCatching { HookReflection.callMethod(host, "getOnePlusTwoCardRadius", columns, rows) }.getOrNull()
        } else {
            val method = customRadiusMethods.getOrPut(host.javaClass) {
                MethodSlot(runCatching {
                    HookReflection.findMethodBestMatch(host.javaClass, "getSmartCardClipRadiusCustom", View::class.java)
                        .apply { isAccessible = true }
                }.getOrNull())
            }.method
            method?.let { runCatching { it.invoke(host, null) }.getOrNull() }
        } as? Number
        val fallback = (NativeIconAccess.call(host, "getRadius") as? Number)?.toFloat() ?: childRadius
        val rawRadius = maxOf(
            systemRadius?.toFloat() ?: fallback,
            if (child.clipToOutline) childRadius else 0f,
        )
        val radius = (if (rawRadius > 0f) rawRadius else minOf(bounds.width(), bounds.height()) * .08f)
            .coerceIn(0f, minOf(bounds.width(), bounds.height()) * .5f)
        val round = if (small) isRoundIconUtils(loader) else false
        val smoothing = if (round || radius == 0f) 0f else if (small) .99f else 1.1f
        cardOutlines[host]?.takeIf { it.bounds == bounds && it.radius == radius && it.smoothing == smoothing }
            ?.let { return it }

        val path = Path()
        val smooth = smoothing > 0f && runCatching {
            val bridge = oplusPathBridge(loader) ?: return@runCatching false
            val native = bridge.ctor.newInstance(path)
            bridge.addSmoothRoundRect.invoke(
                native,
                bounds.left.toFloat(), bounds.top.toFloat(),
                bounds.right.toFloat(), bounds.bottom.toFloat(),
                radius, radius, smoothing, Path.Direction.CCW,
            )
            !path.isEmpty
        }.getOrDefault(false)
        if (!smooth) path.addRoundRect(scratchSmoothRectF.get()!!.apply { set(bounds) }, radius, radius, Path.Direction.CCW)
        return CardOutline(Rect(bounds), radius, smoothing, path).also { cardOutlines[host] = it }
    }

    private fun watch(view: View) {
        if (view is AppWidgetHostView) return
        val root = view.rootView
        if (roots.containsKey(root)) return
        val weak = WeakReference(root)
        val matrix = Matrix()
        val values = FloatArray(9)
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            val current = weak.get()
            if (current != null && PrefsHelper.enabled && PrefsHelper.widgetGlassEnabled &&
                com.cosmod.launcherglass.util.LiveBlurEngine.isResumed &&
                !com.cosmod.launcherglass.util.LiveBlurEngine.isAppLaunchInProgress &&
                !NativeSurfaceLive.active
            ) {
                val now = SystemClock.uptimeMillis()
                val moving = com.cosmod.launcherglass.util.LiveBlurEngine.hasRecentMotion ||
                    com.cosmod.launcherglass.util.LiveBlurEngine.isEditing
                if (moving || now - lastWatchMs >= 120L) {
                    lastWatchMs = now
                    for (ref in activeHosts()) {
                        val host = ref.get() ?: continue
                        if (hosts[host] != true || host is AppWidgetHostView || host.rootView !== current || !host.isShown) continue
                        val child = content(host)
                        val cb = NativeIconAccess.call(host, "getCardBounds") as? Rect
                        transform(host, child, matrix, cb).getValues(values)
                        val stamp = 31 * (31 * (31 * (31 * values.contentHashCode() + child.width) + child.height) + (cb?.width() ?: host.width)) + (cb?.height() ?: host.height)
                        if (stamps.put(host, stamp) != stamp) host.invalidate()
                    }
                }
            }
            true
        }
        roots[root] = listener
        root.viewTreeObserver.addOnPreDrawListener(listener)
    }

    private fun widgetType(view: View): WidgetType {
        if (view is AppWidgetHostView) {
            val info = view.appWidgetInfo ?: return WidgetType()
            photoHosts[view]?.takeIf { it.info.get() === info }?.let { return it.type }
            val provider = info.provider
            val type = WidgetType(
                PhotoProviders.supports(provider?.packageName, provider?.className, null, false),
                PhotoProviders.isClock(provider?.packageName, provider?.className),
                com.cosmod.launcherglass.util.SearchWidgetPolicy.googleSearch(provider?.packageName, provider?.className),
            )
            photoHosts[view] = PhotoHost(WeakReference(info), type)
            return type
        }
        val info = view.tag
        if (info != null) photoHosts[view]?.takeIf { it.info.get() === info }?.let { return it.type }
        val resolved = NativeIconAccess.call(view, "getItemInfo") ?: info
        val provider = try { resolved?.let { HookReflection.getObjectField(it, "mProviderName") } as? android.content.ComponentName } catch (_: Throwable) { null }
            ?: try { resolved?.let { HookReflection.callMethod(it, "getTargetComponent") } as? android.content.ComponentName } catch (_: Throwable) { null }
            ?: try { resolved?.let { HookReflection.getObjectField(it, "providerName") } as? android.content.ComponentName } catch (_: Throwable) { null }
        val cardType = runCatching { NativeIconAccess.call(view, "getCardType") as? Int }.getOrNull()
        val type = WidgetType(
            PhotoProviders.supports(provider?.packageName, provider?.className, cardType, true),
            PhotoProviders.isClock(provider?.packageName, provider?.className) ||
                content(view).javaClass.simpleName.contains("clock", ignoreCase = true),
        )
        if (info != null) photoHosts[view] = PhotoHost(WeakReference(info), type)
        return type
    }

    private fun styled(view: View, settings: WidgetMaterialSettings): Boolean {
        if (!PrefsHelper.enabled || !FeaturePolicy.desktop || !settings.enabled || (view !is AppWidgetHostView && !isCard(view))) return false
        return styled(widgetType(view), settings)
    }

    private fun styled(type: WidgetType, settings: WidgetMaterialSettings): Boolean =
        !type.clock && (settings.allWidgets || type.photo)

    private fun installTransitionDraws(loader: ClassLoader) {
        val namespace = "com.android.launcher3.dragndrop"
        val card = HookReflection.findClassIfExists("$namespace.LauncherCardDrawable", loader)
        if (card != null) {
            ModuleHooks.hookAllMethods(card, "draw", object : HookCallback() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (NativeIconAccess.field(param.thisObject, "mOnlyDrawSmartView") != true) return
                    val host = NativeIconAccess.field(param.thisObject, "mCardView") as? View ?: return
                    if (!styled(host, PrefsHelper.widgets) || returns.containsKey(host)) return
                    val child = NativeIconAccess.call(host, "getSmartView") as? View ?: return
                    val crop = NativeIconAccess.call(host, "getCardBounds") as? Rect ?: return
                    drawTransitionHost(param, host, crop, child.width, child.height)
                }
            })
            ModuleHooks.hookAllMethods(card, "drawCardView", object : HookCallback() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args.getOrNull(2) != true) return
                    val host = NativeIconAccess.field(param.thisObject, "mCardView") as? View ?: return
                    if (!styled(host, PrefsHelper.widgets) || returns.containsKey(host)) return
                    if (NativeIconAccess.call(host, "getSmartView") !is View) return
                    // The alternate OEM branch draws the full card with its title hidden.
                    // Drawing only getSmartView() bypasses the host's glass compositor.
                    param.args[2] = false
                }
            })
        }
        val widget = HookReflection.findClassIfExists("$namespace.LauncherWidgetDrawable", loader)
        if (widget != null) ModuleHooks.hookAllMethods(widget, "drawCardView", object : HookCallback() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val host = NativeIconAccess.field(param.thisObject, "mCustomLauncherAppWidgetHostView") as? AppWidgetHostView ?: return
                if (!styled(host, PrefsHelper.widgets) || returns.containsKey(host)) return
                val child = NativeIconAccess.call(host, "getWidgetView") as? View ?: return
                val crop = Rect(0, 0, child.width, child.height)
                if (crop.isEmpty || child === host) return
                // Preserve the OEM preview's child-sized crop and scale.
                try { host.offsetDescendantRectToMyCoords(child, crop) } catch (_: IllegalArgumentException) { return }
                drawTransitionHost(param, host, crop)
            }
        })
        val group = HookReflection.findClassIfExists("$namespace.LauncherUSCardDrawable", loader)
        if (group != null) ModuleHooks.hookAllMethods(group, "drawCardView", object : HookCallback() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (NativeIconAccess.field(param.thisObject, "isSeedlingCard") != true) return
                val host = NativeIconAccess.call(param.thisObject, "getCardView") as? View ?: return
                if (!styled(host, PrefsHelper.widgets) || returns.containsKey(host)) return
                val bitmap = (NativeIconAccess.call(param.thisObject, "getCardViewScreenShot") as? Bitmap)
                    ?.takeUnless { it.isRecycled }
                val crop = (NativeIconAccess.call(host, "getCardBounds") as? Rect)
                    ?.takeUnless { it.isEmpty } ?: Rect(0, 0, host.width, host.height)
                // The seedling bitmap is the provider's unstyled screenshot.
                // Keep its destination size while drawing the styled card.
                drawTransitionHost(param, host, crop, bitmap?.width ?: crop.width(), bitmap?.height ?: crop.height())
            }
        })
    }

    private fun drawTransitionHost(
        param: HookCallback.MethodHookParam,
        host: View,
        crop: Rect,
        width: Int = crop.width(),
        height: Int = crop.height(),
    ) {
        if (crop.isEmpty || width <= 0 || height <= 0 || host.width <= 0 || host.height <= 0) return
        val canvas = param.args.firstOrNull() as? Canvas ?: return
        val scale = (param.args.getOrNull(1) as? Number)?.toFloat() ?: 1f
        if (!scale.isFinite() || scale <= 0f) return
        val save = canvas.save()
        try {
            canvas.scale(scale * width / crop.width(), scale * height / crop.height())
            canvas.translate(-crop.left.toFloat(), -crop.top.toFloat())
            canvas.clipRect(crop)
            val previous = transitionDraw.get()
            transitionDraw.set(true)
            try {
                host.draw(canvas)
            } finally {
                if (previous == null) transitionDraw.remove() else transitionDraw.set(previous)
            }
            param.result = null
        } catch (t: Throwable) {
            GlassLogger.limited("PhotoWidget", "transitionDraw") { "Widget transition draw failed: $t" }
        } finally {
            canvas.restoreToCount(save)
        }
    }

    fun isStyledHost(view: View) = hosts[view] == true

    private fun guardLegacyCardTracking(loader: ClassLoader) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.BAKLAVA) return
        val tracker = HookReflection.findClassIfExists("com.nearme.instant.xcard.track.DcsTracker", loader) ?: return
        val init = runCatching {
            tracker.getDeclaredMethod(
                "initForApp",
                android.content.Context::class.java,
                Long::class.javaPrimitiveType,
                Map::class.java,
            )
        }.getOrNull()?.takeIf { it.returnType == Boolean::class.javaPrimitiveType } ?: return
        // Stock card tracking can start before CPI's preferences are available.
        HookRuntime.hookMethod(init, object : HookCallback() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val error = param.throwable as? NoSuchMethodError ?: return
                val description = error.message.orEmpty()
                if (!description.contains("getInstance(Ljava/lang/String;)Lcom/oplus/statistics/OplusTrack;")) return
                // This caller propagates a Boolean indicating whether tracking initialized.
                param.result = false
                GlassLogger.limited("PhotoWidget", "legacyCardTracking") {
                    "Skipped incompatible ColorOS 16 card tracking initialization"
                }
            }
        })
    }

    fun install(loader: ClassLoader) {
        runCatching { guardLegacyCardTracking(loader) }.onFailure {
            GlassLogger.limited("PhotoWidget", "legacyCardTrackingHook") { "Native card tracking retained: $it" }
        }
        val transition = "com.android.launcher3.anim.OplusLauncherAppTransitionHelper"
        for (name in listOf(transition, "${transition}V2")) {
            val type = HookReflection.findClassIfExists(name, loader) ?: continue
            for (method in type.declaredMethods) {
                if (method.name != "startAppCloseWindowAnim" && method.name != "startAppLaunchWindowAnim") continue
                val sourceIndex = method.parameterTypes.indexOfFirst { View::class.java.isAssignableFrom(it) }
                if (sourceIndex < 0) continue
                val closing = method.name == "startAppCloseWindowAnim"
                ModuleHooks.hookMethod(method, object : HookCallback() {
                    override fun beforeHookedMethod(p: MethodHookParam) {
                        if (closing) armReturn(p.args[sourceIndex] as? View, NATIVE_RETURN_WAIT_MS, existing = false, native = true)
                    }

                    override fun afterHookedMethod(p: MethodHookParam) {
                        if (!closing && !p.hasThrowable()) onAppLaunched(p.args[sourceIndex] as? View)
                    }
                })
            }
        }
        HookReflection.findClassIfExists("$transition\$startAppCloseWindowAnim\$12", loader)?.let { callback ->
            ModuleHooks.hookAllMethods(callback, "onAnimationEnd", object : HookCallback() {
                override fun beforeHookedMethod(p: MethodHookParam) {
                    armReturn(NativeIconAccess.field(p.thisObject, "\$appIconView") as? View, 0L, existing = false, native = true)
                }
            })
        }
        // Independent of optional live SurfaceControl streaming. getClickView is
        // the OEM source, including widget children whose host was hidden.
        for (name in listOf(
            "com.android.launcher3.anim.iconsurfacemanager.surface.IconSurfaceRecord",
            "com.android.launcher3.anim.iconsurfacemanager.IconSurfaceRecord",
        )) {
            val record = HookReflection.findClassIfExists(name, loader) ?: continue
            ModuleHooks.hookAllMethods(record, "showOriginalIcon", object : HookCallback() {
                override fun beforeHookedMethod(p: MethodHookParam) {
                    val source = NativeIconAccess.call(p.thisObject, "getClickView") as? View ?: return
                    armReturn(source, 0L, existing = true, native = true)
                }
            })
        }
        HookReflection.findClassIfExists("com.android.launcher3.uioverrides.QuickstepInteractionHandler", loader)?.let { handler ->
            ModuleHooks.hookAllMethods(handler, "onInteraction", object : HookCallback() {
                override fun afterHookedMethod(p: MethodHookParam) {
                    if (p.hasThrowable() || p.result != true) return
                    val intent = p.args.getOrNull(1) as? android.app.PendingIntent ?: return
                    if (intent.isActivity) onAppLaunched(p.args.firstOrNull() as? View)
                }
            })
        }
        val contentHook = object : HookCallback() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val view = param.thisObject as? View ?: return
                if (!PrefsHelper.enabled || !FeaturePolicy.desktop) return
                if (view !is AppWidgetHostView && !isCard(view)) return
                val settings = PrefsHelper.widgets
                val type = if (settings.enabled) widgetType(view) else null
                val enabled = type != null && styled(type, settings)
                recordHost(view, enabled)
                if (!enabled) return
                val canvas = param.args.firstOrNull() as? Canvas ?: return
                if (canvas.quickReject(0f, 0f, view.width.toFloat(), view.height.toFloat())) return
                val child = content(view)
                if (child.width <= 0 || child.height <= 0) return
                if (logged.add("host:" + view.javaClass.name)) GlassLogger.i("PhotoWidget", "Registered host: " + view.javaClass.name)
                val active = drawing.get() ?: HashSet<View>().also { drawing.set(it) }
                // OEM cards may wrap an AppWidgetHostView. Style that subtree once;
                // an inner restoration would otherwise be tinted again by the outer card.
                var ancestor = view.parent as? View
                while (ancestor != null) {
                    if (ancestor in active) return
                    ancestor = ancestor.parent as? View
                }
                if (!active.add(view)) return
                param.setObjectExtra("photoActive", true)
                watch(view)
                val search = type.search
                val customFrame = settings.customFrame
                val nativeCard = view !is AppWidgetHostView && !customFrame && !search
                val legacyCard = nativeCard && Build.VERSION.SDK_INT == 36
                val cardBounds = if (legacyCard) runCatching { NativeIconAccess.call(view, "getCardBounds") as? Rect }
                    .getOrNull()?.takeUnless(Rect::isEmpty) else null
                val bounds = if (cardBounds != null) {
                    if (child === view) Rect(cardBounds) else Rect(0, 0, cardBounds.width(), cardBounds.height())
                } else if (search) {
                    GoogleSearchWidget.bounds(child) ?: Rect(0, 0, child.width, child.height)
                } else if (child !== view) {
                    Rect(0, 0, child.width, child.height)
                } else {
                    val native = NativeIconAccess.call(view, "getCardContentBounds") as? Rect
                    native?.takeIf { !it.isEmpty && it.left >= 0 && it.top >= 0 && it.right <= view.width && it.bottom <= view.height }
                        ?.let(::Rect) ?: Rect(view.paddingLeft, view.paddingTop, view.width - view.paddingRight, view.height - view.paddingBottom)
                }
                var radius = minOf(bounds.width(), bounds.height()) * .08f
                val outline = scratchOutline.get()!!.apply { setEmpty() }
                try {
                    child.outlineProvider?.getOutline(child, outline)
                    if (outline.radius > 0f) radius = outline.radius
                } catch (_: Throwable) {
                }
                // TitleCardView on ColorOS 16 uses OplusPath and two smoothing weights.
                var pathFingerprint: Long? = null
                val cardOutline = if (legacyCard && !bounds.isEmpty) runCatching {
                    colorOs16Outline(view, child, bounds, outline.radius.coerceAtLeast(0f), loader)
                }.getOrNull() else null
                if (cardOutline != null) {
                    radius = cardOutline.radius
                    pathFingerprint = SurfaceMaterial.descriptor("cos16", cardOutline.radius, cardOutline.smoothing)
                }
                var nativePath = if (legacyCard) cardOutline?.path else if (!nativeCard) null else try {
                    val pair = HookReflection.callMethod(view, "getCardRadiusAndWeight", view)!!
                    radius = (HookReflection.callMethod(pair, "a") as Number).toFloat()
                    val weight = (HookReflection.callMethod(pair, "b") as Number).toFloat()
                    pathFingerprint = SurfaceMaterial.descriptor("cos17", radius, weight)
                    nativeCardPaths[view]?.takeIf { it.bounds == bounds && it.radius == radius && it.smoothing == weight }?.path
                        ?: Path().also { path ->
                            smoothPathMethod(loader)?.invoke(
                                null,
                                path,
                                scratchSmoothRectF.get()!!.apply { set(bounds) },
                                radius,
                                weight,
                                Path.Direction.CCW,
                            )
                        }.also {
                            nativeCardPaths[view] = CardOutline(Rect(bounds), radius, weight, it)
                        }
                } catch (_: Throwable) {
                    null
                }
                var nativeMask = if (!nativeCard || legacyCard) null else try {
                    val info = HookReflection.callMethod(view, "getItemInfo")
                    val rightAngle = try { info != null && HookReflection.getBooleanField(info, "mIsUseRightAngleCard") } catch (_: Throwable) { false }
                    if (rightAngle) null else {
                        val stored = HookReflection.getObjectField(view, "mBitmap") as? Bitmap
                        val cardBounds = HookReflection.callMethod(view, "getCardBounds") as Rect
                        stored?.takeIf {
                            !it.isRecycled && it.width == cardBounds.width() + 2 &&
                                it.height == cardBounds.height() + 2 && it.width > 2 && it.height > 2
                        }
                    }
                } catch (_: Throwable) {
                    null
                }
                if (search) {
                    // The Google background is an ImageView with a rounded drawable;
                    // the enclosing RemoteViews container has a rectangular outline.
                    radius = minOf(bounds.width(), bounds.height()) * .5f
                    nativePath = cachedRoundPath(view, bounds, radius, -2f, Path.Direction.CW)
                    pathFingerprint = SurfaceMaterial.descriptor("search", radius)
                }
                if (customFrame) {
                    radius = minOf(bounds.width(), bounds.height()) * settings.corner / 100f
                    nativePath = cachedRoundPath(view, bounds, radius, -1f, Path.Direction.CW)
                    nativeMask = null
                    pathFingerprint = SurfaceMaterial.descriptor("custom", radius)
                }
                val clipPath = nativePath ?: if (nativeMask == null) {
                    cachedRoundPath(view, bounds, radius, 0f, Path.Direction.CW)
                } else null
                val identity = identities.getOrPut(child) { ColorDrawable(Color.TRANSPARENT) }
                try {
                    val style = style(settings)
                    val matrix = transform(view, child, cardBounds = if (legacyCard) cardBounds else noCardBounds)
                    val progress = returnProgress(view, canvas)
                    val glassAlpha = kotlin.math.round(255f * progress).toInt()
                    val save = canvas.save()
                    try {
                        if (glassAlpha > 0) {
                            canvas.concat(matrix)
                            if (clipPath != null && !clipPath.isEmpty) canvas.clipPath(clipPath)
                            val drawn = SurfaceMaterial.draw(
                                canvas, bounds, child, identity, radius, nativePath,
                                decorate = false, alpha = glassAlpha, style = style, nativeMask = nativeMask,
                                pathFingerprint = pathFingerprint, repaintTarget = view,
                            )
                            if (!drawn && settings.backgroundTint != null) {
                                val rect = scratchSmoothRectF.get()!!.apply { set(bounds) }
                                val tint = fallbackTintPaint.get()!!.apply {
                                    color = settings.backgroundTint.color
                                    alpha = (settings.backgroundTint.opacity * 2.55f * progress).toInt().coerceIn(0, 255)
                                }
                                if (clipPath == null) {
                                    canvas.drawRoundRect(rect, radius, radius, tint)
                                } else {
                                    canvas.drawPath(clipPath, tint)
                                }
                            }
                        }
                    } finally {
                        canvas.restoreToCount(save)
                    }
                    val paint = contentPaint.get()!!.apply {
                        alpha = kotlin.math.round(255f - (255f - settings.opacity * 2.55f) * progress).toInt().coerceIn(0, 255)
                        colorFilter = null
                    }
                    param.setObjectExtra("photoReturnProgress", progress)
                    // Enclose the COMPLETE OEM compositor: live children, cached
                    // Picture, preload image and mSnapshot. Treating only the
                    // smart subtree leaves an opaque snapshot above the glass.
                    val contentSave = canvas.save()
                    param.setObjectExtra("photoSave", contentSave)
                    if (search) {
                        val rounded = scratchRoundedPath.get()!!.apply {
                            set(nativePath!!)
                            transform(matrix)
                        }
                        canvas.clipPath(rounded)
                    } else if (customFrame || cardOutline != null) {
                        // The glass and widget share one contour. Keep the launcher caption outside the footprint.
                        val footprint = scratchFootprintPath.get()!!.apply {
                            rewind()
                            addRect(scratchLayerRectF.get()!!.apply { set(bounds) }, Path.Direction.CW)
                            transform(matrix)
                        }
                        val rounded = scratchRoundedPath.get()!!.apply {
                            set(nativePath!!)
                            transform(matrix)
                        }
                        val clip = scratchClipPath.get()!!.apply {
                            rewind()
                            fillType = Path.FillType.EVEN_ODD
                            addRect(scratchClipBoundsRectF.get()!!.apply { set(canvas.clipBounds) }, Path.Direction.CW)
                            addPath(footprint)
                            addPath(rounded)
                        }
                        canvas.clipPath(clip)
                    }
                    val contentTint = if (!settings.tint || progress <= 0f) null
                    else if (progress >= 1f) settings.tintFilter
                    else com.cosmod.launcherglass.util.widgetTintFilter(
                        settings.hue, settings.saturation, settings.lightness,
                        (100 - (100 - settings.tintTransparency) * progress).toInt(), settings.brightness,
                    )
                    val isolated = paint.alpha != 255 || contentTint != null || settings.hasFade ||
                        settings.shade > 0 || WidgetElementColors.enabled
                    // A separate tint layer is only needed when the photo fade
                    // has to be applied after tinting the content.
                    val useSeparateTint = contentTint != null && settings.hasFade
                    var savedLayerBounds: RectF? = null
                    if (isolated) {
                        if (!useSeparateTint) paint.colorFilter = contentTint
                        val footprint = scratchFootprintRectF.get()!!.apply {
                            set(bounds)
                            matrix.mapRect(this)
                        }
                        val layerBounds = scratchLayerRectF.get()!!.apply {
                            set(footprint)
                            union(0f, 0f, view.width.toFloat(), view.height.toFloat())
                        }
                        savedLayerBounds = RectF(layerBounds)
                        canvas.saveLayer(savedLayerBounds, paint)
                        val hardware = canvas.isHardwareAccelerated
                        if (!WidgetElementColors.followsBackground) {
                            val elements = if (hardware) {
                                elementLayers.getOrPut(view) { com.cosmod.launcherglass.util.WidgetTextLayer() }
                            } else com.cosmod.launcherglass.util.WidgetTextLayer()
                            if (runCatching {
                                    elements.record(
                                        view,
                                        preserveImages = true,
                                        contentRoot = child,
                                        clipBounds = footprint,
                                        contentMatrix = matrix,
                                        preserveUnidentifiedMedia = Build.VERSION.SDK_INT == 36,
                                        imagePredicate = if (search) ({ GoogleSearchWidget.control(it, child) }) else null,
                                        hardware = hardware,
                                    )
                                }.getOrDefault(false)
                            ) param.setObjectExtra("widgetElementLayer", elements)
                        }
                        // The launcher's caption is outside the widget and keeps its native appearance.
                        val caption = if (hardware) {
                            captionLayers.getOrPut(view) { com.cosmod.launcherglass.util.WidgetTextLayer() }
                        } else com.cosmod.launcherglass.util.WidgetTextLayer()
                        if (runCatching {
                                caption.record(
                                    view,
                                    clipBounds = footprint,
                                    outside = true,
                                    excludedRoot = child.takeIf { it !== view },
                                    hardware = hardware,
                                )
                            }.getOrDefault(false)
                        ) param.setObjectExtra("widgetCaptionLayer", caption)
                    }
                    param.setObjectExtra("widgetContentIsolated", isolated)
                    param.setObjectExtra("widgetLayerBounds", savedLayerBounds)
                    if (useSeparateTint) {
                        tintPaint.colorFilter = contentTint
                        param.setObjectExtra("widgetTintSave", canvas.saveLayer(savedLayerBounds, tintPaint))
                    }
                    param.setObjectExtra("widgetProfile", settings)
                    param.setObjectExtra("photoBounds", bounds)
                    param.setObjectExtra("photoRadius", radius)
                    param.setObjectExtra("photoPath", nativePath)
                    param.setObjectExtra("photoClipPath", clipPath)
                    param.setObjectExtra("photoMask", nativeMask)
                    param.setObjectExtra("photoFingerprint", pathFingerprint)
                    param.setObjectExtra("photoTransform", matrix)
                } catch (t: Throwable) {
                    (param.getObjectExtra("photoSave") as? Int)?.let { saved ->
                        try { canvas.restoreToCount(saved) } catch (_: Throwable) { }
                        param.setObjectExtra("photoSave", null)
                    }
                    GlassLogger.e("PhotoWidget", "Photo material failed", t)
                }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.getObjectExtra("photoActive") != true) return
                drawing.get()?.remove(param.thisObject as? View)
                val save = param.getObjectExtra("photoSave") as? Int ?: return
                val canvas = param.args.firstOrNull() as? Canvas ?: return
                try {
                    val bounds = param.getObjectExtra("photoBounds") as Rect
                    val settings = param.getObjectExtra("widgetProfile") as WidgetMaterialSettings
                    val progress = param.getObjectExtra("photoReturnProgress") as? Float ?: 1f
                    val elements = param.getObjectExtra("widgetElementLayer") as? com.cosmod.launcherglass.util.WidgetTextLayer
                    val caption = param.getObjectExtra("widgetCaptionLayer") as? com.cosmod.launcherglass.util.WidgetTextLayer
                    val layerBounds = param.getObjectExtra("widgetLayerBounds") as? RectF
                    if (param.getObjectExtra("widgetContentIsolated") == true) {
                        elements?.cutOut(canvas, layerBounds)
                        caption?.cutOut(canvas, layerBounds)
                    }
                    (param.getObjectExtra("widgetTintSave") as? Int)?.let(canvas::restoreToCount)
                    // Fade only the isolated widget content, above the glass.
                    try {
                        if (settings.hasFade) {
                            val maskSave = canvas.save()
                            try {
                                canvas.concat(param.getObjectExtra("photoTransform") as Matrix)
                                PhotoFade.apply(
                                    canvas,
                                    bounds,
                                    settings.fadeHeight,
                                    kotlin.math.round(settings.fade * progress).toInt(),
                                    settings.fadeSmoothness,
                                )
                            } finally {
                                canvas.restoreToCount(maskSave)
                            }
                        }
                    } finally {
                        canvas.restoreToCount(save)
                    }
                    if (progress <= 0f) {
                        caption?.draw(canvas)
                        elements?.draw(canvas, WidgetElementColors.paint, layerBounds)
                        return
                    }
                    val radius = param.getObjectExtra("photoRadius") as Float
                    val outer = canvas.save()
                    try {
                        canvas.concat(param.getObjectExtra("photoTransform") as Matrix)
                        if (progress < 1f) {
                            canvas.saveLayerAlpha(
                                scratchAlphaRectF.get()!!.apply { set(bounds) },
                                kotlin.math.round(255f * progress).toInt(),
                            )
                        }
                        val path = param.getObjectExtra("photoPath") as? Path
                        val clipPath = param.getObjectExtra("photoClipPath") as? Path
                        val mask = param.getObjectExtra("photoMask") as? Bitmap
                        val fingerprint = param.getObjectExtra("photoFingerprint") as? Long
                        if (settings.customFrame && settings.shade > 0) {
                            GlassFrame.draw(canvas, bounds, radius, settings.shade, 0, 0, path)
                        }
                        if (!(settings.christmas && Build.VERSION.SDK_INT >= 33)) {
                            val hostView = param.thisObject as? View
                            SurfaceMaterial.contour(
                                canvas, bounds, radius, path, mask, settings.rim,
                                pathFingerprint = fingerprint,
                                identity = hostView?.let { contourIdentities.getOrPut(it) { Any() } },
                                view = hostView,
                            )
                            SurfaceMaterial.edge(
                                canvas, bounds, radius, clipPath ?: path, mask,
                                hostView.takeUnless { !canvas.isHardwareAccelerated || transitionDraw.get() == true },
                                progress, settings.liquid,
                            )
                        }
                    } finally {
                        canvas.restoreToCount(outer)
                    }
                    // Internal glyphs share one color profile; the launcher caption stays native.
                    caption?.draw(canvas)
                    elements?.draw(canvas, WidgetElementColors.paint, layerBounds)
                } catch (t: Throwable) {
                    runCatching { canvas.restoreToCount(save) }
                    val layerBounds = param.getObjectExtra("widgetLayerBounds") as? RectF
                    runCatching { (param.getObjectExtra("widgetCaptionLayer") as? com.cosmod.launcherglass.util.WidgetTextLayer)?.draw(canvas) }
                    runCatching {
                        (param.getObjectExtra("widgetElementLayer") as? com.cosmod.launcherglass.util.WidgetTextLayer)?.draw(
                            canvas, WidgetElementColors.paint, layerBounds,
                        )
                    }
                    GlassLogger.e("PhotoWidget", "Photo contour failed", t)
                } finally {
                    if (!canvas.isHardwareAccelerated) {
                        (param.getObjectExtra("widgetElementLayer") as? com.cosmod.launcherglass.util.WidgetTextLayer)?.releaseSoftware()
                        (param.getObjectExtra("widgetCaptionLayer") as? com.cosmod.launcherglass.util.WidgetTextLayer)?.releaseSoftware()
                    }
                }
            }
        }
        for (name in listOf(
            "android.appwidget.AppWidgetHostView",
            "com.android.launcher3.card.groupcard.GroupCardView",
            "com.android.launcher3.card.TitleCardView",
            "com.android.launcher3.card.CommonCardView",
            "com.android.launcher3.card.EngineCardView",
            "com.android.launcher3.card.LauncherCardView",
            "com.android.launcher3.widget.LauncherAppWidgetHostView",
            "com.android.launcher3.widget.CustomLauncherAppWidgetHostView",
        )) {
            var cls: Class<*>? = HookReflection.findClassIfExists(name, loader)
            while (cls != null) {
                val method = cls.declaredMethods.firstOrNull {
                    it.name == "dispatchDraw" && it.parameterTypes.contentEquals(arrayOf(Canvas::class.java))
                }
                if (method != null) {
                    if (method.declaringClass == ViewGroup::class.java) break
                    if (drawMethods.add(method)) ModuleHooks.hookMethod(method, contentHook)
                    break
                }
                cls = cls.superclass
            }
        }
        installTransitionDraws(loader)
    }
}
