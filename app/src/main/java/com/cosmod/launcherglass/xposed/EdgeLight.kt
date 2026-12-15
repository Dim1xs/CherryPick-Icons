package com.cosmod.launcherglass.xposed

import android.content.res.Resources
import android.graphics.*
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.view.View
import com.cosmod.launcherglass.ui.EdgeSettings
import com.cosmod.launcherglass.util.ContourCoverage
import com.cosmod.launcherglass.util.OpticsMath
import com.cosmod.launcherglass.util.SpecularRidge
import java.nio.ByteBuffer
import java.util.WeakHashMap
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Retains the native contour for directional edge lighting and black outline. */
internal object EdgeLight {
    private data class Profile(
        val enabled: Boolean = true,
        val strength: Int = 52,
        val width: Int = 25,
        val softness: Int = 65,
        val spread: Int = 55,
        val direction: Int = 315,
    )

    private var profiles = List(EdgeSettings.count) { surface ->
        EdgeSettings.defaults(surface).let {
            Profile(true, it.strength, it.width, it.softness, it.spread, it.direction)
        }
    }

    private data class DarkContour(
        val opacity: Int = 0,
        val widthQuarters: Int = EdgeSettings.DEFAULT_DARK_QUARTERS,
        val softness: Int = 0,
        val overlap: Boolean = true,
    ) {
        val widthDp get() = widthQuarters * .25f
    }

    private data class DarkMaskKey(val contour: Any, val widthSixteenths: Int, val softness: Int)

    private var darkContours = List(EdgeSettings.count) { DarkContour() }
    private val darkMasks = object : LruCache<DarkMaskKey, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: DarkMaskKey, value: Bitmap) = value.allocationByteCount
    }
    private val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
    }

    @Volatile var revision: Long = 0L
        private set

    private fun drawDark(
        canvas: Canvas,
        bounds: Rect,
        mask: Bitmap,
        contour: DarkContour,
        displayEdge: Float,
        density: Float,
    ) {
        if (contour.opacity == 0 || bounds.isEmpty) return
        val width = (maskWidth(contour, mask, displayEdge, density) * 16f).roundToInt().coerceAtLeast(1)
        val key = DarkMaskKey(GlassGeometry.contourKey(mask), width, contour.softness)
        val ring = darkMasks[key] ?: makeDarkMask(mask, width / 16f, contour.softness).also { darkMasks.put(key, it) }
        darkPaint.alpha = (contour.opacity * 255 + 50) / 100
        canvas.drawBitmap(ring, null, bounds, darkPaint)
    }

    private fun maskWidth(contour: DarkContour, mask: Bitmap, displayEdge: Float, density: Float): Float {
        val scale = minOf(mask.width, mask.height) / displayEdge.coerceAtLeast(1f)
        return contour.widthDp * density * scale
    }

    private fun makeDarkMask(mask: Bitmap, width: Float, softness: Int): Bitmap {
        val featherWidth = width * softness * .0082f
        val field = GlassGeometry.lightField(mask)
        val ring = Bitmap.createBitmap(mask.width, mask.height, Bitmap.Config.ALPHA_8)
        val pixels = ByteArray(ring.byteCount)
        for (y in 0 until mask.height) {
            val row = y * mask.width
            val output = y * ring.rowBytes
            for (x in 0 until mask.width) {
                val coverage = field.alpha[row + x].toInt() and 255
                pixels[output + x] = ContourCoverage.alpha(coverage, field.depth[row + x], width, featherWidth).toByte()
            }
        }
        ring.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
        return ring
    }

    private data class Key(val contour: Any, val profile: Profile, val insetQuarters: Int, val sharp: Boolean)
    private class Optics(val image: Bitmap, val shape: BitmapShader, val paint: Paint, val profile: Profile) {
        val bounds = Rect()
        var placed = false
    }

    private val cache = object : LruCache<Key, Optics>(6 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: Optics) = value.image.allocationByteCount
    }

    private class Light(val shader: SweepGradient) {
        var x = Float.NaN
        var y = Float.NaN
        var angle = Float.NaN
    }

    private val lights = HashMap<Int, Light>()
    private val lightMatrix = Matrix()
    private val contourBand = Path()
    private val vectorPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.STROKE }
    private val darkPathStroke = Paint().apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val darkPathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val darkPathStrokeArea = Path()

    private data class DarkPathBand(val path: Path, val alpha: Int)
    private data class DarkPath(val generation: Int, val width: Float, val contour: DarkContour, val bands: List<DarkPathBand>)
    private val darkPaths = WeakHashMap<Path, DarkPath>()

    private fun lighting(x: Float, y: Float, profile: Profile): SweepGradient {
        // A tight specular peak with softer shoulders and a muted opposite reflection.
        val light = lights.getOrPut(profile.spread) {
            Light(
                SweepGradient(
                    0f, 0f,
                    intArrayOf(
                        0xf8ffffff.toInt(), 0xb4eff8ff.toInt(), 0x40d5ebff, 0x00d5ebff,
                        0x00edf6ff, 0x27edf6ff, 0x6fe6f2ff, 0x29e6f2ff, 0x00e6f2ff,
                        0x00d5ebff, 0x40d5ebff, 0xb4eff8ff.toInt(), 0xf8ffffff.toInt(),
                    ),
                    OpticsMath.edgeLightStops(profile.spread),
                )
            )
        }
        val a = profile.direction.toFloat()
        if (x != light.x || y != light.y || a != light.angle) {
            lightMatrix.setRotate(a)
            lightMatrix.postTranslate(x, y)
            light.shader.setLocalMatrix(lightMatrix)
            light.x = x
            light.y = y
            light.angle = a
        }
        return light.shader
    }

    @Synchronized
    fun update(bundle: Bundle): Boolean {
        fun int(key: String, default: Int) = bundle.getInt(key, default).coerceIn(0, 100)
        val next = profiles.indices.map { surface ->
            val defaults = EdgeSettings.defaults(surface)
            val enabledKey = EdgeSettings.key(surface, "enabled")
            val enabled = bundle.getBoolean(enabledKey, EdgeSettings.booleans.getValue(enabledKey))
            Profile(
                enabled,
                int(EdgeSettings.key(surface, "strength"), defaults.strength),
                int(EdgeSettings.key(surface, "width"), defaults.width),
                int(EdgeSettings.key(surface, "softness"), defaults.softness),
                bundle.getInt(EdgeSettings.key(surface, "spread"), defaults.spread).coerceIn(0, EdgeSettings.MAX_SPREAD),
                bundle.getInt(EdgeSettings.key(surface, "direction"), defaults.direction).coerceIn(0, 360),
            )
        }
        val dark = darkContours.indices.map { surface ->
            val opacity = if (bundle.getBoolean(EdgeSettings.key(surface, "dark_enabled"), false))
                int(EdgeSettings.key(surface, "dark_opacity"), EdgeSettings.DEFAULT_DARK_OPACITY) else 0
            val width = bundle.getInt(EdgeSettings.key(surface, "dark_width_qdp"), EdgeSettings.DEFAULT_DARK_QUARTERS)
                .coerceIn(1, EdgeSettings.MAX_DARK_QUARTERS)
            DarkContour(
                opacity,
                width,
                int(EdgeSettings.key(surface, "dark_softness"), 0),
                bundle.getBoolean(EdgeSettings.key(surface, EdgeSettings.DARK_OVERLAP), true),
            )
        }
        val changed = dark != darkContours || next != profiles
        darkContours = dark
        profiles = next
        if (!changed) return false
        revision++
        lights.clear()
        cache.evictAll()
        darkPaths.clear()
        return true
    }

    private fun optics(mask: Bitmap, profile: Profile, insetQuarters: Int, sharp: Boolean): Optics {
        val key = Key(GlassGeometry.contourKey(mask), profile, insetQuarters, sharp)
        cache[key]?.let { return it }
        val inset = if (insetQuarters > 0) insetQuarters * .25f + 1f else 0f
        val width = profile.width
        val softness = profile.softness
        val f = GlassGeometry.lightField(mask)
        val w = mask.width
        val h = mask.height
        val core = max(.78f, min(w, h) * (.0035f + .030f * width / 100f))
        val halo = core * (1.2f + softness * .021f)
        val feather = .08f + softness * .0018f
        val curve = FloatArray((halo * 32).roundToInt().coerceAtLeast(1)) { step ->
            val depth = step / 8f
            if (sharp) return@FloatArray SpecularRidge.intensity(depth, core, softness)
            val specular = exp(-.5f * (depth / (core * .68f)).pow(2))
            val inner = exp(-.5f * ((depth - core * 1.95f) / (core * .42f)).pow(2))
            (1f - feather) * specular + feather * exp(-.5f * (depth / halo).pow(2)) + .14f * inner
        }
        val alpha = FloatArray(w * h) { i ->
            val coverage = (f.alpha[i].toInt() and 255) / 255f
            if (f.depth[i] < inset) return@FloatArray 0f
            val sample = max(f.depth[i] - inset - .5f, 0f) * 8f
            val step = sample.toInt()
            if (step + 1 < curve.size) coverage * (curve[step] + (curve[step + 1] - curve[step]) * (sample - step)) else 0f
        }
        // Smooth the sampled distance field in both axes, then re-apply the
        // native coverage. This avoids stair steps without bleeding outside.
        val horizontal = FloatArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                val left = if (x > 0) alpha[i - 1] else 0f
                val right = if (x + 1 < w) alpha[i + 1] else 0f
                horizontal[i] = left + 2f * alpha[i] + right
            }
        }
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            val aboveRow = (y - 1) * w
            val belowRow = (y + 1) * w
            for (x in 0 until w) {
                val i = row + x
                val above = if (y > 0) horizontal[aboveRow + x] else 0f
                val below = if (y + 1 < h) horizontal[belowRow + x] else 0f
                val sum = above + 2f * horizontal[i] + below
                val coverage = (f.alpha[i].toInt() and 255) / 255f
                val inside = if (inset > 0f) (f.depth[i] - inset).coerceIn(0f, 1f) else 1f
                val coreAlpha = (if (sharp) alpha[i] * .99f + sum / 16f * .01f else alpha[i] * .88f + sum / 16f * .12f) * inside
                pixels[i] = Color.argb((minOf(coverage, coreAlpha) * 255f).roundToInt().coerceIn(0, 255), 255, 255, 255)
            }
        }
        val image = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val shape = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            if (Build.VERSION.SDK_INT >= 33) setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            shader = ComposeShader(lighting(0f, 0f, profile), shape, PorterDuff.Mode.DST_IN)
        }
        return Optics(image, shape, paint, profile).also { cache.put(key, it) }
    }

    @Synchronized
    fun drawPath(
        canvas: Canvas,
        path: Path,
        bounds: RectF,
        view: View?,
        strengthScale: Float,
        surface: Int,
        highlight: Boolean = true,
    ) {
        if (strengthScale <= 0 || bounds.isEmpty || surface !in profiles.indices) return
        val profile = profiles[surface]
        val contour = darkContours[surface]
        val density = view?.resources?.displayMetrics?.density ?: Resources.getSystem().displayMetrics.density
        val offset = if (contour.opacity > 0 && !contour.overlap) 2f * contour.widthDp * density else 0f
        if (contour.overlap) drawDarkPath(canvas, path, contour, density)
        if (highlight && profile.enabled && profile.strength > 0) {
            val line = density * (.34f + profile.width * .008f)
            vectorPaint.shader = lighting(bounds.centerX(), bounds.centerY(), profile)
            val alpha = (profile.strength * 255 / 100f * strengthScale).toInt().coerceIn(0, 255)
            val save = canvas.save()
            try {
                canvas.clipPath(path)
                if (offset > 0f) {
                    vectorPaint.strokeWidth = offset
                    contourBand.rewind()
                    if (vectorPaint.getFillPath(path, contourBand)) canvas.clipOutPath(contourBand)
                }
                if (profile.softness > 0) {
                    vectorPaint.strokeWidth = offset + line * (2.6f + profile.softness * .051f)
                    vectorPaint.alpha = (alpha * (.12f + profile.softness * .001f)).toInt()
                    canvas.drawPath(path, vectorPaint)
                }
                vectorPaint.strokeWidth = offset + line * 1.65f
                vectorPaint.alpha = alpha
                canvas.drawPath(path, vectorPaint)
            } finally {
                canvas.restoreToCount(save)
            }
        }
        if (!contour.overlap) drawDarkPath(canvas, path, contour, density)
    }

    private fun drawDarkPath(canvas: Canvas, path: Path, contour: DarkContour, density: Float) {
        if (contour.opacity == 0) return
        val width = 2f * contour.widthDp * density
        val generation = if (Build.VERSION.SDK_INT >= 34) path.generationId else null
        val cached = darkPaths[path]
        val bands = if (generation != null && cached?.generation == generation && cached.width == width &&
            cached.contour == contour
        ) cached.bands else {
            makeDarkPathBands(path, width, contour).also {
                if (generation != null) darkPaths[path] = DarkPath(generation, width, contour, it)
            }
        }
        for (band in bands) {
            darkPathPaint.alpha = band.alpha
            canvas.drawPath(band.path, darkPathPaint)
        }
    }

    private fun makeDarkPathBands(path: Path, width: Float, contour: DarkContour): List<DarkPathBand> {
        val alpha = contour.opacity / 100f
        val feather = width * contour.softness * .0082f
        fun band(strokeWidth: Float, opacity: Float): DarkPathBand? {
            darkPathStroke.strokeWidth = strokeWidth
            darkPathStrokeArea.rewind()
            val innerBand = Path()
            if (!darkPathStroke.getFillPath(path, darkPathStrokeArea) ||
                !innerBand.op(darkPathStrokeArea, path, Path.Op.INTERSECT)
            ) return null
            return DarkPathBand(innerBand, (opacity * 255f).roundToInt())
        }
        if (feather == 0f) return listOfNotNull(band(width, alpha))
        val outer = alpha * .22f
        val middle = alpha * .55f
        return listOfNotNull(
            band(width, outer),
            band(width - feather * .43f, (middle - outer) / (1f - outer)),
            band(width - feather, (alpha - middle) / (1f - middle)),
        )
    }

    @Synchronized
    fun draw(
        canvas: Canvas,
        bounds: Rect,
        mask: Bitmap,
        view: View?,
        liquid: Boolean,
        shareRim: Boolean = false,
        surface: Int = EdgeSettings.SURFACE_ICONS,
        displayEdge: Float = minOf(bounds.width(), bounds.height()).toFloat(),
        density: Float = Resources.getSystem().displayMetrics.density,
    ) {
        if (bounds.isEmpty || surface !in profiles.indices) return
        val profile = profiles[surface]
        val contour = darkContours[surface]
        if (contour.overlap) drawDark(canvas, bounds, mask, contour, displayEdge, density)
        if (profile.enabled && liquid && profile.strength > 0) {
            val inset = if (contour.opacity > 0 && !contour.overlap)
                (maskWidth(contour, mask, displayEdge, density) * 4f).roundToInt().coerceAtLeast(1) else 0
            drawOptics(canvas, bounds, optics(mask, profile, inset, surface == EdgeSettings.SURFACE_ICONS))
        }
        if (!contour.overlap) drawDark(canvas, bounds, mask, contour, displayEdge, density)
    }

    private val scratchShapeMatrix = Matrix()
    private val scratchSourceRect = RectF()
    private val scratchDestRect = RectF()

    private fun drawOptics(canvas: Canvas, bounds: Rect, optics: Optics) {
        if (!optics.placed || optics.bounds != bounds) {
            scratchSourceRect.set(0f, 0f, optics.image.width.toFloat(), optics.image.height.toFloat())
            scratchDestRect.set(bounds)
            scratchShapeMatrix.setRectToRect(scratchSourceRect, scratchDestRect, Matrix.ScaleToFit.FILL)
            optics.shape.setLocalMatrix(scratchShapeMatrix)
            optics.bounds.set(bounds)
            optics.placed = true
        }
        lighting(bounds.exactCenterX(), bounds.exactCenterY(), optics.profile)
        optics.paint.alpha = optics.profile.strength * 255 / 100
        canvas.drawRect(bounds, optics.paint)
    }
}
