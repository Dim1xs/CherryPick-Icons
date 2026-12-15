package com.cosmod.launcherglass.util

import kotlin.math.sqrt

/** Exact squared Euclidean transform. Baked per contour, never evaluated on live frames. */
internal object EuclideanDistance {
    fun transform(values: FloatArray, width: Int, height: Int) {
        require(width > 0 && height > 0 && values.size == width * height)
        val count = maxOf(width, height)
        val input = FloatArray(count)
        val output = FloatArray(count)
        val vertices = IntArray(count)
        val boundaries = DoubleArray(count + 1)
        fun line(length: Int) {
            var last = 0
            vertices[0] = 0
            boundaries[0] = Double.NEGATIVE_INFINITY
            boundaries[1] = Double.POSITIVE_INFINITY
            for (q in 1 until length) {
                var split: Double
                while (true) {
                    val v = vertices[last]
                    split = ((input[q].toDouble() + q.toDouble() * q) - (input[v].toDouble() + v.toDouble() * v)) / (2.0 * (q - v))
                    if (last == 0 || split > boundaries[last]) break
                    last--
                }
                vertices[++last] = q
                boundaries[last] = split
                boundaries[last + 1] = Double.POSITIVE_INFINITY
            }
            last = 0
            for (q in 0 until length) {
                while (boundaries[last + 1] < q) last++
                val d = q - vertices[last]
                output[q] = d.toFloat() * d + input[vertices[last]]
            }
        }
        for (y in 0 until height) {
            for (x in 0 until width) input[x] = values[y * width + x]
            line(width)
            for (x in 0 until width) values[y * width + x] = output[x]
        }
        for (x in 0 until width) {
            for (y in 0 until height) input[y] = values[y * width + x]
            line(height)
            for (y in 0 until height) values[y * width + x] = output[y]
        }
    }

    /**
     * Exact 1px-padded subpixel Euclidean distance field from [alpha] coverage.
     * Padding guarantees that shapes touching bitmap edges are measured against
     * transparent outside space rather than clamping to the border row/column.
     */
    fun subpixelDepth(alpha: ByteArray, width: Int, height: Int): FloatArray {
        require(width > 0 && height > 0 && alpha.size == width * height)
        val pw = width + 2
        val ph = height + 2
        val pa = FloatArray(pw * ph)
        for (y in 0 until height) {
            val srcRow = y * width
            val dstRow = (y + 1) * pw + 1
            for (x in 0 until width) {
                pa[dstRow + x] = (alpha[srcRow + x].toInt() and 255) / 255f
            }
        }

        val inf = 1e12f
        val rowDist = FloatArray(pw * ph)
        val argX = IntArray(pw * ph)
        val vertices = IntArray(ph)
        val boundaries = DoubleArray(ph + 1)
        val result = FloatArray(width * height) { Float.POSITIVE_INFINITY }

        fun accumulate(threshold: Float) {
            for (y in 0 until ph) {
                val row = y * pw
                var last = -1
                for (x in 0 until pw) {
                    if (pa[row + x] < threshold) last = x
                    if (last >= 0) {
                        val d = x - last
                        rowDist[row + x] = (d * d).toFloat()
                        argX[row + x] = last
                    } else {
                        rowDist[row + x] = inf
                        argX[row + x] = -1
                    }
                }
                last = -1
                for (x in pw - 1 downTo 0) {
                    if (pa[row + x] < threshold) last = x
                    if (last >= 0) {
                        val d = last - x
                        val d2 = (d * d).toFloat()
                        val prevIdx = argX[row + x]
                        if (d2 < rowDist[row + x] ||
                            (d2 == rowDist[row + x] && prevIdx >= 0 && pa[row + last] < pa[row + prevIdx])
                        ) {
                            rowDist[row + x] = d2
                            argX[row + x] = last
                        }
                    }
                }
            }

            for (x in 1..width) {
                var last = -1
                for (q in 0 until ph) {
                    val fq = rowDist[q * pw + x]
                    if (fq >= inf) continue
                    if (last < 0) {
                        vertices[0] = q
                        boundaries[0] = Double.NEGATIVE_INFINITY
                        boundaries[1] = Double.POSITIVE_INFINITY
                        last = 0
                        continue
                    }
                    var split: Double
                    while (true) {
                        val v = vertices[last]
                        val fv = rowDist[v * pw + x]
                        split = ((fq.toDouble() + q.toDouble() * q) - (fv.toDouble() + v.toDouble() * v)) / (2.0 * (q - v))
                        if (last == 0 || split > boundaries[last]) break
                        last--
                    }
                    vertices[++last] = q
                    boundaries[last] = split
                    boundaries[last + 1] = Double.POSITIVE_INFINITY
                }
                if (last < 0) continue

                var k = 0
                for (y in 1..height) {
                    while (k < last && boundaries[k + 1] < y) k++
                    var best = Float.POSITIVE_INFINITY
                    val from = maxOf(0, k - 1)
                    val to = minOf(last, k + 1)
                    for (idx in from..to) {
                        val r = vertices[idx]
                        val bx = argX[r * pw + x]
                        if (bx >= 0) {
                            val dx = (x - bx).toFloat()
                            val dy = (y - r).toFloat()
                            val candidate = sqrt(dx * dx + dy * dy) + pa[r * pw + bx]
                            if (candidate < best) best = candidate
                        }
                    }
                    val outIdx = (y - 1) * width + (x - 1)
                    if (best < result[outIdx]) result[outIdx] = best
                }
            }
        }

        accumulate(1f)
        accumulate(0.5f)
        accumulate(0.001f)
        return result
    }
}
