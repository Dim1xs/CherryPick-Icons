package com.cosmod.launcherglass.xposed

import android.graphics.*

/** Lightweight finish: a dark upper face and a luminous lower bevel, like the timer card. */
internal object GlassFrame {
    private val scratchRect = ThreadLocal.withInitial { RectF() }
    private val scratchPath = ThreadLocal.withInitial { Path() }
    private val scratchPaint = ThreadLocal.withInitial { Paint(Paint.ANTI_ALIAS_FLAG) }

    fun draw(canvas: Canvas, bounds: Rect, radius: Float, shade: Int, glow: Int, rim: Int, path: Path? = null) {
        if (bounds.isEmpty) return
        val rect = scratchRect.get()!!.apply { set(bounds) }
        val shape = path ?: scratchPath.get()!!.apply {
            rewind()
            addRoundRect(rect, radius, radius, Path.Direction.CW)
        }
        val paint = scratchPaint.get()!!.apply {
            reset()
            isAntiAlias = true
        }
        val save = canvas.save()
        try {
            canvas.clipPath(shape)
            fun alpha(percent: Int, scale: Float) = ((percent.coerceIn(0, 100) / 100f) * 255 * scale).toInt().coerceIn(0, 255)
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                intArrayOf(Color.argb(alpha(shade, 1f), 0, 0, 0), Color.argb(alpha(shade, .62f), 0, 0, 0), Color.TRANSPARENT),
                floatArrayOf(0f, .6f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(rect, paint)
            paint.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(alpha(glow, .45f), 222, 232, 213)),
                floatArrayOf(0f, .65f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(rect, paint)
            paint.style = Paint.Style.STROKE
            // Stroke is clipped to the inside, keeping it within the photo's mask.
            paint.strokeWidth = (minOf(rect.width(), rect.height()) * .012f).coerceIn(1.5f, 4f)
            paint.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                intArrayOf(
                    Color.argb(alpha(rim, .22f), 255, 255, 255),
                    Color.argb(alpha(rim, .12f), 255, 255, 255),
                    Color.argb(alpha(rim, 1f), 235, 244, 227),
                ),
                floatArrayOf(0f, .45f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(shape, paint)
        } finally {
            paint.shader = null
            canvas.restoreToCount(save)
        }
    }
}
