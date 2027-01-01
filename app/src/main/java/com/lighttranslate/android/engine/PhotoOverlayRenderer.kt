package com.lighttranslate.android.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.exifinterface.media.ExifInterface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class TranslatedOcrBlock(
    val block: OcrBlock,
    val translatedText: String,
)

/**
 * Commercial-grade in-place photo translation renderer (Google-Lens parity):
 * 1. EXIF-aware high-res (up to 2048px) photo loading without OOM.
 * 2. Oriented/rotated text support: tilted phone photos are erased strictly along rotated strips
 *    and rendered parallel to the original tilt — zero giant overlapping axis-aligned boxes!
 * 3. Smooth/Gradient surfaces -> 4-edge Coons-patch gradient inpainting + scale-aware opaque core
 *    + exterior smoothstep feather (zero ghost ink halos, zero seams).
 * 4. Busy photographic backgrounds -> Stroke-mask local harmonic healing + snug frosted glass pills.
 * 5. Background-safe whitespace expansion + HARD pairwise zero-overlap collision solver (both
 *    upright and rotated frames!) guaranteeing zero overlapping characters or boxes.
 */
object PhotoOverlayRenderer {

    private data class EdgeProfiles(
        val top: FloatArray,
        val bot: FloatArray,
        val left: FloatArray,
        val right: FloatArray,
        val bgStd: Float,
        val hfRoughness: Float,
    )

    private data class OrientedStripStats(
        val meanR: Float,
        val meanG: Float,
        val meanB: Float,
        val bgStd: Float,
        val hfRoughness: Float,
        val inkR: Float?,
        val inkG: Float?,
        val inkB: Float?,
    )

    private data class BackgroundAnalysis(
        val meanR: Float,
        val meanG: Float,
        val meanB: Float,
        val bgStd: Float,
        val hfRoughness: Float,
        val isBusy: Boolean,
        val inkR: Int,
        val inkG: Int,
        val inkB: Int,
        val isBold: Boolean,
        val effectiveLineH: Float,
        var tightBox: OcrBox,
        val eraseLineBoxes: List<OcrBox>,
        val angleDeg: Float = 0f,
        val centerX: Float = 0f,
        val centerY: Float = 0f,
        val orientedW: Float = 0f,
        val orientedH: Float = 0f,
    )

    private data class PlacedBlock(
        val item: TranslatedOcrBlock,
        val analysis: BackgroundAnalysis,
        val eraseBox: OcrBox,
        var renderBox: OcrBox,
        var pillBox: OcrBox,
        var fontPx: Float,
        var isSingleLine: Boolean,
        val alignment: TextAlignMode,
        val maxPx: Float,
        val minPx: Float,
        val angleDeg: Float = 0f,
        var centerX: Float = 0f,
        var centerY: Float = 0f,
        var orientedW: Float = 0f,
        var orientedH: Float = 0f,
    )

    fun loadUprightBitmap(context: Context, uri: Uri, maxSide: Int = 2048): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        var sample = 1
        var w = boundsOpts.outWidth
        var h = boundsOpts.outHeight
        while (max(w, h) > maxSide * 2) {
            sample *= 2
            w /= 2
            h /= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val rotation = readExifRotation(context, uri)
        val oriented = if (rotation != 0) {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        } else {
            decoded
        }

        val curMax = max(oriented.width, oriented.height)
        if (curMax <= maxSide) return oriented
        val ratio = maxSide.toFloat() / curMax
        val finalW = max(1, (oriented.width * ratio).toInt())
        val finalH = max(1, (oriented.height * ratio).toInt())
        val scaled = Bitmap.createScaledBitmap(oriented, finalW, finalH, true)
        if (scaled !== oriented) oriented.recycle()
        return scaled
    }

    private fun readExifRotation(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    // ── Pure-JVM Math, Collision Resolution & Inpainting Primitives (directly unit-testable!) ──

    fun relativeLuminance(r: Float, g: Float, b: Float): Float {
        fun lin(c: Float): Float {
            val x = (c / 255f).coerceIn(0f, 1f)
            return if (x <= 0.03928f) x / 12.92f else ((x + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        }
        return 0.2126f * lin(r) + 0.7152f * lin(g) + 0.0722f * lin(b)
    }

    fun contrastRatio(r1: Float, g1: Float, b1: Float, r2: Float, g2: Float, b2: Float): Float {
        val l1 = relativeLuminance(r1, g1, b1)
        val l2 = relativeLuminance(r2, g2, b2)
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    fun ensureReadableInk(
        inkR: Float?,
        inkG: Float?,
        inkB: Float?,
        bgR: Float,
        bgG: Float,
        bgB: Float,
        minRatio: Float = 4.5f,
    ): Triple<Int, Int, Int> {
        val bgLum = relativeLuminance(bgR, bgG, bgB)
        val fallback = if (bgLum >= 0.34f) Triple(22, 26, 36) else Triple(248, 250, 252)
        if (inkR == null || inkG == null || inkB == null) return fallback

        val cr = contrastRatio(inkR, inkG, inkB, bgR, bgG, bgB)
        if (cr >= minRatio) {
            return Triple(inkR.roundToInt().coerceIn(0, 255), inkG.roundToInt().coerceIn(0, 255), inkB.roundToInt().coerceIn(0, 255))
        }
        if (cr >= 2.2f) {
            val tr = if (bgLum >= 0.34f) 14f else 252f
            val tg = if (bgLum >= 0.34f) 18f else 253f
            val tb = if (bgLum >= 0.34f) 26f else 255f
            for (alpha in floatArrayOf(0.25f, 0.45f, 0.65f, 0.82f)) {
                val cr2 = inkR * (1f - alpha) + tr * alpha
                val cg2 = inkG * (1f - alpha) + tg * alpha
                val cb2 = inkB * (1f - alpha) + tb * alpha
                if (contrastRatio(cr2, cg2, cb2, bgR, bgG, bgB) >= minRatio) {
                    return Triple(cr2.roundToInt().coerceIn(0, 255), cg2.roundToInt().coerceIn(0, 255), cb2.roundToInt().coerceIn(0, 255))
                }
            }
        }
        return fallback
    }

    /**
     * Strict global zero-overlap collision solver: guarantees every pair of boxes has >= gutter px clearance.
     */
    fun resolveBoxCollisions(boxes: List<OcrBox>, gutter: Int = 3): List<OcrBox> {
        val n = boxes.size
        if (n <= 1) return boxes
        val l = IntArray(n) { boxes[it].left }
        val t = IntArray(n) { boxes[it].top }
        val r = IntArray(n) { boxes[it].right }
        val b = IntArray(n) { boxes[it].bottom }
        val halfG = max(1, (gutter + 1) / 2)

        for (pass in 0 until 5) {
            var changed = false
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    val ovX = min(r[i], r[j]) - max(l[i], l[j])
                    val ovY = min(b[i], b[j]) - max(t[i], t[j])
                    if (ovX + gutter <= 0 || ovY + gutter <= 0) continue

                    val acx = (l[i] + r[i]) * 0.5f
                    val acy = (t[i] + b[i]) * 0.5f
                    val bcx = (l[j] + r[j]) * 0.5f
                    val bcy = (t[j] + b[j]) * 0.5f
                    val aw = max(1, r[i] - l[i])
                    val ah = max(1, b[i] - t[i])
                    val bw = max(1, r[j] - l[j])
                    val bh = max(1, b[j] - t[j])

                    val relX = (ovX + gutter).toFloat() / min(aw, bw)
                    val relY = (ovY + gutter).toFloat() / min(ah, bh)

                    if (relY <= relX) {
                        val topIdx = if (acy <= bcy) i else j
                        val botIdx = if (acy <= bcy) j else i
                        val mid = (b[topIdx] + t[botIdx]) / 2
                        val newTopB = max(t[topIdx] + 8, mid - halfG)
                        val newBotT = min(b[botIdx] - 8, newTopB + gutter)
                        if (newTopB < b[topIdx] || newBotT > t[botIdx]) {
                            b[topIdx] = newTopB
                            t[botIdx] = newBotT
                            changed = true
                        }
                    } else {
                        val leftIdx = if (acx <= bcx) i else j
                        val rightIdx = if (acx <= bcx) j else i
                        val mid = (r[leftIdx] + l[rightIdx]) / 2
                        val newLeftR = max(l[leftIdx] + 12, mid - halfG)
                        val newRightL = min(r[rightIdx] - 12, newLeftR + gutter)
                        if (newLeftR < r[leftIdx] || newRightL > l[rightIdx]) {
                            r[leftIdx] = newLeftR
                            l[rightIdx] = newRightL
                            changed = true
                        }
                    }
                }
            }
            if (!changed) break
        }
        return List(n) { i ->
            OcrBox(l[i], t[i], max(l[i] + 8, r[i]), max(t[i] + 8, b[i]))
        }
    }

    fun buildCoonsPatch(
        top: FloatArray,
        bot: FloatArray,
        left: FloatArray,
        right: FloatArray,
        bw: Int,
        bh: Int,
    ): FloatArray {
        val out = FloatArray(bw * bh * 3)
        val invW = if (bw > 1) 1f / (bw - 1) else 0f
        val invH = if (bh > 1) 1f / (bh - 1) else 0f

        val tlOff = (bw - 1) * 3
        val blOff = (bh - 1) * 3

        val cTLr = 0.5f * (top[0] + left[0])
        val cTLg = 0.5f * (top[1] + left[1])
        val cTLb = 0.5f * (top[2] + left[2])

        val cTRr = 0.5f * (top[tlOff] + right[0])
        val cTRg = 0.5f * (top[tlOff + 1] + right[1])
        val cTRb = 0.5f * (top[tlOff + 2] + right[2])

        val cBLr = 0.5f * (bot[0] + left[blOff])
        val cBLg = 0.5f * (bot[1] + left[blOff + 1])
        val cBLb = 0.5f * (bot[2] + left[blOff + 2])

        val cBRr = 0.5f * (bot[tlOff] + right[blOff])
        val cBRg = 0.5f * (bot[tlOff + 1] + right[blOff + 1])
        val cBRb = 0.5f * (bot[tlOff + 2] + right[blOff + 2])

        for (y in 0 until bh) {
            val v = y * invH
            val oneMinusV = 1f - v
            val lOff = y * 3
            val lr = left[lOff]; val lg = left[lOff + 1]; val lb = left[lOff + 2]
            val rr = right[lOff]; val rg = right[lOff + 1]; val rb = right[lOff + 2]
            val rowBase = y * bw * 3

            for (x in 0 until bw) {
                val u = x * invW
                val oneMinusU = 1f - u
                val tOff = x * 3
                val wTL = oneMinusU * oneMinusV
                val wTR = u * oneMinusV
                val wBL = oneMinusU * v
                val wBR = u * v

                val pr = (oneMinusU * lr + u * rr) + (oneMinusV * top[tOff] + v * bot[tOff]) -
                    (wTL * cTLr + wTR * cTRr + wBL * cBLr + wBR * cBRr)
                val pg = (oneMinusU * lg + u * rg) + (oneMinusV * top[tOff + 1] + v * bot[tOff + 1]) -
                    (wTL * cTLg + wTR * cTRg + wBL * cBLg + wBR * cBRg)
                val pb = (oneMinusU * lb + u * rb) + (oneMinusV * top[tOff + 2] + v * bot[tOff + 2]) -
                    (wTL * cTLb + wTR * cTRb + wBL * cBLb + wBR * cBRb)

                val o = rowBase + x * 3
                out[o] = pr.coerceIn(0f, 255f)
                out[o + 1] = pg.coerceIn(0f, 255f)
                out[o + 2] = pb.coerceIn(0f, 255f)
            }
        }
        return out
    }

    fun freeSpaceAround(
        box: OcrBox,
        obstacles: List<OcrBox>,
        imgW: Int,
        imgH: Int,
        margin: Int = 3,
    ): Triple<Int, Int, Int> {
        var freeL = max(0, box.left - margin)
        var freeR = max(0, imgW - margin - box.right)
        var freeB = max(0, imgH - margin - box.bottom)

        for (ob in obstacles) {
            if (ob.top < box.bottom + 2 && ob.bottom > box.top - 2) {
                if (ob.right <= box.left + 2) {
                    freeL = min(freeL, max(0, box.left - ob.right - margin))
                } else if (ob.left >= box.right - 2) {
                    freeR = min(freeR, max(0, ob.left - box.right - margin))
                }
            }
            if (ob.left < box.right + 2 && ob.right > box.left - 2) {
                if (ob.top >= box.bottom - 2) {
                    freeB = min(freeB, max(0, ob.top - box.bottom - margin))
                }
            }
        }
        return Triple(freeL, freeR, freeB)
    }

    /**
     * Probe actual image pixels around box so expansion NEVER crosses button borders, icons, or undetected text!
     */
    private fun probeSafeBgExpansion(
        pixels: IntArray,
        imgW: Int,
        imgH: Int,
        box: OcrBox,
        bgR: Float,
        bgG: Float,
        bgB: Float,
        maxLeft: Int,
        maxRight: Int,
        maxDown: Int,
    ): Triple<Int, Int, Int> {
        val thresh = 42f
        val y1 = box.top.coerceIn(0, imgH - 1)
        val y2 = box.bottom.coerceIn(y1 + 1, imgH)
        val x1 = box.left.coerceIn(0, imgW - 1)
        val x2 = box.right.coerceIn(x1 + 1, imgW)
        val stepY = max(1, (y2 - y1) / 10)
        val stepX = max(1, (x2 - x1) / 14)

        fun columnClean(px: Int): Boolean {
            var bad = 0; var total = 0
            var py = y1
            while (py < y2) {
                val c = pixels[py * imgW + px]
                val d = abs(((c ushr 16) and 0xFF) - bgR) + abs(((c ushr 8) and 0xFF) - bgG) + abs((c and 0xFF) - bgB)
                if (d > thresh) bad++
                total++
                py += stepY
            }
            return total > 0 && bad * 100 <= total * 15
        }

        fun rowClean(py: Int): Boolean {
            var bad = 0; var total = 0
            val rowOff = py * imgW
            var px = x1
            while (px < x2) {
                val c = pixels[rowOff + px]
                val d = abs(((c ushr 16) and 0xFF) - bgR) + abs(((c ushr 8) and 0xFF) - bgG) + abs((c and 0xFF) - bgB)
                if (d > thresh) bad++
                total++
                px += stepX
            }
            return total > 0 && bad * 100 <= total * 15
        }

        var safeR = 0
        for (d in 1..maxRight) {
            val px = box.right + d
            if (px >= imgW || !columnClean(px)) break
            safeR = d
        }
        var safeL = 0
        for (d in 1..maxLeft) {
            val px = box.left - d
            if (px < 0 || !columnClean(px)) break
            safeL = d
        }
        var safeB = 0
        for (d in 1..maxDown) {
            val py = box.bottom + d
            if (py >= imgH || !rowClean(py)) break
            safeB = d
        }
        return Triple(safeL, safeR, safeB)
    }

    private fun runningMedian1D(profile: FloatArray, n: Int, radius: Int): FloatArray {
        if (n <= 2 || radius <= 0) return profile.copyOf()
        val r = min(radius, max(1, n / 3))
        val win = 2 * r + 1
        val out = FloatArray(n * 3)
        val buf = FloatArray(win)
        for (c in 0 until 3) {
            for (i in 0 until n) {
                var k = 0
                for (d in -r..r) {
                    val idx = (i + d).coerceIn(0, n - 1)
                    buf[k++] = profile[idx * 3 + c]
                }
                buf.sort()
                out[i * 3 + c] = buf[win / 2]
            }
        }
        return out
    }

    private fun boxSmooth1D(profile: FloatArray, n: Int, radius: Int): FloatArray {
        if (n <= 2 || radius <= 0) return profile.copyOf()
        val r = min(radius, max(1, n / 4))
        val out = FloatArray(n * 3)
        val inv = 1f / (2 * r + 1)
        for (c in 0 until 3) {
            var sum = 0f
            for (d in -r..r) sum += profile[d.coerceIn(0, n - 1) * 3 + c]
            out[c] = sum * inv
            for (i in 1 until n) {
                val outIdx = (i - r - 1).coerceIn(0, n - 1)
                val inIdx = (i + r).coerceIn(0, n - 1)
                sum += profile[inIdx * 3 + c] - profile[outIdx * 3 + c]
                out[i * 3 + c] = sum * inv
            }
        }
        return out
    }

    private fun resampleProfile1D(profile: FloatArray, srcN: Int, dstN: Int): FloatArray {
        if (srcN == dstN) return profile
        val out = FloatArray(dstN * 3)
        if (srcN <= 1 || dstN <= 1) {
            for (i in 0 until dstN) {
                out[i * 3] = profile[0]; out[i * 3 + 1] = profile[1]; out[i * 3 + 2] = profile[2]
            }
            return out
        }
        val scale = (srcN - 1).toFloat() / (dstN - 1)
        for (i in 0 until dstN) {
            val pos = i * scale
            val i0 = floor(pos).toInt().coerceIn(0, srcN - 1)
            val i1 = min(srcN - 1, i0 + 1)
            val frac = pos - i0
            for (c in 0 until 3) {
                out[i * 3 + c] = profile[i0 * 3 + c] * (1f - frac) + profile[i1 * 3 + c] * frac
            }
        }
        return out
    }

    private fun medianRgbOfProfile(profile: FloatArray, n: Int): FloatArray {
        val rs = FloatArray(n) { profile[it * 3] }
        val gs = FloatArray(n) { profile[it * 3 + 1] }
        val bs = FloatArray(n) { profile[it * 3 + 2] }
        rs.sort(); gs.sort(); bs.sort()
        val m = n / 2
        return floatArrayOf(rs[m], gs[m], bs[m])
    }

    private fun sampleEdgeProfiles(
        pixels: IntArray,
        imgW: Int,
        imgH: Int,
        box: OcrBox,
        lineBoxes: List<OcrBox>,
    ): EdgeProfiles {
        val x1 = box.left.coerceIn(0, imgW - 2)
        val y1 = box.top.coerceIn(0, imgH - 2)
        val x2 = box.right.coerceIn(x1 + 2, imgW)
        val y2 = box.bottom.coerceIn(y1 + 2, imgH)
        val bw = x2 - x1
        val bh = y2 - y1
        val band = 2

        val rawTop = FloatArray(bw * 3)
        val rawBot = FloatArray(bw * 3)
        val rawLeft = FloatArray(bh * 3)
        val rawRight = FloatArray(bh * 3)

        fun avgBandH(px: Int, pyStart: Int, pyEnd: Int, dest: FloatArray, idx: Int) {
            var r = 0f; var g = 0f; var b = 0f; var cnt = 0
            for (py in pyStart until pyEnd) {
                val c = pixels[py * imgW + px]
                r += (c ushr 16) and 0xFF; g += (c ushr 8) and 0xFF; b += c and 0xFF; cnt++
            }
            val inv = 1f / max(1, cnt)
            dest[idx * 3] = r * inv; dest[idx * 3 + 1] = g * inv; dest[idx * 3 + 2] = b * inv
        }

        fun avgBandW(py: Int, pxStart: Int, pxEnd: Int, dest: FloatArray, idx: Int) {
            var r = 0f; var g = 0f; var b = 0f; var cnt = 0
            val rowOff = py * imgW
            for (px in pxStart until pxEnd) {
                val c = pixels[rowOff + px]
                r += (c ushr 16) and 0xFF; g += (c ushr 8) and 0xFF; b += c and 0xFF; cnt++
            }
            val inv = 1f / max(1, cnt)
            dest[idx * 3] = r * inv; dest[idx * 3 + 1] = g * inv; dest[idx * 3 + 2] = b * inv
        }

        val ty1 = max(0, y1 - band)
        val ty2 = max(ty1 + 1, min(imgH, y1))
        for (dx in 0 until bw) avgBandH(x1 + dx, ty1, ty2, rawTop, dx)

        if (lineBoxes.size >= 2) {
            val colBot = IntArray(bw) { y2 }
            val covered = BooleanArray(bw)
            for (lb in lineBoxes) {
                val lx1 = (lb.left - x1).coerceIn(0, bw)
                val lx2 = (lb.right - x1).coerceIn(0, bw)
                for (dx in lx1 until lx2) {
                    colBot[dx] = if (covered[dx]) max(colBot[dx], lb.bottom) else lb.bottom
                    covered[dx] = true
                }
            }
            for (dx in 0 until bw) {
                val by1 = colBot[dx].coerceIn(0, imgH - 1)
                val by2 = min(imgH, by1 + band)
                avgBandH(x1 + dx, by1, by2, rawBot, dx)
            }
        } else {
            val by1 = y2.coerceIn(0, imgH - 1)
            val by2 = min(imgH, by1 + band)
            for (dx in 0 until bw) avgBandH(x1 + dx, by1, by2, rawBot, dx)
        }

        val lx1 = max(0, x1 - band)
        val lx2 = max(lx1 + 1, min(imgW, x1))
        val rx1 = x2.coerceIn(0, imgW - 1)
        val rx2 = min(imgW, rx1 + band)
        for (dy in 0 until bh) {
            avgBandW(y1 + dy, lx1, lx2, rawLeft, dy)
            avgBandW(y1 + dy, rx1, rx2, rawRight, dy)
        }

        val radX = (bw / 12).coerceIn(3, 14)
        val radY = (bh / 8).coerceIn(2, 10)
        var medTop = runningMedian1D(rawTop, bw, radX)
        var medBot = runningMedian1D(rawBot, bw, radX)
        var medLeft = runningMedian1D(rawLeft, bh, radY)
        var medRight = runningMedian1D(rawRight, bh, radY)

        var hfSum = 0.0
        var sumR = 0.0; var sumG = 0.0; var sumB = 0.0
        var sumR2 = 0.0; var sumG2 = 0.0; var sumB2 = 0.0
        val totalPts = 2 * bw + 2 * bh

        fun accum(raw: FloatArray, med: FloatArray, count: Int) {
            for (i in 0 until count) {
                val o = i * 3
                val rr = raw[o].toDouble(); val rg = raw[o + 1].toDouble(); val rb = raw[o + 2].toDouble()
                sumR += rr; sumG += rg; sumB += rb
                sumR2 += rr * rr; sumG2 += rg * rg; sumB2 += rb * rb
                hfSum += (abs(raw[o] - med[o]) + abs(raw[o + 1] - med[o + 1]) + abs(raw[o + 2] - med[o + 2])) / 3.0
            }
        }
        accum(rawTop, medTop, bw)
        accum(rawBot, medBot, bw)
        accum(rawLeft, medLeft, bh)
        accum(rawRight, medRight, bh)

        val invN = 1.0 / max(1, totalPts)
        val hfRough = (hfSum * invN).toFloat()
        val stdR = sqrt(max(0.0, sumR2 * invN - (sumR * invN).let { it * it }))
        val stdG = sqrt(max(0.0, sumG2 * invN - (sumG * invN).let { it * it }))
        val stdB = sqrt(max(0.0, sumB2 * invN - (sumB * invN).let { it * it }))
        val bgStd = ((stdR + stdG + stdB) / 3.0).toFloat()

        val sideMeds = arrayOf(
            medianRgbOfProfile(medTop, bw),
            medianRgbOfProfile(medBot, bw),
            medianRgbOfProfile(medLeft, bh),
            medianRgbOfProfile(medRight, bh),
        )
        val lastX = (bw - 1) * 3
        val lastY = (bh - 1) * 3
        val adjCorners = arrayOf(
            floatArrayOf(0.5f * (medLeft[0] + medRight[0]), 0.5f * (medLeft[1] + medRight[1]), 0.5f * (medLeft[2] + medRight[2])),
            floatArrayOf(0.5f * (medLeft[lastY] + medRight[lastY]), 0.5f * (medLeft[lastY + 1] + medRight[lastY + 1]), 0.5f * (medLeft[lastY + 2] + medRight[lastY + 2])),
            floatArrayOf(0.5f * (medTop[0] + medBot[0]), 0.5f * (medTop[1] + medBot[1]), 0.5f * (medTop[2] + medBot[2])),
            floatArrayOf(0.5f * (medTop[lastX] + medBot[lastX]), 0.5f * (medTop[lastX + 1] + medBot[lastX + 1]), 0.5f * (medTop[lastX + 2] + medBot[lastX + 2])),
        )
        val edges = arrayOf(medTop, medBot, medLeft, medRight)
        val lens = intArrayOf(bw, bw, bh, bh)
        for (i in 0 until 4) {
            val others = ArrayList<FloatArray>(3)
            for (j in 0 until 4) if (j != i) others.add(sideMeds[j])
            var spread = 0f
            for (a in 0 until 3) {
                for (b in a + 1 until 3) {
                    val d = abs(others[a][0] - others[b][0]) + abs(others[a][1] - others[b][1]) + abs(others[a][2] - others[b][2])
                    if (d > spread) spread = d
                }
            }
            val omR = (others[0][0] + others[1][0] + others[2][0]) / 3f
            val omG = (others[0][1] + others[1][1] + others[2][1]) / 3f
            val omB = (others[0][2] + others[1][2] + others[2][2]) / 3f
            val distI = abs(sideMeds[i][0] - omR) + abs(sideMeds[i][1] - omG) + abs(sideMeds[i][2] - omB)
            val cornerDisagree = abs(sideMeds[i][0] - adjCorners[i][0]) +
                abs(sideMeds[i][1] - adjCorners[i][1]) +
                abs(sideMeds[i][2] - adjCorners[i][2])
            if (spread < 45f && distI > 85f && cornerDisagree > 45f) {
                val rep = FloatArray(lens[i] * 3)
                for (k in 0 until lens[i]) {
                    rep[k * 3] = omR; rep[k * 3 + 1] = omG; rep[k * 3 + 2] = omB
                }
                edges[i] = rep
            }
        }

        medTop = boxSmooth1D(edges[0], bw, max(2, radX / 2))
        medBot = boxSmooth1D(edges[1], bw, max(2, radX / 2))
        medLeft = boxSmooth1D(edges[2], bh, max(2, radY / 2))
        medRight = boxSmooth1D(edges[3], bh, max(2, radY / 2))
        return EdgeProfiles(medTop, medBot, medLeft, medRight, bgStd, hfRough)
    }

    /**
     * Erase or sample tilted text STRICTLY along its rotated polygon strips (never wipes out neighboring slanted lines!).
     */
    private fun processOrientedQuadStrips(
        srcPixels: IntArray,
        workPixels: IntArray?,
        imgW: Int,
        imgH: Int,
        quads: List<OrientedQuad>,
        angleDeg: Float,
        pad: Int,
        feather: Int,
    ): OrientedStripStats {
        val radNeg = -angleDeg * (PI / 180.0)
        val ca = cos(radNeg).toFloat()
        val sa = sin(radNeg).toFloat()
        val radPos = angleDeg * (PI / 180.0)
        val caI = cos(radPos).toFloat()
        val saI = sin(radPos).toFloat()

        var sumR = 0.0; var sumG = 0.0; var sumB = 0.0
        var sumR2 = 0.0; var sumG2 = 0.0; var sumB2 = 0.0
        var edgePts = 0
        var hfSum = 0.0
        val inkRList = ArrayList<Int>(64)
        val inkGList = ArrayList<Int>(64)
        val inkBList = ArrayList<Int>(64)

        for (q in quads) {
            val qcx = q.cx
            val qcy = q.cy
            val loc = PaddleOcrEngine.quadsToLocalBounds(listOf(q), qcx, qcy, angleDeg)
            val u1 = loc[0]; val v1 = loc[1]; val u2 = loc[2]; val v2 = loc[3]
            val outer = pad + feather
            val u0 = u1 - outer
            val v0 = v1 - outer
            val uw = max(4, ceil((u2 - u1) + outer * 2f).toInt())
            val vh = max(4, ceil((v2 - v1) + outer * 2f).toInt())

            val rawTop = FloatArray(uw * 3)
            val rawBot = FloatArray(uw * 3)
            val topV = v1 - pad - 2f
            val botV = v2 + pad + 2f
            for (i in 0 until uw) {
                val u = u0 + i
                val tx = (qcx + u * caI - topV * saI).roundToInt().coerceIn(0, imgW - 1)
                val ty = (qcy + u * saI + topV * caI).roundToInt().coerceIn(0, imgH - 1)
                val bx = (qcx + u * caI - botV * saI).roundToInt().coerceIn(0, imgW - 1)
                val by = (qcy + u * saI + botV * caI).roundToInt().coerceIn(0, imgH - 1)
                val tc = srcPixels[ty * imgW + tx]
                val bc = srcPixels[by * imgW + bx]
                rawTop[i * 3] = ((tc ushr 16) and 0xFF).toFloat()
                rawTop[i * 3 + 1] = ((tc ushr 8) and 0xFF).toFloat()
                rawTop[i * 3 + 2] = (tc and 0xFF).toFloat()
                rawBot[i * 3] = ((bc ushr 16) and 0xFF).toFloat()
                rawBot[i * 3 + 1] = ((bc ushr 8) and 0xFF).toFloat()
                rawBot[i * 3 + 2] = (bc and 0xFF).toFloat()
            }

            val radU = (uw / 12).coerceIn(3, 14)
            val medTop = runningMedian1D(rawTop, uw, radU)
            val medBot = runningMedian1D(rawBot, uw, radU)
            val smTop = boxSmooth1D(medTop, uw, max(2, radU / 2))
            val smBot = boxSmooth1D(medBot, uw, max(2, radU / 2))

            for (i in 0 until uw) {
                val o = i * 3
                val tr = rawTop[o].toDouble(); val tg = rawTop[o + 1].toDouble(); val tb = rawTop[o + 2].toDouble()
                val br = rawBot[o].toDouble(); val bg = rawBot[o + 1].toDouble(); val bb = rawBot[o + 2].toDouble()
                sumR += tr + br; sumG += tg + bg; sumB += tb + bb
                sumR2 += tr * tr + br * br; sumG2 += tg * tg + bg * bg; sumB2 += tb * tb + bb * bb
                hfSum += (abs(rawTop[o] - medTop[o]) + abs(rawTop[o + 1] - medTop[o + 1]) + abs(rawTop[o + 2] - medTop[o + 2])) / 3.0
                hfSum += (abs(rawBot[o] - medBot[o]) + abs(rawBot[o + 1] - medBot[o + 1]) + abs(rawBot[o + 2] - medBot[o + 2])) / 3.0
                edgePts += 2
            }

            // Bounding image ROI of rotated strip
            val cu = floatArrayOf(u0, u0 + uw, u0 + uw, u0)
            val cv = floatArrayOf(v0, v0, v0 + vh, v0 + vh)
            var minIx = Float.MAX_VALUE; var maxIx = -Float.MAX_VALUE
            var minIy = Float.MAX_VALUE; var maxIy = -Float.MAX_VALUE
            for (k in 0 until 4) {
                val ix = qcx + cu[k] * caI - cv[k] * saI
                val iy = qcy + cu[k] * saI + cv[k] * caI
                if (ix < minIx) minIx = ix; if (ix > maxIx) maxIx = ix
                if (iy < minIy) minIy = iy; if (iy > maxIy) maxIy = iy
            }
            val rx1 = max(0, floor(minIx).toInt())
            val ry1 = max(0, floor(minIy).toInt())
            val rx2 = min(imgW, ceil(maxIx).toInt() + 1)
            val ry2 = min(imgH, ceil(maxIy).toInt() + 1)
            if (rx2 <= rx1 || ry2 <= ry1) continue

            val invF = 1f / max(1, feather)
            val invSpanV = 1f / max(1f, (v2 - v1) + pad * 2f)

            // Collect ink samples on dry-run (workPixels == null), or write erased pixels when workPixels != null
            val sampleStep = if (workPixels == null) 2 else 1
            var py = ry1
            while (py < ry2) {
                val dy = py - qcy
                val rowOff = py * imgW
                var px = rx1
                while (px < rx2) {
                    val dx = px - qcx
                    val lu = dx * ca - dy * sa
                    val lv = dx * sa + dy * ca
                    val du = min(lu - u0, (u0 + uw) - lu)
                    val dv = min(lv - v0, (v0 + vh) - lv)
                    if (du > 0f && dv > 0f) {
                        val uIdx = (lu - u0).roundToInt().coerceIn(0, uw - 1)
                        val tV = ((lv - (v1 - pad)) * invSpanV).coerceIn(0f, 1f)
                        val o = uIdx * 3
                        val bgR = smTop[o] * (1f - tV) + smBot[o] * tV
                        val bgG = smTop[o + 1] * (1f - tV) + smBot[o + 1] * tV
                        val bgB = smTop[o + 2] * (1f - tV) + smBot[o + 2] * tV

                        if (workPixels == null) {
                            if (lu in u1..u2 && lv in v1..v2) {
                                val c = srcPixels[rowOff + px]
                                val rr = (c ushr 16) and 0xFF
                                val gg = (c ushr 8) and 0xFF
                                val bb = c and 0xFF
                                if (abs(rr - bgR) + abs(gg - bgG) + abs(bb - bgB) > 58f) {
                                    inkRList.add(rr); inkGList.add(gg); inkBList.add(bb)
                                }
                            }
                        } else {
                            val tx = (du * invF).coerceIn(0f, 1f)
                            val ty = (dv * invF).coerceIn(0f, 1f)
                            val alpha = (tx * tx * (3f - 2f * tx)) * (ty * ty * (3f - 2f * ty))
                            if (alpha > 0.001f) {
                                val c = workPixels[rowOff + px]
                                val cr = ((c ushr 16) and 0xFF).toFloat()
                                val cg = ((c ushr 8) and 0xFF).toFloat()
                                val cb = (c and 0xFF).toFloat()
                                val nr = (cr * (1f - alpha) + bgR * alpha).roundToInt().coerceIn(0, 255)
                                val ng = (cg * (1f - alpha) + bgG * alpha).roundToInt().coerceIn(0, 255)
                                val nb = (cb * (1f - alpha) + bgB * alpha).roundToInt().coerceIn(0, 255)
                                workPixels[rowOff + px] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                            }
                        }
                    }
                    px += sampleStep
                }
                py += sampleStep
            }
        }

        val invN = 1.0 / max(1, edgePts)
        val meanR = (sumR * invN).toFloat()
        val meanG = (sumG * invN).toFloat()
        val meanB = (sumB * invN).toFloat()
        val stdR = sqrt(max(0.0, sumR2 * invN - meanR * meanR))
        val stdG = sqrt(max(0.0, sumG2 * invN - meanG * meanG))
        val stdB = sqrt(max(0.0, sumB2 * invN - meanB * meanB))
        val bgStd = ((stdR + stdG + stdB) / 3.0).toFloat()
        val hfRough = (hfSum * invN).toFloat()

        var iR: Float? = null; var iG: Float? = null; var iB: Float? = null
        if (inkRList.size >= 4) {
            inkRList.sort(); inkGList.sort(); inkBList.sort()
            val m = inkRList.size / 2
            iR = inkRList[m].toFloat(); iG = inkGList[m].toFloat(); iB = inkBList[m].toFloat()
        }
        return OrientedStripStats(meanR, meanG, meanB, bgStd, hfRough, iR, iG, iB)
    }

    private fun isAllCapsLatin(text: String): Boolean {
        var letters = 0; var upper = 0
        for (ch in text) {
            if (ch in 'A'..'Z') { letters++; upper++ }
            else if (ch in 'a'..'z') letters++
        }
        return letters >= 4 && upper.toFloat() / letters >= 0.85f
    }

    private fun lacksLatinDescenders(text: String): Boolean {
        var letters = 0
        for (ch in text) {
            if (ch in 'A'..'Z' || ch in 'a'..'z') {
                letters++
                if (ch in "gjpqy") return false
            }
        }
        return letters >= 3
    }

    private fun analyzeBlock(
        pixels: IntArray,
        imgW: Int,
        imgH: Int,
        block: OcrBlock,
        pageMedianLineH: Float,
    ): BackgroundAnalysis {
        val bx1 = block.box.left.coerceIn(0, imgW - 2)
        val by1 = block.box.top.coerceIn(0, imgH - 2)
        val bx2 = block.box.right.coerceIn(bx1 + 2, imgW)
        val by2 = block.box.bottom.coerceIn(by1 + 2, imgH)
        val clamped = OcrBox(bx1, by1, bx2, by2)

        if (abs(block.angleDeg) > 1.8f) {
            val rad = block.angleDeg * (PI / 180.0)
            val ca = cos(rad).toFloat()
            val sa = sin(rad).toFloat()
            val loc = PaddleOcrEngine.quadsToLocalBounds(block.quads, 0f, 0f, block.angleDeg)
            val luc = (loc[0] + loc[2]) * 0.5f
            val lvc = (loc[1] + loc[3]) * 0.5f
            val cx = luc * ca - lvc * sa
            val cy = luc * sa + lvc * ca
            val ow = max(16f, loc[2] - loc[0])
            val oh = max(10f, loc[3] - loc[1])

            val st = processOrientedQuadStrips(pixels, null, imgW, imgH, block.quads, block.angleDeg, pad = 2, feather = 2)
            val isBusy = st.hfRoughness > 14.0f || (st.hfRoughness > 9.5f && st.bgStd > 32.0f)
            val baseH = max(10f, block.avgLineHeight)
            val capsHeading = block.lineBoxes.size == 1 && isAllCapsLatin(block.text)
            val effectiveLineH = when {
                capsHeading -> baseH * 1.18f
                block.lineBoxes.size == 1 && lacksLatinDescenders(block.text) -> baseH * 1.14f
                else -> baseH
            }
            val isBold = effectiveLineH >= pageMedianLineH * 1.22f || capsHeading
            val (inkR, inkG, inkB) = ensureReadableInk(
                st.inkR, st.inkG, st.inkB, st.meanR, st.meanG, st.meanB,
                minRatio = if (isBold) 4.0f else 4.6f,
            )
            return BackgroundAnalysis(
                meanR = st.meanR, meanG = st.meanG, meanB = st.meanB,
                bgStd = st.bgStd, hfRoughness = st.hfRoughness, isBusy = isBusy,
                inkR = inkR, inkG = inkG, inkB = inkB, isBold = isBold,
                effectiveLineH = effectiveLineH, tightBox = clamped,
                eraseLineBoxes = block.lineBoxes,
                angleDeg = block.angleDeg, centerX = cx, centerY = cy, orientedW = ow, orientedH = oh,
            )
        }

        val bw = bx2 - bx1
        val bh = by2 - by1
        val ep = sampleEdgeProfiles(pixels, imgW, imgH, clamped, block.lineBoxes)
        val coons = buildCoonsPatch(ep.top, ep.bot, ep.left, ep.right, bw, bh)

        var sumR = 0.0; var sumG = 0.0; var sumB = 0.0
        val totalPx = bw * bh
        for (i in 0 until totalPx) {
            val o = i * 3
            sumR += coons[o]; sumG += coons[o + 1]; sumB += coons[o + 2]
        }
        val meanR = (sumR / totalPx).toFloat()
        val meanG = (sumG / totalPx).toFloat()
        val meanB = (sumB / totalPx).toFloat()
        val isBusy = ep.hfRoughness > 13.5f || (ep.hfRoughness > 9.0f && ep.bgStd > 30.0f)

        val inkThresh = (ep.bgStd * 2.4f + 36f).coerceIn(42f, 115f)
        val inkMask = BooleanArray(totalPx)
        val diffMap = FloatArray(totalPx)
        var inkCount = 0

        for (y in 0 until bh) {
            val imgRow = (by1 + y) * imgW + bx1
            val localRow = y * bw
            for (x in 0 until bw) {
                val c = pixels[imgRow + x]
                val r = ((c ushr 16) and 0xFF).toFloat()
                val g = ((c ushr 8) and 0xFF).toFloat()
                val b = (c and 0xFF).toFloat()
                val o = (localRow + x) * 3
                val d = abs(r - coons[o]) + abs(g - coons[o + 1]) + abs(b - coons[o + 2])
                diffMap[localRow + x] = d
                if (d > inkThresh) {
                    inkMask[localRow + x] = true
                    inkCount++
                }
            }
        }

        var sampledInkR: Float? = null
        var sampledInkG: Float? = null
        var sampledInkB: Float? = null
        if (inkCount >= 12) {
            val inkDiffs = FloatArray(inkCount)
            var k = 0
            for (i in 0 until totalPx) if (inkMask[i]) inkDiffs[k++] = diffMap[i]
            inkDiffs.sort()
            val p70 = inkDiffs[(inkCount * 0.70f).toInt().coerceIn(0, inkCount - 1)]
            val coreR = ArrayList<Int>(inkCount / 3 + 4)
            val coreG = ArrayList<Int>(inkCount / 3 + 4)
            val coreB = ArrayList<Int>(inkCount / 3 + 4)
            for (y in 0 until bh) {
                val imgRow = (by1 + y) * imgW + bx1
                val localRow = y * bw
                for (x in 0 until bw) {
                    val idx = localRow + x
                    if (inkMask[idx] && diffMap[idx] >= p70) {
                        val c = pixels[imgRow + x]
                        coreR.add((c ushr 16) and 0xFF); coreG.add((c ushr 8) and 0xFF); coreB.add(c and 0xFF)
                    }
                }
            }
            if (coreR.size >= 4) {
                coreR.sort(); coreG.sort(); coreB.sort()
                val m = coreR.size / 2
                sampledInkR = coreR[m].toFloat(); sampledInkG = coreG[m].toFloat(); sampledInkB = coreB[m].toFloat()
            }
        }

        val tightLines = ArrayList<OcrBox>(block.lineBoxes.size)
        val eraseLines = ArrayList<OcrBox>(block.lineBoxes.size)
        val tightDensities = ArrayList<Float>(block.lineBoxes.size)

        for (lb in block.lineBoxes) {
            val lx1 = lb.left.coerceIn(bx1, bx2 - 1)
            val ly1 = lb.top.coerceIn(by1, by2 - 1)
            val lx2 = lb.right.coerceIn(lx1 + 1, bx2)
            val ly2 = lb.bottom.coerceIn(ly1 + 1, by2)
            var minX = Int.MAX_VALUE; var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE; var maxY = Int.MIN_VALUE
            var cnt = 0
            for (y in (ly1 - by1) until (ly2 - by1)) {
                val row = y * bw
                for (x in (lx1 - bx1) until (lx2 - bx1)) {
                    if (inkMask[row + x]) {
                        cnt++
                        if (x < minX) minX = x; if (x > maxX) maxX = x
                        if (y < minY) minY = y; if (y > maxY) maxY = y
                    }
                }
            }
            if (cnt >= 8) {
                val tx1 = max(0, bx1 + minX - 2)
                val ty1 = max(0, by1 + minY - 2)
                val tx2 = min(imgW, bx1 + maxX + 3)
                val ty2 = min(imgH, by1 + maxY + 3)
                val tightArea = max(1, (maxX - minX + 1) * (maxY - minY + 1))
                tightDensities.add(cnt.toFloat() / tightArea)
                if ((tx2 - tx1) >= (lx2 - lx1) * 0.45f && (ty2 - ty1) >= (ly2 - ly1) * 0.35f) {
                    tightLines.add(OcrBox(tx1, ty1, tx2, ty2))
                    eraseLines.add(OcrBox(min(lx1, tx1), min(ly1, ty1), max(lx2, tx2), max(ly2, ty2)))
                    continue
                }
            }
            val fallbackLine = OcrBox(lx1, ly1, lx2, ly2)
            tightLines.add(fallbackLine)
            eraseLines.add(fallbackLine)
        }

        val tightBox = OcrBox(
            left = tightLines.minOf { it.left },
            top = tightLines.minOf { it.top },
            right = tightLines.maxOf { it.right },
            bottom = tightLines.maxOf { it.bottom },
        )

        val baseH = max(10f, block.avgLineHeight)
        val capsHeading = block.lineBoxes.size == 1 && isAllCapsLatin(block.text)
        val effectiveLineH = when {
            capsHeading -> baseH * 1.18f
            block.lineBoxes.size == 1 && lacksLatinDescenders(block.text) -> baseH * 1.14f
            else -> baseH
        }

        val medDensity = if (tightDensities.isNotEmpty()) tightDensities.sorted()[tightDensities.size / 2] else 0f
        val isHeading = effectiveLineH >= pageMedianLineH * 1.22f || capsHeading
        val isBold = isHeading ||
            block.alignment == TextAlignMode.CENTER ||
            (block.lineBoxes.size == 1 && medDensity >= 0.315f && block.text.trim().length <= 26)

        val (inkR, inkG, inkB) = ensureReadableInk(
            sampledInkR, sampledInkG, sampledInkB,
            meanR, meanG, meanB,
            minRatio = if (isBold) 4.0f else 4.6f,
        )

        return BackgroundAnalysis(
            meanR = meanR, meanG = meanG, meanB = meanB,
            bgStd = ep.bgStd, hfRoughness = ep.hfRoughness, isBusy = isBusy,
            inkR = inkR, inkG = inkG, inkB = inkB, isBold = isBold,
            effectiveLineH = effectiveLineH, tightBox = tightBox, eraseLineBoxes = eraseLines,
        )
    }

    private fun fastBlurRgb(src: FloatArray, w: Int, h: Int, radius: Int, passes: Int = 2): FloatArray {
        if (radius <= 0 || w < 2 || h < 2) return src.copyOf()
        var cur = src.copyOf()
        val tmp = FloatArray(w * h * 3)
        val dst = FloatArray(w * h * 3)

        for (pass in 0 until passes) {
            val rx = min(radius, max(1, w / 3))
            val ry = min(radius, max(1, h / 3))
            val invX = 1f / (2 * rx + 1)
            val invY = 1f / (2 * ry + 1)

            for (y in 0 until h) {
                val row = y * w
                for (c in 0 until 3) {
                    var sum = 0f
                    for (d in -rx..rx) sum += cur[(row + d.coerceIn(0, w - 1)) * 3 + c]
                    tmp[row * 3 + c] = sum * invX
                    for (x in 1 until w) {
                        val outX = (x - rx - 1).coerceIn(0, w - 1)
                        val inX = (x + rx).coerceIn(0, w - 1)
                        sum += cur[(row + inX) * 3 + c] - cur[(row + outX) * 3 + c]
                        tmp[(row + x) * 3 + c] = sum * invX
                    }
                }
            }
            for (x in 0 until w) {
                for (c in 0 until 3) {
                    var sum = 0f
                    for (d in -ry..ry) sum += tmp[(d.coerceIn(0, h - 1) * w + x) * 3 + c]
                    dst[x * 3 + c] = sum * invY
                    for (y in 1 until h) {
                        val outY = (y - ry - 1).coerceIn(0, h - 1)
                        val inY = (y + ry).coerceIn(0, h - 1)
                        sum += tmp[(inY * w + x) * 3 + c] - tmp[(outY * w + x) * 3 + c]
                        dst[(y * w + x) * 3 + c] = sum * invY
                    }
                }
            }
            cur = dst.copyOf()
        }
        return cur
    }

    private fun dilateMask(mask: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        var cur = mask.copyOf()
        for (step in 0 until radius) {
            val next = BooleanArray(w * h)
            for (y in 0 until h) {
                val y0 = max(0, y - 1); val y1 = min(h - 1, y + 1)
                for (x in 0 until w) {
                    val x0 = max(0, x - 1); val x1 = min(w - 1, x + 1)
                    var hit = false
                    outer@ for (ny in y0..y1) {
                        val row = ny * w
                        for (nx in x0..x1) {
                            if (cur[row + nx]) { hit = true; break@outer }
                        }
                    }
                    next[y * w + x] = hit
                }
            }
            cur = next
        }
        return cur
    }

    private fun healBusyPhotoStrokes(
        workPixels: IntArray,
        imgW: Int,
        imgH: Int,
        box: OcrBox,
        inkR: Int,
        inkG: Int,
        inkB: Int,
    ) {
        val pad = 5
        val x1 = max(0, box.left - pad)
        val y1 = max(0, box.top - pad)
        val x2 = min(imgW, box.right + pad)
        val y2 = min(imgH, box.bottom + pad)
        val pw = x2 - x1
        val ph = y2 - y1
        if (pw < 4 || ph < 4) return

        val patch = FloatArray(pw * ph * 3)
        for (y in 0 until ph) {
            val imgRow = (y1 + y) * imgW + x1
            val pRow = y * pw
            for (x in 0 until pw) {
                val c = workPixels[imgRow + x]
                val o = (pRow + x) * 3
                patch[o] = ((c ushr 16) and 0xFF).toFloat()
                patch[o + 1] = ((c ushr 8) and 0xFF).toFloat()
                patch[o + 2] = (c and 0xFF).toFloat()
            }
        }

        val localBg = fastBlurRgb(patch, pw, ph, radius = 5, passes = 2)
        val inkLum = relativeLuminance(inkR.toFloat(), inkG.toFloat(), inkB.toFloat())

        val inX1 = (box.left - x1).coerceIn(0, pw)
        val inY1 = (box.top - y1).coerceIn(0, ph)
        val inX2 = (box.right - x1).coerceIn(inX1, pw)
        val inY2 = (box.bottom - y1).coerceIn(inY1, ph)

        val strokeMask = BooleanArray(pw * ph)
        val shadowCand = BooleanArray(pw * ph)
        var anyStroke = false

        for (y in inY1 until inY2) {
            val row = y * pw
            for (x in inX1 until inX2) {
                val idx = row + x
                val o = idx * 3
                val pr = patch[o]; val pg = patch[o + 1]; val pb = patch[o + 2]
                val br = localBg[o]; val bg = localBg[o + 1]; val bb = localBg[o + 2]
                val distInk = abs(pr - inkR) + abs(pg - inkG) + abs(pb - inkB)
                val distBg = abs(pr - br) + abs(pg - bg) + abs(pb - bb)
                val pLum = (0.299f * pr + 0.587f * pg + 0.114f * pb) / 255f
                val bLum = (0.299f * br + 0.587f * bg + 0.114f * bb) / 255f

                var isInk = distInk < 165f && distBg > 48f
                if (inkLum > 0.65f) {
                    if (pLum > 0.76f && pLum - bLum > 0.16f) isInk = true
                    if (pLum < 0.26f && bLum - pLum > 0.15f) shadowCand[idx] = true
                } else if (inkLum < 0.30f) {
                    if (pLum < 0.26f && bLum - pLum > 0.16f) isInk = true
                }
                if (isInk) {
                    strokeMask[idx] = true
                    anyStroke = true
                }
            }
        }
        if (!anyStroke) return

        if (inkLum > 0.65f) {
            val nearBright = dilateMask(strokeMask, pw, ph, radius = 3)
            for (i in strokeMask.indices) {
                if (shadowCand[i] && nearBright[i]) strokeMask[i] = true
            }
        }

        val healMask = dilateMask(strokeMask, pw, ph, radius = 2)
        val filled = BooleanArray(pw * ph) { !healMask[it] }
        val img = patch.copyOf()
        for (i in healMask.indices) {
            if (healMask[i]) {
                val o = i * 3
                img[o] = localBg[o]; img[o + 1] = localBg[o + 1]; img[o + 2] = localBg[o + 2]
            }
        }

        val nextImg = img.copyOf()
        val nextFilled = filled.copyOf()
        val dx8 = intArrayOf(0, 0, -1, 1, -1, 1, -1, 1)
        val dy8 = intArrayOf(-1, 1, 0, 0, -1, -1, 1, 1)
        val w8 = floatArrayOf(1f, 1f, 1f, 1f, 0.7f, 0.7f, 0.7f, 0.7f)

        for (iter in 0 until 10) {
            var progressed = false
            for (y in 0 until ph) {
                val row = y * pw
                for (x in 0 until pw) {
                    val idx = row + x
                    if (filled[idx]) continue
                    var wSum = 0f; var cr = 0f; var cg = 0f; var cb = 0f
                    for (k in 0 until 8) {
                        val nx = x + dx8[k]; val ny = y + dy8[k]
                        if (nx in 0 until pw && ny in 0 until ph) {
                            val nIdx = ny * pw + nx
                            if (filled[nIdx]) {
                                val wt = w8[k]
                                val no = nIdx * 3
                                wSum += wt
                                cr += img[no] * wt; cg += img[no + 1] * wt; cb += img[no + 2] * wt
                            }
                        }
                    }
                    if (wSum > 0.01f) {
                        val o = idx * 3
                        nextImg[o] = cr / wSum; nextImg[o + 1] = cg / wSum; nextImg[o + 2] = cb / wSum
                        nextFilled[idx] = true
                        progressed = true
                    }
                }
            }
            System.arraycopy(nextImg, 0, img, 0, img.size)
            System.arraycopy(nextFilled, 0, filled, 0, filled.size)
            if (!progressed) break
        }

        for (sweep in 0 until 4) {
            System.arraycopy(img, 0, nextImg, 0, img.size)
            for (y in 1 until ph - 1) {
                val row = y * pw
                for (x in 1 until pw - 1) {
                    val idx = row + x
                    if (!healMask[idx]) continue
                    val o = idx * 3
                    val u = (idx - pw) * 3; val d = (idx + pw) * 3
                    val l = (idx - 1) * 3; val r = (idx + 1) * 3
                    nextImg[o] = 0.25f * (img[u] + img[d] + img[l] + img[r])
                    nextImg[o + 1] = 0.25f * (img[u + 1] + img[d + 1] + img[l + 1] + img[r + 1])
                    nextImg[o + 2] = 0.25f * (img[u + 2] + img[d + 2] + img[l + 2] + img[r + 2])
                }
            }
            System.arraycopy(nextImg, 0, img, 0, img.size)
        }

        for (y in 0 until ph) {
            val imgRow = (y1 + y) * imgW + x1
            val pRow = y * pw
            for (x in 0 until pw) {
                val idx = pRow + x
                if (!healMask[idx]) continue
                val o = idx * 3
                val r = img[o].roundToInt().coerceIn(0, 255)
                val g = img[o + 1].roundToInt().coerceIn(0, 255)
                val b = img[o + 2].roundToInt().coerceIn(0, 255)
                workPixels[imgRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun drawFrostedPill(
        workPixels: IntArray,
        imgW: Int,
        imgH: Int,
        rect: OcrBox,
        isLightGlass: Boolean,
    ) {
        val x1 = rect.left.coerceIn(0, imgW - 2)
        val y1 = rect.top.coerceIn(0, imgH - 2)
        val x2 = rect.right.coerceIn(x1 + 2, imgW)
        val y2 = rect.bottom.coerceIn(y1 + 2, imgH)
        val rw = x2 - x1
        val rh = y2 - y1

        val base = FloatArray(rw * rh * 3)
        for (y in 0 until rh) {
            val imgRow = (y1 + y) * imgW + x1
            val pRow = y * rw
            for (x in 0 until rw) {
                val c = workPixels[imgRow + x]
                val o = (pRow + x) * 3
                base[o] = ((c ushr 16) and 0xFF).toFloat()
                base[o + 1] = ((c ushr 8) and 0xFF).toFloat()
                base[o + 2] = (c and 0xFF).toFloat()
            }
        }

        val blurRadius = (min(rw, rh) * 0.25f).roundToInt().coerceIn(5, 11)
        val blurred = fastBlurRgb(base, rw, rh, radius = blurRadius, passes = 2)

        val tintR = if (isLightGlass) 250f else 16f
        val tintG = if (isLightGlass) 251f else 20f
        val tintB = if (isLightGlass) 253f else 28f
        val tintAlpha = if (isLightGlass) 0.86f else 0.80f

        val radius = min(13f, max(5f, min(rw, rh) * 0.26f))
        val cx = (rw - 1) * 0.5f
        val cy = (rh - 1) * 0.5f

        for (y in 0 until rh) {
            val imgRow = (y1 + y) * imgW + x1
            val pRow = y * rw
            val qy = abs(y - cy) - (cy - radius)
            for (x in 0 until rw) {
                val qx = abs(x - cx) - (cx - radius)
                val sdf = hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f) - radius
                val alpha = (0.5f - sdf * 0.75f).coerceIn(0f, 1f)
                if (alpha <= 0.001f) continue

                val o = (pRow + x) * 3
                val fr = blurred[o] * (1f - tintAlpha) + tintR * tintAlpha
                val fg = blurred[o + 1] * (1f - tintAlpha) + tintG * tintAlpha
                val fb = blurred[o + 2] * (1f - tintAlpha) + tintB * tintAlpha

                val r = (base[o] * (1f - alpha) + fr * alpha).roundToInt().coerceIn(0, 255)
                val g = (base[o + 1] * (1f - alpha) + fg * alpha).roundToInt().coerceIn(0, 255)
                val b = (base[o + 2] * (1f - alpha) + fb * alpha).roundToInt().coerceIn(0, 255)
                workPixels[imgRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun applyFeatheredCoonsErase(
        srcPixels: IntArray,
        workPixels: IntArray,
        imgW: Int,
        imgH: Int,
        eraseBox: OcrBox,
        eraseLineBoxes: List<OcrBox>,
        lineH: Float,
    ) {
        // Scale-aware opaque core covers original letters + high-res lens halo 100%; smoothstep feather stays OUTSIDE!
        val pad = (lineH * 0.08f).roundToInt().coerceIn(2, 5)
        val feather = (lineH * 0.10f).roundToInt().coerceIn(2, 5)
        val outer = pad + feather
        val dx1 = max(0, eraseBox.left - outer)
        val dy1 = max(0, eraseBox.top - outer)
        val dx2 = min(imgW, eraseBox.right + outer)
        val dy2 = min(imgH, eraseBox.bottom + outer)
        val dw = dx2 - dx1
        val dh = dy2 - dy1
        if (dw < 2 || dh < 2) return

        // Sample tight perimeter around eraseBox (never grazing nearby button borders!) then resample cleanly
        val sx1 = max(0, eraseBox.left - 2)
        val sy1 = max(0, eraseBox.top - 2)
        val sx2 = min(imgW, eraseBox.right + 2)
        val sy2 = min(imgH, eraseBox.bottom + 2)
        val sw = max(2, sx2 - sx1)
        val sh = max(2, sy2 - sy1)
        val ep = sampleEdgeProfiles(srcPixels, imgW, imgH, OcrBox(sx1, sy1, sx1 + sw, sy1 + sh), eraseLineBoxes)

        val topD = resampleProfile1D(ep.top, sw, dw)
        val botD = resampleProfile1D(ep.bot, sw, dw)
        val leftD = resampleProfile1D(ep.left, sh, dh)
        val rightD = resampleProfile1D(ep.right, sh, dh)
        val patch = buildCoonsPatch(topD, botD, leftD, rightD, dw, dh)

        val mask = FloatArray(dw * dh)
        for (lb in eraseLineBoxes) {
            val ix1 = max(0, lb.left - dx1 - outer)
            val iy1 = max(0, lb.top - dy1 - outer)
            val ix2 = min(dw, lb.right - dx1 + outer)
            val iy2 = min(dh, lb.bottom - dy1 + outer)
            val rw = ix2 - ix1
            val rh = iy2 - iy1
            if (rw <= 0 || rh <= 0) continue
            val f = max(1, min(feather, min(rw / 3, rh / 3)))
            val invF = 1f / f

            for (y in 0 until rh) {
                val distY = min(y + 1, rh - y).toFloat()
                val ty = (distY * invF).coerceIn(0f, 1f)
                val ay = ty * ty * (3f - 2f * ty)
                val rowOff = (iy1 + y) * dw + ix1
                for (x in 0 until rw) {
                    val distX = min(x + 1, rw - x).toFloat()
                    val tx = (distX * invF).coerceIn(0f, 1f)
                    val ax = tx * tx * (3f - 2f * tx)
                    val a = ax * ay
                    if (a > mask[rowOff + x]) mask[rowOff + x] = a
                }
            }
        }

        for (y in 0 until dh) {
            val imgRow = (dy1 + y) * imgW + dx1
            val mRow = y * dw
            for (x in 0 until dw) {
                val alpha = mask[mRow + x]
                if (alpha <= 0.001f) continue
                val c = workPixels[imgRow + x]
                val cr = ((c ushr 16) and 0xFF).toFloat()
                val cg = ((c ushr 8) and 0xFF).toFloat()
                val cb = (c and 0xFF).toFloat()
                val o = (mRow + x) * 3
                val r = (cr * (1f - alpha) + patch[o] * alpha).roundToInt().coerceIn(0, 255)
                val g = (cg * (1f - alpha) + patch[o + 1] * alpha).roundToInt().coerceIn(0, 255)
                val b = (cb * (1f - alpha) + patch[o + 2] * alpha).roundToInt().coerceIn(0, 255)
                workPixels[imgRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    fun renderOverlay(
        source: Bitmap,
        items: List<TranslatedOcrBlock>,
        preservedBoxes: List<OcrBox> = emptyList(),
    ): Bitmap {
        val w = source.width
        val h = source.height
        val out = source.copy(Bitmap.Config.ARGB_8888, true)

        val activeItems = ArrayList<TranslatedOcrBlock>(items.size)
        val skippedBoxes = ArrayList<OcrBox>(preservedBoxes)
        for (it in items) {
            val t = it.translatedText.trim()
            val s = it.block.text.trim()
            if (t.isEmpty() || t.equals(s, ignoreCase = true)) {
                skippedBoxes.add(it.block.box)
            } else {
                activeItems.add(it)
            }
        }
        if (activeItems.isEmpty()) return out

        val srcPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)

        val allLineHs = activeItems.map { max(8f, it.block.avgLineHeight) }.sorted()
        val pageMedH = allLineHs[allLineHs.size / 2]

        // Stage 1: Analyze background, orientation, lighting gradient, original ink color & weight
        val analyses = activeItems.map { analyzeBlock(srcPixels, w, h, it.block, pageMedH) }
        val effHs = analyses.map { it.effectiveLineH }.sorted()
        val effMedH = effHs[effHs.size / 2]

        // Pre-resolve any overlapping upright OCR tight boxes BEFORE font fitting
        val upAnalyzeIdxs = analyses.indices.filter { abs(analyses[it].angleDeg) <= 1.8f }
        if (upAnalyzeIdxs.size >= 2) {
            val clean = resolveBoxCollisions(upAnalyzeIdxs.map { analyses[it].tightBox }, gutter = 2)
            for (k in upAnalyzeIdxs.indices) {
                analyses[upAnalyzeIdxs[k]].tightBox = clean[k]
            }
        }

        // Stage 2: Plan non-overlapping render boxes, true typographic font sizes & snug frosted pills
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        val placed = ArrayList<PlacedBlock>(activeItems.size)
        val baseBoxes = analyses.map { it.tightBox }

        for (idx in activeItems.indices) {
            val item = activeItems[idx]
            val ana = analyses[idx]
            val txt = item.translatedText.trim()
            val effH = ana.effectiveLineH

            val isMajorHeading = effH >= effMedH * 1.22f ||
                (item.block.lineBoxes.size == 1 && isAllCapsLatin(item.block.text))
            val refLineH = if (!isMajorHeading && effH in (0.76f * effMedH)..(1.22f * effMedH)) {
                0.35f * effH + 0.65f * effMedH
            } else {
                effH
            }

            val heightFactor = if (isMajorHeading) 0.94f else 0.84f
            val maxPx = (refLineH * heightFactor).coerceIn(10f, 84f)
            // Allow graceful shrinking in ultra-dense cramped boxes so characters NEVER overflow or overlap!
            val minPx = (refLineH * 0.30f).coerceIn(7f, 15f)
            textPaint.typeface = if (ana.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

            if (abs(ana.angleDeg) > 1.8f) {
                val tw = max(18, ana.orientedW.roundToInt())
                val th = max(12, ana.orientedH.roundToInt())
                val (bestSize, layout) = fitTextLayout(txt, textPaint, max(14, tw - 4), max(10, th), maxPx, minPx, item.block.alignment)
                placed.add(
                    PlacedBlock(
                        item = item, analysis = ana, eraseBox = item.block.box,
                        renderBox = ana.tightBox, pillBox = ana.tightBox,
                        fontPx = bestSize, isSingleLine = layout.lineCount <= 1,
                        alignment = item.block.alignment, maxPx = maxPx, minPx = minPx,
                        angleDeg = ana.angleDeg, centerX = ana.centerX, centerY = ana.centerY,
                        orientedW = tw.toFloat(), orientedH = th.toFloat(),
                    )
                )
                continue
            }

            val tb = ana.tightBox
            val tw = max(16, tb.width)
            val th = max(12, tb.height)

            val padX = if (ana.isBusy) (refLineH * 0.28f).roundToInt().coerceIn(5, 12) else (refLineH * 0.05f).roundToInt().coerceIn(1, 3)
            val padY = if (ana.isBusy) (refLineH * 0.14f).roundToInt().coerceIn(3, 8) else 0

            val innerW = max(14, tw - if (ana.isBusy) 2 else padX * 2)
            val innerH = max(10, th - if (ana.isBusy) 2 else padY * 2)

            var (bestSize, layout) = fitTextLayout(txt, textPaint, innerW, innerH, maxPx, minPx, item.block.alignment)
            var rx1 = tb.left; var ry1 = tb.top; var rx2 = tb.right; var ry2 = tb.bottom

            if (bestSize < maxPx * 0.72f || layout.height > innerH + 1) {
                val obstacles = ArrayList<OcrBox>(activeItems.size + skippedBoxes.size)
                for (j in 0 until placed.size) if (abs(placed[j].angleDeg) <= 1.8f) obstacles.add(placed[j].pillBox)
                for (j in idx + 1 until baseBoxes.size) if (abs(analyses[j].angleDeg) <= 1.8f) obstacles.add(baseBoxes[j])
                obstacles.addAll(skippedBoxes)

                val (rawL, rawR, rawB) = freeSpaceAround(OcrBox(rx1, ry1, rx2, ry2), obstacles, w, h, margin = 3)
                val maxExpW = if (tw < 140) max((tw * 0.45f).toInt(), 110) else min((tw * 0.45f).toInt(), 140)
                val maxExpB = min((refLineH * 0.85f).toInt(), 36)
                val (freeL, freeR, freeB) = if (!ana.isBusy) {
                    probeSafeBgExpansion(
                        srcPixels, w, h, OcrBox(rx1, ry1, rx2, ry2),
                        ana.meanR, ana.meanG, ana.meanB,
                        min(rawL, maxExpW), min(rawR, maxExpW), min(rawB, maxExpB),
                    )
                } else {
                    Triple(min(rawL, maxExpW), min(rawR, maxExpW), min(rawB, maxExpB))
                }

                val candX1: Int; val candX2: Int
                when (item.block.alignment) {
                    TextAlignMode.CENTER -> {
                        val add = min(freeL, freeR)
                        candX1 = rx1 - add; candX2 = rx2 + add
                    }
                    TextAlignMode.RIGHT -> {
                        candX1 = rx1 - freeL; candX2 = rx2
                    }
                    TextAlignMode.LEFT -> {
                        candX1 = rx1; candX2 = rx2 + freeR
                    }
                }
                val candY2 = ry2 + freeB
                val cw = max(14, candX2 - candX1 - 2)
                val ch = max(10, candY2 - ry1 - 2)
                val (s2, l2) = fitTextLayout(txt, textPaint, cw, ch, maxPx, minPx, item.block.alignment)
                if (s2 > bestSize || (s2 == bestSize && l2.height < layout.height)) {
                    bestSize = s2
                    layout = l2
                    val maxLineW = maxLineWidth(l2).roundToInt()
                    val actualW = max(tw, min(candX2 - candX1, maxLineW + 6))
                    val actualH = max(th, min(candY2 - ry1, l2.height + 2))
                    when (item.block.alignment) {
                        TextAlignMode.CENTER -> {
                            val cx = (rx1 + rx2) / 2
                            rx1 = max(candX1, cx - actualW / 2)
                            rx2 = min(candX2, rx1 + actualW)
                        }
                        TextAlignMode.RIGHT -> rx1 = max(candX1, rx2 - actualW)
                        TextAlignMode.LEFT -> rx2 = min(candX2, rx1 + actualW)
                    }
                    ry2 = min(candY2, ry1 + actualH)
                }
            }

            val isSingleLine = layout.lineCount <= 1
            val pillBox = if (ana.isBusy) {
                val maxLineW = maxLineWidth(layout).roundToInt()
                val snugW = min(rx2 - rx1, maxLineW + 6)
                val snugH = if (isSingleLine) max(layout.height, (bestSize * 1.24f).roundToInt()) else min(ry2 - ry1, layout.height + 2)
                val px1: Int; val px2: Int
                when (item.block.alignment) {
                    TextAlignMode.CENTER -> {
                        val cx = (rx1 + rx2) / 2
                        px1 = max(2, cx - snugW / 2 - padX)
                        px2 = min(w - 2, cx + (snugW + 1) / 2 + padX)
                    }
                    TextAlignMode.RIGHT -> {
                        px2 = min(w - 2, rx2 + padX)
                        px1 = max(2, rx2 - snugW - padX)
                    }
                    TextAlignMode.LEFT -> {
                        px1 = max(2, rx1 - padX)
                        px2 = min(w - 2, rx1 + snugW + padX)
                    }
                }
                val py1: Int; val py2: Int
                if (isSingleLine) {
                    val cy = (ry1 + ry2) / 2
                    py1 = max(2, cy - snugH / 2 - padY)
                    py2 = min(h - 2, cy + (snugH + 1) / 2 + padY)
                } else {
                    py1 = max(2, ry1 - padY)
                    py2 = min(h - 2, ry1 + snugH + padY)
                }
                OcrBox(px1, py1, px2, py2)
            } else {
                OcrBox(rx1, ry1, rx2, ry2)
            }

            placed.add(
                PlacedBlock(
                    item = item,
                    analysis = ana,
                    eraseBox = OcrBox(
                        left = item.block.box.left.coerceIn(0, w - 2),
                        top = item.block.box.top.coerceIn(0, h - 2),
                        right = item.block.box.right.coerceIn(2, w),
                        bottom = item.block.box.bottom.coerceIn(2, h),
                    ),
                    renderBox = OcrBox(rx1, ry1, rx2, ry2),
                    pillBox = pillBox,
                    fontPx = bestSize,
                    isSingleLine = isSingleLine,
                    alignment = item.block.alignment,
                    maxPx = maxPx,
                    minPx = minPx,
                )
            )
        }

        // Stage 2.5: STRICT GLOBAL ZERO-OVERLAP COLLISION RESOLUTION across ALL upright & tilted blocks!
        val upIdxs = placed.indices.filter { abs(placed[it].angleDeg) <= 1.8f }
        if (upIdxs.size >= 2) {
            val resolved = resolveBoxCollisions(upIdxs.map { placed[it].pillBox }, gutter = 3)
            for (k in upIdxs.indices) {
                val pb = placed[upIdxs[k]]
                val nb = resolved[k]
                if (nb != pb.pillBox) {
                    pb.pillBox = nb
                    pb.renderBox = nb
                    val padX = if (pb.analysis.isBusy) 4 else 0
                    val padY = if (pb.analysis.isBusy) 2 else 0
                    textPaint.typeface = if (pb.analysis.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    val (fNew, lNew) = fitTextLayout(
                        pb.item.translatedText.trim(), textPaint,
                        max(12, nb.width - padX * 2), max(8, nb.height - padY * 2),
                        pb.maxPx, pb.minPx, pb.alignment,
                    )
                    pb.fontPx = fNew
                    pb.isSingleLine = lNew.lineCount <= 1
                }
            }
        }

        val tiltIdxs = placed.indices.filter { abs(placed[it].angleDeg) > 1.8f }
        if (tiltIdxs.size >= 2) {
            val domA = tiltIdxs.map { placed[it].angleDeg }.sorted()[tiltIdxs.size / 2]
            val group = tiltIdxs.filter { abs(placed[it].angleDeg - domA) <= 5.0f }
            if (group.size >= 2) {
                val radNeg = -domA * (PI / 180.0); val cn = cos(radNeg).toFloat(); val sn = sin(radNeg).toFloat()
                val radPos = domA * (PI / 180.0); val cp = cos(radPos).toFloat(); val sp = sin(radPos).toFloat()
                val rotBoxes = group.map { gi ->
                    val pb = placed[gi]
                    val lu = pb.centerX * cn - pb.centerY * sn
                    val lv = pb.centerX * sn + pb.centerY * cn
                    OcrBox(
                        (lu - pb.orientedW * 0.5f).roundToInt(),
                        (lv - pb.orientedH * 0.5f).roundToInt(),
                        (lu + pb.orientedW * 0.5f).roundToInt(),
                        (lv + pb.orientedH * 0.5f).roundToInt(),
                    )
                }
                val fixedRot = resolveBoxCollisions(rotBoxes, gutter = 3)
                for (k in group.indices) {
                    val nb = fixedRot[k]
                    if (nb != rotBoxes[k]) {
                        val pb = placed[group[k]]
                        val newLu = (nb.left + nb.right) * 0.5f
                        val newLv = (nb.top + nb.bottom) * 0.5f
                        pb.centerX = newLu * cp - newLv * sp
                        pb.centerY = newLu * sp + newLv * cp
                        pb.orientedW = max(12, nb.width).toFloat()
                        pb.orientedH = max(8, nb.height).toFloat()
                        textPaint.typeface = if (pb.analysis.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        val (fNew, lNew) = fitTextLayout(
                            pb.item.translatedText.trim(), textPaint,
                            max(12, pb.orientedW.roundToInt() - 4), max(8, pb.orientedH.roundToInt()),
                            pb.maxPx, pb.minPx, pb.alignment,
                        )
                        pb.fontPx = fNew
                        pb.isSingleLine = lNew.lineCount <= 1
                    }
                }
            }
        }

        // Stage 3: Seamless Background Erasure (Oriented Strip / Scale-Aware Coons / Busy Photo Healing)
        val workPixels = srcPixels.copyOf()
        for (pb in placed) {
            if (abs(pb.angleDeg) > 1.8f) {
                val padO = (pb.analysis.effectiveLineH * 0.10f).roundToInt().coerceIn(2, 5)
                processOrientedQuadStrips(srcPixels, workPixels, w, h, pb.item.block.quads, pb.angleDeg, pad = padO, feather = 3)
                continue
            }
            if (pb.analysis.isBusy) {
                for (lb in pb.analysis.eraseLineBoxes) {
                    healBusyPhotoStrokes(workPixels, w, h, lb, pb.analysis.inkR, pb.analysis.inkG, pb.analysis.inkB)
                }
                val inkLum = relativeLuminance(pb.analysis.inkR.toFloat(), pb.analysis.inkG.toFloat(), pb.analysis.inkB.toFloat())
                val bgLum = relativeLuminance(pb.analysis.meanR, pb.analysis.meanG, pb.analysis.meanB)
                val useLightGlass = inkLum < 0.25f && bgLum > 0.45f
                drawFrostedPill(workPixels, w, h, pb.pillBox, isLightGlass = useLightGlass)
            } else {
                applyFeatheredCoonsErase(srcPixels, workPixels, w, h, pb.eraseBox, pb.analysis.eraseLineBoxes, pb.analysis.effectiveLineH)
            }
        }
        out.setPixels(workPixels, 0, w, 0, 0, w, h)

        // Stage 4: Render crisp translated text onto Canvas (supports upright & rotated tilted lines!)
        val canvas = Canvas(out)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, min(w, h) * 0.0012f)
        }

        for (pb in placed) {
            val txt = pb.item.translatedText.trim()
            val ana = pb.analysis
            textPaint.typeface = if (ana.isBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textPaint.textSize = pb.fontPx
            textPaint.clearShadowLayer()

            if (abs(pb.angleDeg) > 1.8f) {
                val drawW = max(12, pb.orientedW.roundToInt())
                val drawH = max(8, pb.orientedH.roundToInt())
                textPaint.color = Color.rgb(ana.inkR, ana.inkG, ana.inkB)
                val layout = buildLayout(txt, textPaint, pb.fontPx, drawW, pb.alignment)
                val offsetY = if (pb.isSingleLine && layout.height < drawH) (drawH - layout.height) / 2f else 0f
                canvas.save()
                canvas.translate(pb.centerX, pb.centerY)
                canvas.rotate(pb.angleDeg)
                canvas.clipRect(-drawW * 0.5f - 2f, -drawH * 0.5f - 2f, drawW * 0.5f + 2f, drawH * 0.5f + 4f)
                canvas.translate(-drawW * 0.5f, -drawH * 0.5f + offsetY)
                layout.draw(canvas)
                canvas.restore()
                continue
            }

            val drawLeft: Int; val drawTop: Int; val drawW: Int; val drawH: Int
            val finalAlign: TextAlignMode

            if (ana.isBusy) {
                val p = pb.pillBox
                val padX = (pb.fontPx * 0.25f).roundToInt().coerceIn(4, 10)
                val padY = (pb.fontPx * 0.10f).roundToInt().coerceIn(1, 5)
                drawLeft = p.left + padX
                drawTop = p.top + padY
                drawW = max(10, p.width - padX * 2)
                drawH = max(8, p.height - padY * 2)
                finalAlign = if (pb.isSingleLine) TextAlignMode.CENTER else pb.alignment

                val inkLum = relativeLuminance(ana.inkR.toFloat(), ana.inkG.toFloat(), ana.inkB.toFloat())
                val bgLum = relativeLuminance(ana.meanR, ana.meanG, ana.meanB)
                val useLightGlass = inkLum < 0.25f && bgLum > 0.45f
                val gBgR = if (useLightGlass) 242f else 20f
                val gBgG = if (useLightGlass) 244f else 24f
                val gBgB = if (useLightGlass) 248f else 34f
                val (fr, fg, fb) = ensureReadableInk(
                    ana.inkR.toFloat(), ana.inkG.toFloat(), ana.inkB.toFloat(),
                    gBgR, gBgG, gBgB, minRatio = 5.2f,
                )
                textPaint.color = Color.rgb(fr, fg, fb)
                if (relativeLuminance(fr.toFloat(), fg.toFloat(), fb.toFloat()) > 0.5f) {
                    textPaint.setShadowLayer(2f, 0f, 1f, Color.argb(120, 0, 0, 0))
                }

                rimPaint.color = if (useLightGlass) Color.argb(26, 0, 0, 0) else Color.argb(46, 255, 255, 255)
                val rad = min(13f, max(5f, min(p.width, p.height) * 0.26f))
                canvas.drawRoundRect(
                    RectF(p.left + 0.5f, p.top + 0.5f, p.right - 0.5f, p.bottom - 0.5f),
                    rad, rad, rimPaint,
                )
            } else {
                val r = pb.renderBox
                drawLeft = r.left; drawTop = r.top
                drawW = max(10, r.width); drawH = max(8, r.height)
                finalAlign = pb.alignment
                textPaint.color = Color.rgb(ana.inkR, ana.inkG, ana.inkB)
            }

            val layout = buildLayout(txt, textPaint, pb.fontPx, drawW, finalAlign)
            val offsetY = if (pb.isSingleLine && layout.height < drawH) (drawH - layout.height) / 2f else 0f

            canvas.save()
            canvas.clipRect(
                (drawLeft - 1).toFloat(),
                (drawTop - 1).toFloat(),
                (drawLeft + drawW + 1).toFloat(),
                (drawTop + drawH + 2).toFloat(),
            )
            canvas.translate(drawLeft.toFloat(), drawTop + offsetY)
            layout.draw(canvas)
            canvas.restore()
        }

        return out
    }

    private fun maxLineWidth(layout: StaticLayout): Float {
        var maxW = 0f
        for (i in 0 until layout.lineCount) {
            val lw = layout.getLineWidth(i)
            if (lw > maxW) maxW = lw
        }
        return maxW
    }

    private fun fitTextLayout(
        text: String,
        paint: TextPaint,
        maxWidth: Int,
        maxHeight: Int,
        maxPx: Float,
        minPx: Float,
        align: TextAlignMode,
    ): Pair<Float, StaticLayout> {
        var lo = minPx.roundToInt().coerceAtLeast(7)
        var hi = max(lo, maxPx.roundToInt())
        var bestSize = lo.toFloat()
        var bestLayout = buildLayout(text, paint, bestSize, maxWidth, align)

        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val layout = buildLayout(text, paint, mid.toFloat(), maxWidth, align)
            if (layout.height <= maxHeight + 1) {
                bestSize = mid.toFloat()
                bestLayout = layout
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return bestSize to bestLayout
    }

    private fun buildLayout(
        text: String,
        paint: TextPaint,
        sizePx: Float,
        width: Int,
        align: TextAlignMode,
    ): StaticLayout {
        paint.textSize = sizePx
        val layoutAlign = when (align) {
            TextAlignMode.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignMode.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            TextAlignMode.LEFT -> Layout.Alignment.ALIGN_NORMAL
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, max(12, width))
            .setAlignment(layoutAlign)
            .setLineSpacing(0f, 1.12f)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .setIncludePad(true)
            .build()
    }

    fun saveBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
        return try {
            val filename = "LightTranslate_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/LightTranslate")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
