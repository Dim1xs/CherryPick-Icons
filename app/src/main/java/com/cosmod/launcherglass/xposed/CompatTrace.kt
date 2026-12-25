package com.cosmod.launcherglass.xposed

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.util.Log
import com.cosmod.launcherglass.bridge.HookReflection
import com.cosmod.launcherglass.util.GlassLogger

/**
 * Bounded one-shot diagnostics for the native icon path.
 *
 * A report from an unfamiliar OEM build has to answer one question: did the
 * renderer attach to the icon drawable, and if not, which native assumption
 * failed. Ordinary frame logging cannot answer it without flooding logcat, so
 * every distinct native shape is recorded once and the totals are aggregated.
 */
internal object CompatTrace {
    const val TAG = "CherryPickCompat"
    private const val LIMIT = 120
    private val lines = ArrayList<String>()
    private val keys = HashSet<String>()

    private fun emit(line: String) {
        Log.i(TAG, line)
        try { GlassLogger.i("CompatTrace", line) } catch (_: Throwable) {}
    }

    fun note(key: String, message: () -> String) {
        val line = synchronized(lines) {
            if (lines.size >= LIMIT || !keys.add(key)) return
            message().also { lines.add(it) }
        }
        emit(line)
    }

    private val draws = java.util.concurrent.atomic.AtomicInteger()
    private val materials = java.util.concurrent.atomic.AtomicInteger()
    private val byClass = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val rejects = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val events = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    fun event(key:String) {
        events.computeIfAbsent(key) {java.util.concurrent.atomic.AtomicInteger()}.incrementAndGet()
    }

    fun countDraw(clazz:String?=null): Int {
        if(clazz!=null) byClass.computeIfAbsent(clazz) {java.util.concurrent.atomic.AtomicInteger()}.incrementAndGet()
        return draws.incrementAndGet()
    }

    fun reject(reason:String) {
        rejects.computeIfAbsent(reason) {java.util.concurrent.atomic.AtomicInteger()}.incrementAndGet()
    }

    fun countMaterial(clazz:String?=null) {
        materials.incrementAndGet()
        if(clazz!=null) byClass.computeIfAbsent("material:$clazz") {java.util.concurrent.atomic.AtomicInteger()}.incrementAndGet()
    }

    fun counts(): String = "icon-draw=${draws.get()}, icon-material=${materials.get()}"+
        byClass.entries.joinToString("") {", ${it.key}=${it.value.get()}"}+
        rejects.entries.joinToString("") {", rejected:${it.key}=${it.value.get()}"}+
        events.entries.joinToString("") {", event:${it.key}=${it.value.get()}"}

    /** First sighting of an icon host; the drawable class decides which hook applies. */
    fun host(view: android.view.View, icon: Drawable?) {
        icon ?: return
        note("host:${view.javaClass.name}") {
            "Icon host ${view.javaClass.simpleName} -> ${describe(icon)}, bounds=${icon.bounds}"
        }
    }

    /** Fields the material extractor reads from a native icon drawable. */
    fun describe(drawable: Drawable?): String {
        if (drawable == null) return "null"
        val bitmap = field(drawable, "mBitmap") as? Bitmap
        val sub = field(drawable, "mSubLayerBitmap") as? Bitmap
        val mono = field(drawable, "mMonoIcon") as? Bitmap
        val mask = field(drawable, "mBgBitmap") as? Bitmap
        val cover = field(drawable, "mCover")
        return buildString {
            append(drawable.javaClass.name)
            append(" bitmap=").append(bitmap?.let { "${it.width}x${it.height}/${it.config}" } ?: "null")
            if (sub != null) append(" sublayer=${sub.width}x${sub.height}")
            if (mono != null || mask != null) append(" mono=${mono?.width} mask=${mask?.width}")
            if (cover != null) append(" cover=${cover.javaClass.name}")
            append(" alpha=").append(drawable.alpha)
        }
    }

    private fun field(drawable: Drawable, name: String): Any? = try {
        HookReflection.getObjectField(drawable, name)
    } catch (_: Throwable) {
        null
    }

    /** Startup record: which native generation the icons belong to. */
    fun launcher(loader: ClassLoader, version: String?) {
        val present = listOf(
            "com.oplus.icons.OplusFastBitmapDrawable",
            "com.android.launcher3.icons.FastBitmapDrawable",
            "com.android.launcher3.icons.ThemedIconDrawable",
            "com.android.launcher3.icons.OplusThemedIconDrawable",
            "com.android.launcher3.anim.iconsurfacemanager.surface.IconSurfaceRenderer",
            "com.android.launcher3.anim.iconsurfacemanager.IconSurfaceRecord",
            "com.android.launcher3.anim.iconsurfacemanager.surface.IconSurfaceRecord",
            "com.oplus.fancyicon.fancydrawable.IconFancyDrawable",
            "com.android.launcher3.taskbar.OplusTaskbarView",
            "com.android.launcher3.twoPanel.TwoPanelCellLayout"
        )
        val shapes = present.joinToString(", ") { name ->
            val simple = name.substringAfterLast('.')
            "$simple=${if (findClass(loader, name) != null) "yes" else "no"}"
        }
        // LSPosed binds module code when the launcher process starts: an app
        // update alone does not reach a running launcher. Record the module
        // build and the process id so a report proves which code ran.
        note("launcher") {
            "Launcher $version module=${com.cosmod.launcherglass.BuildConfig.VERSION_NAME}"+
                "(${com.cosmod.launcherglass.BuildConfig.VERSION_CODE}) pid=${android.os.Process.myPid()} "+
                "API=${android.os.Build.VERSION.SDK_INT} $shapes"
        }
    }

    private fun findClass(loader: ClassLoader, name: String): Class<*>? = try {
        Class.forName(name, false, loader)
    } catch (_: Throwable) {
        null
    }

    fun dump(): String = synchronized(lines) { lines.joinToString("\n") }

    /**
     * Copy the trace into the module's settings. The report is built in the
     * module process, so the launcher-side trace has to be sent over the
     * existing settings provider; logcat alone is not always reachable.
     */
    fun publish(context: android.content.Context) {
        val text = dump()
        if (text.isEmpty()) return
        try {
            context.contentResolver.call(
                com.cosmod.launcherglass.ui.SettingsProvider.CONTENT_URI,
                com.cosmod.launcherglass.ui.SettingsProvider.METHOD_REPORT_ICON_APPEARANCE,
                null,
                android.os.Bundle().apply {
                    putString(com.cosmod.launcherglass.ui.SettingsProvider.KEY_COMPAT_TRACE, text)
                })
        } catch (_: Throwable) {
        }
    }
}
