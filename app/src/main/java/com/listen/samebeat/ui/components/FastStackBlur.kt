package com.listen.samebeat.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Fast, zero-dependency in-memory StackBlur for API 26–30 (Android 8.1) Liquid Glass
 * album backdrops. Runs on a small ~180x180 bitmap off the main thread and
 * caches the blurred result per URL/size/radius so re-opens and sheet transitions are instant.
 */
object FastStackBlur {

    private val cache = object : LruCache<String, Bitmap>(12) {}

    fun getCached(key: String): Bitmap? = synchronized(cache) {
        cache.get(key)?.takeIf { !it.isRecycled }
    }

    fun putCached(key: String, bitmap: Bitmap) {
        synchronized(cache) {
            cache.put(key, bitmap)
        }
    }

    /**
     * Produces a blurred ARGB_8888 copy of [source] using Mario Klingemann's StackBlur.
     * Downscales if larger than [maxDim] so CPU and memory remain tiny on 3 GB RAM devices.
     */
    fun blur(source: Bitmap, radius: Int = 7, maxDim: Int = 180): Bitmap {
        val safeRadius = radius.coerceIn(2, 24)
        val w0 = source.width.coerceAtLeast(1)
        val h0 = source.height.coerceAtLeast(1)
        val scale = min(1f, maxDim.toFloat() / max(w0, h0).toFloat())
        val w = max(1, (w0 * scale).toInt())
        val h = max(1, (h0 * scale).toInt())

        val scaled = if (source.config == Bitmap.Config.ARGB_8888 && w == w0 && h == h0) {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            val tmp = Bitmap.createScaledBitmap(source, w, h, true)
            if (tmp.config == Bitmap.Config.ARGB_8888 && tmp.isMutable) {
                tmp
            } else {
                val copy = tmp.copy(Bitmap.Config.ARGB_8888, true)
                if (tmp !== source) tmp.recycle()
                copy
            }
        }

        val pix = IntArray(w * h)
        scaled.getPixels(pix, 0, w, 0, 0, w, h)

        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = safeRadius + safeRadius + 1

        val r = IntArray(wh)
        val g = IntArray(wh)
        val b = IntArray(wh)
        var rsum: Int
        var gsum: Int
        var bsum: Int
        var x: Int
        var y: Int
        var i: Int
        var p: Int
        var yp: Int
        var yi = 0
        var yw = 0

        val vmin = IntArray(max(w, h))
        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum)
        for (idx in dv.indices) {
            dv[idx] = idx / divsum
        }

        val stack = Array(div) { IntArray(3) }
        var stackpointer: Int
        var stackstart: Int
        var sir: IntArray
        var rbs: Int
        val r1 = safeRadius + 1
        var routsum: Int
        var goutsum: Int
        var boutsum: Int
        var rinsum: Int
        var ginsum: Int
        var binsum: Int

        y = 0
        while (y < h) {
            rinsum = 0; ginsum = 0; binsum = 0
            routsum = 0; goutsum = 0; boutsum = 0
            rsum = 0; gsum = 0; bsum = 0
            i = -safeRadius
            while (i <= safeRadius) {
                p = pix[yi + min(wm, max(i, 0))]
                sir = stack[i + safeRadius]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rbs = r1 - abs(i)
                rsum += sir[0] * rbs
                gsum += sir[1] * rbs
                bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                i++
            }
            stackpointer = safeRadius

            x = 0
            while (x < w) {
                r[yi] = dv[rsum]
                g[yi] = dv[gsum]
                b[yi] = dv[bsum]

                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum

                stackstart = stackpointer - safeRadius + div
                sir = stack[stackstart % div]

                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]

                if (y == 0) {
                    vmin[x] = min(x + safeRadius + 1, wm)
                }
                p = pix[yw + vmin[x]]

                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff

                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]

                rsum += rinsum
                gsum += ginsum
                bsum += binsum

                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]

                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]

                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]

                yi++
                x++
            }
            yw += w
            y++
        }

        x = 0
        while (x < w) {
            rinsum = 0; ginsum = 0; binsum = 0
            routsum = 0; goutsum = 0; boutsum = 0
            rsum = 0; gsum = 0; bsum = 0
            yp = -safeRadius * w
            i = -safeRadius
            while (i <= safeRadius) {
                yi = max(0, yp) + x
                sir = stack[i + safeRadius]
                sir[0] = r[yi]
                sir[1] = g[yi]
                sir[2] = b[yi]
                rbs = r1 - abs(i)
                rsum += r[yi] * rbs
                gsum += g[yi] * rbs
                bsum += b[yi] * rbs
                if (i > 0) {
                    rinsum += sir[0]
                    ginsum += sir[1]
                    binsum += sir[2]
                } else {
                    routsum += sir[0]
                    goutsum += sir[1]
                    boutsum += sir[2]
                }
                if (i < hm) {
                    yp += w
                }
                i++
            }
            yi = x
            stackpointer = safeRadius
            y = 0
            while (y < h) {
                pix[yi] = (0xff000000.toInt() or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum])

                rsum -= routsum
                gsum -= goutsum
                bsum -= boutsum

                stackstart = stackpointer - safeRadius + div
                sir = stack[stackstart % div]

                routsum -= sir[0]
                goutsum -= sir[1]
                boutsum -= sir[2]

                if (x == 0) {
                    vmin[y] = min(y + r1, hm) * w
                }
                p = x + vmin[y]

                sir[0] = r[p]
                sir[1] = g[p]
                sir[2] = b[p]

                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]

                rsum += rinsum
                gsum += ginsum
                bsum += binsum

                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]

                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]

                rinsum -= sir[0]
                ginsum -= sir[1]
                binsum -= sir[2]

                yi += w
                y++
            }
            x++
        }

        scaled.setPixels(pix, 0, w, 0, 0, w, h)
        return scaled
    }
}
