package com.lighttranslate.android.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class TextAlignMode {
    LEFT,
    CENTER,
    RIGHT,
}

data class OcrBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

/**
 * Exact 4-point oriented polygon for a detected text line (handles tilted phone photos accurately).
 */
data class OrientedQuad(
    val cx: Float,
    val cy: Float,
    val width: Float,
    val height: Float,
    val angleDeg: Float,
    val xs: FloatArray,
    val ys: FloatArray,
) {
    fun enclosingBox(imgW: Int, imgH: Int): OcrBox {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            if (xs[i] < minX) minX = xs[i]
            if (xs[i] > maxX) maxX = xs[i]
            if (ys[i] < minY) minY = ys[i]
            if (ys[i] > maxY) maxY = ys[i]
        }
        val x1 = floor(minX).toInt().coerceIn(0, max(0, imgW - 1))
        val y1 = floor(minY).toInt().coerceIn(0, max(0, imgH - 1))
        val x2 = ceil(maxX).toInt().coerceIn(x1 + 1, max(x1 + 1, imgW))
        val y2 = ceil(maxY).toInt().coerceIn(y1 + 1, max(y1 + 1, imgH))
        return OcrBox(x1, y1, x2, y2)
    }

    companion object {
        fun fromCenterSizeAngle(cx: Float, cy: Float, w: Float, h: Float, angleDeg: Float): OrientedQuad {
            val rad = angleDeg * (PI / 180.0)
            val ca = cos(rad).toFloat()
            val sa = sin(rad).toFloat()
            val hw = max(2f, w * 0.5f)
            val hh = max(2f, h * 0.5f)
            val ux = floatArrayOf(-hw, hw, hw, -hw)
            val vy = floatArrayOf(-hh, -hh, hh, hh)
            val xs = FloatArray(4) { i -> cx + ux[i] * ca - vy[i] * sa }
            val ys = FloatArray(4) { i -> cy + ux[i] * sa + vy[i] * ca }
            return OrientedQuad(cx, cy, max(4f, w), max(4f, h), angleDeg, xs, ys)
        }

        fun fromAxisBox(b: OcrBox): OrientedQuad = fromCenterSizeAngle(
            cx = (b.left + b.right) * 0.5f,
            cy = (b.top + b.bottom) * 0.5f,
            w = b.width.toFloat(),
            h = b.height.toFloat(),
            angleDeg = 0f,
        )
    }
}

data class OcrBlock(
    val text: String,
    val box: OcrBox,
    val score: Float = 1f,
    val lineBoxes: List<OcrBox> = listOf(box),
    val avgLineHeight: Float = box.height.toFloat(),
    val alignment: TextAlignMode = TextAlignMode.LEFT,
    val angleDeg: Float = 0f,
    val orientedWidth: Float = box.width.toFloat(),
    val orientedHeight: Float = box.height.toFloat(),
    val quads: List<OrientedQuad> = listOf(OrientedQuad.fromAxisBox(box)),
)

data class OcrResult(
    val blocks: List<OcrBlock>,
    val fullText: String,
    val elapsedMs: Long,
    val allDetectedBoxes: List<OcrBox> = emptyList(),
)

/**
 * 100% Offline Chinese + English OCR powered by PaddleOCR v4 ONNX models on ONNX Runtime.
 * Supports PCA oriented bounding boxes, horizontal valley splitting for dense lines, deskewed
 * recognition crops, and Google-Lens-style table/menu/prose grouping.
 */
class PaddleOcrEngine(private val context: Context) {

    private val ortEnv: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val lock = Any()

    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var vocab: Array<String>? = null

    private fun ensureLoaded() {
        if (detSession != null && recSession != null && vocab != null) return

        val ocrDir = File(context.filesDir, "ocr").apply { mkdirs() }
        val detFile = ensureAssetCopied("ocr/ch_PP-OCRv4_det_infer.onnx", File(ocrDir, "ch_PP-OCRv4_det_infer.onnx"))
        val recFile = ensureAssetCopied("ocr/ch_PP-OCRv4_rec_infer.onnx", File(ocrDir, "ch_PP-OCRv4_rec_infer.onnx"))

        val keysText = context.assets.open("ocr/ppocr_keys.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val lines = keysText.lines().filter { it.isNotEmpty() }
        vocab = Array(lines.size + 2) { idx ->
            when {
                idx == 0 -> ""
                idx <= lines.size -> lines[idx - 1]
                else -> " "
            }
        }

        val opts = OrtSession.SessionOptions().apply {
            val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        detSession = ortEnv.createSession(detFile.absolutePath, opts)
        recSession = ortEnv.createSession(recFile.absolutePath, opts)
    }

    private fun ensureAssetCopied(assetPath: String, dest: File): File {
        if (dest.exists() && dest.length() > 100_000L) return dest
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        context.assets.open(assetPath).use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        return dest
    }

    fun recognize(bitmap: Bitmap): OcrResult = synchronized(lock) {
        val t0 = System.currentTimeMillis()
        ensureLoaded()

        val w = bitmap.width
        val h = bitmap.height
        val rawQuads = suppressDuplicateQuads(detectOrientedQuads(bitmap))
        if (rawQuads.isEmpty()) {
            return OcrResult(emptyList(), "", System.currentTimeMillis() - t0, emptyList())
        }

        val allBoxes = rawQuads.map { it.enclosingBox(w, h) }
        val sortedQuads = rawQuads.sortedWith(compareBy<OrientedQuad>({ it.cy }, { it.cx }))
        val recognized = ArrayList<OcrBlock>(sortedQuads.size)

        for (quad in sortedQuads) {
            if (quad.width < 6f || quad.height < 6f) continue
            val crop = cropOrientedStrip(bitmap, quad) ?: continue
            try {
                val (txt, conf) = recognizeCrop(crop)
                if (txt.isNotBlank() && conf >= 0.45f) {
                    val enc = quad.enclosingBox(w, h)
                    recognized.add(
                        OcrBlock(
                            text = txt,
                            box = enc,
                            score = conf,
                            lineBoxes = listOf(enc),
                            avgLineHeight = quad.height,
                            angleDeg = quad.angleDeg,
                            orientedWidth = quad.width,
                            orientedHeight = quad.height,
                            quads = listOf(quad),
                        )
                    )
                }
            } finally {
                if (crop !== bitmap) crop.recycle()
            }
        }

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val merged = mergeParagraphBlocks(recognized, pixels = pixels, imgW = w, imgH = h)
        val fullText = merged.joinToString("\n") { it.text }
        OcrResult(
            blocks = merged,
            fullText = fullText,
            elapsedMs = System.currentTimeMillis() - t0,
            allDetectedBoxes = allBoxes,
        )
    }

    private fun cropOrientedStrip(bitmap: Bitmap, quad: OrientedQuad): Bitmap? {
        val w = bitmap.width
        val h = bitmap.height
        if (abs(quad.angleDeg) <= 2.2f) {
            val b = quad.enclosingBox(w, h)
            val cw = (b.right - b.left).coerceAtLeast(1)
            val ch = (b.bottom - b.top).coerceAtLeast(1)
            if (cw < 4 || ch < 4) return null
            return Bitmap.createBitmap(bitmap, b.left, b.top, cw, ch)
        }
        // Deskew tilted line directly into a crisp upright strip for PP-OCRv4 recognition!
        val outW = quad.width.roundToInt().coerceIn(8, 2048)
        val outH = quad.height.roundToInt().coerceIn(8, 512)
        val dst = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(dst)
        val matrix = Matrix().apply {
            postTranslate(-quad.cx, -quad.cy)
            postRotate(-quad.angleDeg)
            postTranslate(outW * 0.5f, outH * 0.5f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, matrix, paint)
        return dst
    }

    private fun detectOrientedQuads(bitmap: Bitmap): List<OrientedQuad> {
        val origW = bitmap.width
        val origH = bitmap.height
        val maxSide = 1280f
        val scale = if (max(origW, origH) > maxSide) maxSide / max(origW, origH) else 1f
        val rw = max(32, ((origW * scale) / 32f).roundToInt() * 32)
        val rh = max(32, ((origH * scale) / 32f).roundToInt() * 32)

        val resized = Bitmap.createScaledBitmap(bitmap, rw, rh, true)
        val pixels = IntArray(rw * rh)
        resized.getPixels(pixels, 0, rw, 0, 0, rw, rh)
        if (resized !== bitmap) resized.recycle()

        val planeSize = rw * rh
        val inputBuf = FloatArray(3 * planeSize)
        val meanB = 0.485f
        val meanG = 0.456f
        val meanR = 0.406f
        val invStdB = 1f / 0.229f
        val invStdG = 1f / 0.224f
        val invStdR = 1f / 0.225f
        val inv255 = 1f / 255f

        for (i in 0 until planeSize) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) * inv255
            val g = ((px ushr 8) and 0xFF) * inv255
            val b = (px and 0xFF) * inv255
            inputBuf[i] = (b - meanB) * invStdB
            inputBuf[planeSize + i] = (g - meanG) * invStdG
            inputBuf[2 * planeSize + i] = (r - meanR) * invStdR
        }

        val tensor = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(inputBuf),
            longArrayOf(1L, 3L, rh.toLong(), rw.toLong()),
        )
        var result: OrtSession.Result? = null
        try {
            result = detSession!!.run(mapOf("x" to tensor))
            val outTensor = result[0] as OnnxTensor
            val probBuf = outTensor.floatBuffer
            val probMap = FloatArray(planeSize)
            probBuf.get(probMap)
            return extractOrientedQuadsFromProbMap(probMap, rw, rh, origW, origH)
        } finally {
            runCatching { result?.close() }
            runCatching { tensor.close() }
        }
    }

    private fun recognizeCrop(crop: Bitmap): Pair<String, Float> {
        val cw = crop.width
        val ch = crop.height
        val targetH = 48
        val targetW = ((cw.toFloat() * targetH / max(1, ch)).roundToInt()).coerceIn(16, 1280)

        val resized = Bitmap.createScaledBitmap(crop, targetW, targetH, true)
        val pixels = IntArray(targetW * targetH)
        resized.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        if (resized !== crop) resized.recycle()

        val planeSize = targetW * targetH
        val inputBuf = FloatArray(3 * planeSize)
        val scale = 2f / 255f
        for (i in 0 until planeSize) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) * scale - 1f
            val g = ((px ushr 8) and 0xFF) * scale - 1f
            val b = (px and 0xFF) * scale - 1f
            inputBuf[i] = b
            inputBuf[planeSize + i] = g
            inputBuf[2 * planeSize + i] = r
        }

        val tensor = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(inputBuf),
            longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong()),
        )
        var result: OrtSession.Result? = null
        try {
            result = recSession!!.run(mapOf("x" to tensor))
            val outTensor = result[0] as OnnxTensor
            val shape = outTensor.info.shape
            val timesteps = shape[1].toInt()
            val numClasses = shape[2].toInt()
            val fb = outTensor.floatBuffer
            val logits = FloatArray(timesteps * numClasses)
            fb.get(logits)
            return ctcGreedyDecode(logits, timesteps, numClasses, vocab!!)
        } finally {
            runCatching { result?.close() }
            runCatching { tensor.close() }
        }
    }

    fun close() {
        synchronized(lock) {
            runCatching { detSession?.close() }
            runCatching { recSession?.close() }
            detSession = null
            recSession = null
        }
    }

    companion object {
        private val LETTER_REGEX = Regex("[A-Za-z\\u4e00-\\u9fff\\u3040-\\u30ff\\uac00-\\ud7af\\u0400-\\u04ff\\u0600-\\u06ff\\u0e00-\\u0e7f]")
        private val BULLET_START_REGEX = Regex("^\\s*(?:[•·▪▫▸►\\-–—*]|\\d+[.)、]|\\([0-9a-zA-Z]+\\))\\s+")

        fun shouldSkipTranslation(text: String, targetLang: String): Boolean {
            val s = text.trim()
            if (s.isEmpty()) return true
            if (!LETTER_REGEX.containsMatchIn(s)) return true
            if (s.length == 1 && s[0].code < 128) return true

            var cjk = 0
            var kana = 0
            var hangul = 0
            var cyrillic = 0
            var arabic = 0
            var latin = 0
            for (ch in s) {
                val c = ch.code
                when {
                    c in 0x4E00..0x9FFF -> cjk++
                    c in 0x3040..0x30FF -> kana++
                    c in 0xAC00..0xD7AF -> hangul++
                    c in 0x0400..0x04FF -> cyrillic++
                    c in 0x0600..0x06FF -> arabic++
                    ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                }
            }

            return when (targetLang) {
                "zh", "zh-Hant", "yue" ->
                    cjk >= 1 && kana == 0 && hangul == 0 && cyrillic == 0 && arabic == 0 && latin <= 2
                "ja" -> kana >= 2 && latin <= 2 && hangul == 0
                "ko" -> hangul >= 1 && latin <= 2 && cjk == 0 && kana == 0
                "ru" -> cyrillic >= 2 && latin <= 2 && cjk == 0
                "ar" -> arabic >= 2 && latin <= 2 && cjk == 0
                else -> false
            }
        }

        /**
         * Project one or more oriented quads into rotated coordinate frame (u, v).
         * Returns FloatArray(4) = [minU, minV, maxU, maxV].
         */
        fun quadsToLocalBounds(
            quads: List<OrientedQuad>,
            originX: Float,
            originY: Float,
            angleDeg: Float,
        ): FloatArray {
            val rad = -angleDeg * (PI / 180.0)
            val ca = cos(rad).toFloat()
            val sa = sin(rad).toFloat()
            var minU = Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for (q in quads) {
                for (i in 0 until 4) {
                    val dx = q.xs[i] - originX
                    val dy = q.ys[i] - originY
                    val u = dx * ca - dy * sa
                    val v = dx * sa + dy * ca
                    if (u < minU) minU = u
                    if (u > maxU) maxU = u
                    if (v < minV) minV = v
                    if (v > maxV) maxV = v
                }
            }
            return floatArrayOf(minU, minV, maxU, maxV)
        }

        /**
         * Backwards-compatible wrapper returning axis-aligned boxes.
         */
        fun extractBoxesFromProbMap(
            probMap: FloatArray,
            rw: Int,
            rh: Int,
            origW: Int,
            origH: Int,
            thresh: Float = 0.34f,
            boxThresh: Float = 0.50f,
            unclipRatio: Float = 1.50f,
        ): List<OcrBox> =
            extractOrientedQuadsFromProbMap(probMap, rw, rh, origW, origH, thresh, boxThresh, unclipRatio)
                .map { it.enclosingBox(origW, origH) }

        /**
         * Pure-Kotlin BFS connected components + horizontal valley splitter (prevents dense line fusion!)
         * + 2D PCA minimum-area oriented bounding box + calibrated DBNet unclip along true text axes!
         */
        fun extractOrientedQuadsFromProbMap(
            probMap: FloatArray,
            rw: Int,
            rh: Int,
            origW: Int,
            origH: Int,
            thresh: Float = 0.34f,
            boxThresh: Float = 0.50f,
            unclipRatio: Float = 1.50f,
        ): List<OrientedQuad> {
            val total = rw * rh
            val visited = BooleanArray(total)
            val queue = IntArray(total)
            val out = ArrayList<OrientedQuad>()

            val scaleX = origW.toFloat() / rw
            val scaleY = origH.toFloat() / rh

            fun buildQuadFromPixels(compXs: IntArray, compYs: IntArray, count: Int) {
                if (count < 16) return
                var sumX = 0.0
                var sumY = 0.0
                var minX = Int.MAX_VALUE; var maxX = Int.MIN_VALUE
                var minY = Int.MAX_VALUE; var maxY = Int.MIN_VALUE
                for (i in 0 until count) {
                    val x = compXs[i]; val y = compYs[i]
                    sumX += x; sumY += y
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                }
                val bw0 = maxX - minX + 1
                val bh0 = maxY - minY + 1
                if (bw0 < 6 || bh0 < 4) return

                val meanX = sumX / count
                val meanY = sumY / count
                var varX = 0.0
                var varY = 0.0
                var covXY = 0.0
                for (i in 0 until count) {
                    val dx = compXs[i] - meanX
                    val dy = compYs[i] - meanY
                    varX += dx * dx
                    varY += dy * dy
                    covXY += dx * dy
                }

                // Principal axis angle in image space (accounting for aspect scaleX/scaleY)
                val sx2 = scaleX * scaleX
                val sy2 = scaleY * scaleY
                val vxImg = varX * sx2
                val vyImg = varY * sy2
                val covImg = covXY * scaleX * scaleY

                var theta = if (abs(vxImg - vyImg) < 1e-3 && abs(covImg) < 1e-3) {
                    0.0
                } else {
                    0.5 * atan2(2.0 * covImg, vxImg - vyImg)
                }
                var angleDeg = (theta * 180.0 / PI).toFloat()
                // Normalize baseline to [-45°, +45°] so text always reads left-to-right
                if (angleDeg > 45f) angleDeg -= 90f
                if (angleDeg < -45f) angleDeg += 90f

                // Project pixels into scaled image space along theta to find exact oriented extent
                val rad = angleDeg * (PI / 180.0)
                val ca = cos(rad).toFloat()
                val sa = sin(rad).toFloat()
                val mxi = (meanX * scaleX).toFloat()
                val myi = (meanY * scaleY).toFloat()

                var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
                var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
                for (i in 0 until count) {
                    val px = compXs[i] * scaleX - mxi
                    val py = compYs[i] * scaleY - myi
                    val u = px * ca + py * sa
                    val v = -px * sa + py * ca
                    if (u < minU) minU = u; if (u > maxU) maxU = u
                    if (v < minV) minV = v; if (v > maxV) maxV = v
                }
                var ow = max(4f, maxU - minU + scaleX)
                var oh = max(4f, maxV - minV + scaleY)

                // Snap tiny integer/PCA angle jitter cleanly to 0° (short boxes have higher angle noise!)
                val zeroThresh = if (ow < 120f) 4.5f else 2.5f
                if (abs(angleDeg) < zeroThresh || ow < oh * 1.35f) {
                    angleDeg = 0f
                    minU = (minX * scaleX) - mxi
                    maxU = ((maxX + 1) * scaleX) - mxi
                    minV = (minY * scaleY) - myi
                    maxV = ((maxY + 1) * scaleY) - myi
                    ow = max(4f, maxU - minU)
                    oh = max(4f, maxV - minV)
                }

                // Calibrated DBNet unclip strictly along true text width & thickness axes
                val d = (ow * oh) * unclipRatio / (2f * (ow + oh))
                val ex = max(2f, d * 1.08f)
                val ey = max(2f, d * 0.86f)
                val finalW = (ow + ex * 2f).coerceAtMost(origW.toFloat())
                val finalH = (oh + ey * 2f).coerceAtMost(origH.toFloat())

                val rad2 = angleDeg * (PI / 180.0)
                val ca2 = cos(rad2).toFloat()
                val sa2 = sin(rad2).toFloat()
                val midU = (minU + maxU) * 0.5f
                val midV = (minV + maxV) * 0.5f
                val cx = (mxi + midU * ca2 - midV * sa2).coerceIn(0f, origW.toFloat())
                val cy = (myi + midU * sa2 + midV * ca2).coerceIn(0f, origH.toFloat())

                out.add(OrientedQuad.fromCenterSizeAngle(cx, cy, finalW, finalH, angleDeg))
            }

            for (y in 0 until rh) {
                val rowOff = y * rw
                for (x in 0 until rw) {
                    val startIdx = rowOff + x
                    if (visited[startIdx] || probMap[startIdx] <= thresh) continue

                    visited[startIdx] = true
                    var head = 0
                    var tail = 0
                    queue[tail++] = startIdx

                    var minX = x; var maxX = x
                    var minY = y; var maxY = y
                    var sumProb = 0.0

                    while (head < tail) {
                        val cur = queue[head++]
                        val cy = cur / rw
                        val cx = cur - cy * rw
                        sumProb += probMap[cur]
                        if (cx < minX) minX = cx; if (cx > maxX) maxX = cx
                        if (cy < minY) minY = cy; if (cy > maxY) maxY = cy

                        if (cx > 0) {
                            val n = cur - 1
                            if (!visited[n] && probMap[n] > thresh) {
                                visited[n] = true; queue[tail++] = n
                            }
                        }
                        if (cx + 1 < rw) {
                            val n = cur + 1
                            if (!visited[n] && probMap[n] > thresh) {
                                visited[n] = true; queue[tail++] = n
                            }
                        }
                        if (cy > 0) {
                            val n = cur - rw
                            if (!visited[n] && probMap[n] > thresh) {
                                visited[n] = true; queue[tail++] = n
                            }
                        }
                        if (cy + 1 < rh) {
                            val n = cur + rw
                            if (!visited[n] && probMap[n] > thresh) {
                                visited[n] = true; queue[tail++] = n
                            }
                        }
                    }

                    val count = tail
                    val bw = maxX - minX + 1
                    val bh = maxY - minY + 1
                    val meanProb = (sumProb / max(1, count)).toFloat()
                    if (bw < 6 || bh < 4 || meanProb < boxThresh) continue

                    val compXs = IntArray(count)
                    val compYs = IntArray(count)
                    for (i in 0 until count) {
                        val idx = queue[i]
                        compYs[i] = idx / rw
                        compXs[i] = idx - compYs[i] * rw
                    }

                    // Horizontal projection valley split: separates 2+ dense lines bridged by a 1-2px DBNet halo!
                    var splitDone = false
                    if (bh >= 18 && bw >= (bh * 1.2f).toInt()) {
                        val rowCounts = IntArray(bh)
                        var maxRow = 0
                        for (i in 0 until count) {
                            val ry = compYs[i] - minY
                            rowCounts[ry]++
                            if (rowCounts[ry] > maxRow) maxRow = rowCounts[ry]
                        }
                        val valleyThresh = max(1, (maxRow * 0.14f).toInt())
                        val bands = ArrayList<IntRange>()
                        var inBand = false
                        var bStart = 0
                        for (ry in 0 until bh) {
                            if (rowCounts[ry] > valleyThresh) {
                                if (!inBand) { inBand = true; bStart = ry }
                            } else if (inBand) {
                                if (ry - bStart >= 4) bands.add(bStart until ry)
                                inBand = false
                            }
                        }
                        if (inBand && bh - bStart >= 4) bands.add(bStart until bh)

                        if (bands.size >= 2) {
                            splitDone = true
                            val subXs = IntArray(count)
                            val subYs = IntArray(count)
                            for (band in bands) {
                                var subCnt = 0
                                for (i in 0 until count) {
                                    val ry = compYs[i] - minY
                                    if (ry in band) {
                                        subXs[subCnt] = compXs[i]
                                        subYs[subCnt] = compYs[i]
                                        subCnt++
                                    }
                                }
                                buildQuadFromPixels(subXs, subYs, subCnt)
                            }
                        }
                    }

                    if (!splitDone) {
                        buildQuadFromPixels(compXs, compYs, count)
                    }
                }
            }
            return out
        }

        fun suppressDuplicateQuads(quads: List<OrientedQuad>): List<OrientedQuad> {
            if (quads.size <= 1) return quads
            val ordered = quads.sortedByDescending { it.width * it.height }
            val kept = ArrayList<OrientedQuad>(ordered.size)
            for (cand in ordered) {
                val cb = quadsToLocalBounds(listOf(cand), cand.cx, cand.cy, cand.angleDeg)
                val ca = max(1f, (cb[2] - cb[0]) * (cb[3] - cb[1]))
                var dup = false
                for (prev in kept) {
                    if (abs(prev.angleDeg - cand.angleDeg) > 15f) continue
                    val pb = quadsToLocalBounds(listOf(prev), cand.cx, cand.cy, cand.angleDeg)
                    val iu1 = max(cb[0], pb[0])
                    val iv1 = max(cb[1], pb[1])
                    val iu2 = min(cb[2], pb[2])
                    val iv2 = min(cb[3], pb[3])
                    if (iu2 > iu1 && iv2 > iv1) {
                        val inter = (iu2 - iu1) * (iv2 - iv1)
                        val pa = max(1f, (pb[2] - pb[0]) * (pb[3] - pb[1]))
                        if (inter / (ca + pa - inter) > 0.60f || inter / ca > 0.82f) {
                            dup = true
                            break
                        }
                    }
                }
                if (!dup) kept.add(cand)
            }
            return kept
        }

        fun ctcGreedyDecode(
            logits: FloatArray,
            timesteps: Int,
            numClasses: Int,
            vocab: Array<String>,
        ): Pair<String, Float> {
            val sb = StringBuilder()
            var prev = 0
            var confSum = 0f
            var confCount = 0

            for (t in 0 until timesteps) {
                val base = t * numClasses
                var bestIdx = 0
                var bestVal = logits[base]
                for (c in 1 until numClasses) {
                    val v = logits[base + c]
                    if (v > bestVal) {
                        bestVal = v
                        bestIdx = c
                    }
                }
                if (bestIdx != 0 && bestIdx != prev && bestIdx < vocab.size) {
                    sb.append(vocab[bestIdx])
                    confSum += bestVal
                    confCount++
                }
                prev = bestIdx
            }
            val avgConf = if (confCount > 0) confSum / confCount else 0f
            return sb.toString().trim() to avgConf
        }

        private fun harmonizePageAngles(blocks: List<OcrBlock>): List<OcrBlock> {
            if (blocks.size < 2) return blocks
            val angles = blocks.map { it.angleDeg }.sorted()
            var domAngle = angles[angles.size / 2]
            if (abs(domAngle) < 2.5f) domAngle = 0f
            return blocks.map { b ->
                if (abs(b.angleDeg - domAngle) <= 5.0f) {
                    val updatedQuads = b.quads.map { q ->
                        OrientedQuad.fromCenterSizeAngle(q.cx, q.cy, q.width, q.height, domAngle)
                    }
                    b.copy(angleDeg = domAngle, quads = updatedQuads)
                } else {
                    b
                }
            }
        }

        private fun mergeSameLineFragments(rawBlocks: List<OcrBlock>): List<OcrBlock> {
            if (rawBlocks.size <= 1) return rawBlocks
            val ordered = rawBlocks.sortedWith(compareBy<OcrBlock>({ it.box.top }, { it.box.left }))
            val out = ArrayList<OcrBlock>(ordered.size)

            for (blk in ordered) {
                var mergeIdx = -1
                for (idx in out.indices.reversed()) {
                    val prev = out[idx]
                    if (abs(prev.angleDeg - blk.angleDeg) > 6.0f) continue
                    val refAngle = (prev.angleDeg + blk.angleDeg) * 0.5f
                    val ox = (prev.box.left + prev.box.right) * 0.5f
                    val oy = (prev.box.top + prev.box.bottom) * 0.5f
                    val pb = quadsToLocalBounds(prev.quads, ox, oy, refAngle)
                    val cb = quadsToLocalBounds(blk.quads, ox, oy, refAngle)
                    val ph = max(1f, pb[3] - pb[1])
                    val ch = max(1f, cb[3] - cb[1])
                    val refH = max(ph, ch)
                    val vInter = min(cb[3], pb[3]) - max(cb[1], pb[1])
                    if (vInter < min(ph, ch) * 0.68f) continue
                    if (max(ph, ch) / max(1f, min(ph, ch)) > 1.45f) continue
                    val hGap = cb[0] - pb[2]
                    if (hGap >= -refH * 0.25f && hGap <= refH * 0.80f) {
                        mergeIdx = idx
                        break
                    }
                }
                if (mergeIdx >= 0) {
                    val prev = out[mergeIdx]
                    val pb = prev.box
                    val b = blk.box
                    val lastCh = prev.text.trimEnd().lastOrNull()
                    val firstCh = blk.text.trimStart().firstOrNull()
                    val joiner = if (lastCh != null && firstCh != null && lastCh.code < 128 && firstCh.code < 128) " " else ""
                    val nb = OcrBox(
                        left = min(pb.left, b.left),
                        top = min(pb.top, b.top),
                        right = max(pb.right, b.right),
                        bottom = max(pb.bottom, b.bottom),
                    )
                    val refAngle = (prev.angleDeg + blk.angleDeg) * 0.5f
                    val combQuads = prev.quads + blk.quads
                    val lb = quadsToLocalBounds(combQuads, (nb.left + nb.right) * 0.5f, (nb.top + nb.bottom) * 0.5f, refAngle)
                    val ow = max(1f, lb[2] - lb[0])
                    val oh = max(1f, lb[3] - lb[1])
                    out[mergeIdx] = OcrBlock(
                        text = "${prev.text.trimEnd()}$joiner${blk.text.trimStart()}",
                        box = nb,
                        score = (prev.score + blk.score) / 2f,
                        lineBoxes = listOf(nb),
                        avgLineHeight = oh,
                        angleDeg = refAngle,
                        orientedWidth = ow,
                        orientedHeight = oh,
                        quads = combQuads,
                    )
                } else {
                    out.add(blk)
                }
            }
            return out
        }

        private fun inferAlignmentLocal(localLines: List<FloatArray>): TextAlignMode {
            if (localLines.size <= 1) return TextAlignMode.LEFT
            val lefts = localLines.map { it[0] }
            val rights = localLines.map { it[2] }
            val centers = localLines.map { (it[0] + it[2]) * 0.5f }
            val widths = localLines.map { it[2] - it[0] }
            val avgH = max(1f, localLines.map { it[3] - it[1] }.average().toFloat())

            val leftSpread = lefts.max() - lefts.min()
            val centerSpread = centers.max() - centers.min()
            val rightSpread = rights.max() - rights.min()

            if (localLines.size >= 3 && widths.last() < widths.dropLast(1).max() * 0.78f) {
                if (leftSpread <= avgH * 1.1f) return TextAlignMode.LEFT
                if (centerSpread <= avgH * 0.9f && centerSpread < leftSpread * 0.65f) return TextAlignMode.CENTER
                return TextAlignMode.LEFT
            }
            if (centerSpread < leftSpread * 0.65f && centerSpread < rightSpread * 0.65f && centerSpread <= avgH * 1.0f) {
                return TextAlignMode.CENTER
            }
            if (rightSpread < leftSpread * 0.65f && rightSpread <= avgH * 1.0f) {
                return TextAlignMode.RIGHT
            }
            return TextAlignMode.LEFT
        }

        private fun quickBgAndInk(
            pixels: IntArray?,
            imgW: Int,
            imgH: Int,
            box: OcrBox,
            quad: OrientedQuad?,
        ): Pair<FloatArray?, FloatArray?> {
            if (pixels == null || imgW <= 0 || imgH <= 0) return null to null

            // For tilted lines, sample strictly inside/around the rotated quad (never overlapping axis-aligned bbox!)
            if (quad != null && abs(quad.angleDeg) > 1.8f) {
                val rad = quad.angleDeg * (PI / 180.0)
                val ca = cos(rad).toFloat()
                val sa = sin(rad).toFloat()
                val hw = quad.width * 0.5f
                val hh = quad.height * 0.5f
                val stepsU = (quad.width / 10f).toInt().coerceIn(6, 24)
                val rs = ArrayList<Int>(stepsU * 2)
                val gs = ArrayList<Int>(stepsU * 2)
                val bs = ArrayList<Int>(stepsU * 2)
                for (i in 0 until stepsU) {
                    val u = -hw + (quad.width * i / max(1, stepsU - 1))
                    for (v in floatArrayOf(-hh - 3f, hh + 3f)) {
                        val px = (quad.cx + u * ca - v * sa).roundToInt().coerceIn(0, imgW - 1)
                        val py = (quad.cy + u * sa + v * ca).roundToInt().coerceIn(0, imgH - 1)
                        val c = pixels[py * imgW + px]
                        rs.add((c ushr 16) and 0xFF); gs.add((c ushr 8) and 0xFF); bs.add(c and 0xFF)
                    }
                }
                if (rs.isEmpty()) return null to null
                rs.sort(); gs.sort(); bs.sort()
                val mid = rs.size / 2
                val bg = floatArrayOf(rs[mid].toFloat(), gs[mid].toFloat(), bs[mid].toFloat())

                val irs = ArrayList<Int>(40)
                val igs = ArrayList<Int>(40)
                val ibs = ArrayList<Int>(40)
                val stepsV = (quad.height / 3f).toInt().coerceIn(4, 10)
                for (iv in 0 until stepsV) {
                    val v = -hh + 1f + ((quad.height - 2f) * iv / max(1, stepsV - 1))
                    for (iu in 0 until stepsU) {
                        val u = -hw + (quad.width * iu / max(1, stepsU - 1))
                        val px = (quad.cx + u * ca - v * sa).roundToInt().coerceIn(0, imgW - 1)
                        val py = (quad.cy + u * sa + v * ca).roundToInt().coerceIn(0, imgH - 1)
                        val c = pixels[py * imgW + px]
                        val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF
                        if (abs(r - bg[0]) + abs(g - bg[1]) + abs(b - bg[2]) > 60f) {
                            irs.add(r); igs.add(g); ibs.add(b)
                        }
                    }
                }
                val ink = if (irs.size >= 4) {
                    irs.sort(); igs.sort(); ibs.sort()
                    val m = irs.size / 2
                    floatArrayOf(irs[m].toFloat(), igs[m].toFloat(), ibs[m].toFloat())
                } else null
                return bg to ink
            }

            val x1 = box.left.coerceIn(0, imgW - 1)
            val y1 = box.top.coerceIn(0, imgH - 1)
            val x2 = box.right.coerceIn(x1 + 1, imgW)
            val y2 = box.bottom.coerceIn(y1 + 1, imgH)

            val rs = ArrayList<Int>(40)
            val gs = ArrayList<Int>(40)
            val bs = ArrayList<Int>(40)
            val oy1 = (y1 - 3).coerceIn(0, imgH - 1)
            val oy2 = (y2 + 2).coerceIn(0, imgH - 1)
            val ox1 = (x1 - 3).coerceIn(0, imgW - 1)
            val ox2 = (x2 + 2).coerceIn(0, imgW - 1)
            val sx = max(1, (x2 - x1) / 10)
            val sy = max(1, (y2 - y1) / 4)

            fun addPx(px: Int, py: Int) {
                val c = pixels[py * imgW + px]
                rs.add((c ushr 16) and 0xFF)
                gs.add((c ushr 8) and 0xFF)
                bs.add(c and 0xFF)
            }

            var x = x1
            while (x < x2) {
                addPx(x, oy1); addPx(x, oy2); x += sx
            }
            var y = y1
            while (y < y2) {
                addPx(ox1, y); addPx(ox2, y); y += sy
            }
            if (rs.isEmpty()) return null to null
            rs.sort(); gs.sort(); bs.sort()
            val mid = rs.size / 2
            val bg = floatArrayOf(rs[mid].toFloat(), gs[mid].toFloat(), bs[mid].toFloat())

            val irs = ArrayList<Int>(48)
            val igs = ArrayList<Int>(48)
            val ibs = ArrayList<Int>(48)
            val isx = max(1, (x2 - x1) / 20)
            val isy = max(1, (y2 - y1) / 10)
            var py = y1
            while (py < y2) {
                var px = x1
                while (px < x2) {
                    val c = pixels[py * imgW + px]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    if (abs(r - bg[0]) + abs(g - bg[1]) + abs(b - bg[2]) > 65f) {
                        irs.add(r); igs.add(g); ibs.add(b)
                    }
                    px += isx
                }
                py += isy
            }
            val ink = if (irs.size >= 4) {
                irs.sort(); igs.sort(); ibs.sort()
                val m = irs.size / 2
                floatArrayOf(irs[m].toFloat(), igs[m].toFloat(), ibs[m].toFloat())
            } else null
            return bg to ink
        }

        private fun detectCenteredButton(
            pixels: IntArray?,
            imgW: Int,
            imgH: Int,
            box: OcrBox,
            angleDeg: Float,
        ): Boolean {
            if (pixels == null || imgW <= 0 || imgH <= 0 || abs(angleDeg) > 4.0f) return false
            val bw = box.width
            val bh = box.height
            if (bw > imgW * 0.55f || bh > max(72, imgH / 12)) return false

            val x1 = box.left.coerceIn(0, imgW - 1)
            val x2 = box.right.coerceIn(x1 + 1, imgW)
            val oy1 = (box.top - 3).coerceIn(0, imgH - 1)
            val oy2 = (box.bottom + 2).coerceIn(0, imgH - 1)
            val midY = ((box.top + box.bottom) / 2).coerceIn(0, imgH - 1)

            val rs = ArrayList<Int>(20)
            val gs = ArrayList<Int>(20)
            val bs = ArrayList<Int>(20)
            val step = max(1, bw / 8)
            var x = x1
            while (x < x2) {
                for (yy in intArrayOf(oy1, oy2)) {
                    val c = pixels[yy * imgW + x]
                    rs.add((c ushr 16) and 0xFF); gs.add((c ushr 8) and 0xFF); bs.add(c and 0xFF)
                }
                x += step
            }
            if (rs.isEmpty()) return false
            rs.sort(); gs.sort(); bs.sort()
            val m = rs.size / 2
            val bgR = rs[m]; val bgG = gs[m]; val bgB = bs[m]

            val maxProbe = min(96, max(24, (bh * 2.4f).toInt()))
            var leftDist = -1
            for (d in 2 until maxProbe) {
                val px = x1 - d
                if (px < 0) break
                val c = pixels[midY * imgW + px]
                val diff = abs(((c ushr 16) and 0xFF) - bgR) + abs(((c ushr 8) and 0xFF) - bgG) + abs((c and 0xFF) - bgB)
                if (diff > 28) { leftDist = d; break }
            }
            var rightDist = -1
            for (d in 2 until maxProbe) {
                val px = x2 + d
                if (px >= imgW) break
                val c = pixels[midY * imgW + px]
                val diff = abs(((c ushr 16) and 0xFF) - bgR) + abs(((c ushr 8) and 0xFF) - bgG) + abs((c and 0xFF) - bgB)
                if (diff > 28) { rightDist = d; break }
            }
            if (leftDist < 4 || rightDist < 4) return false
            val ratio = min(leftDist, rightDist).toFloat() / max(leftDist, rightDist).toFloat()
            return ratio >= 0.58f && abs(leftDist - rightDist) <= max(10, (bh * 0.5f).toInt())
        }

        private fun isTitleCaseItem(text: String): Boolean {
            val words = text.trim().split(Regex("\\s+")).filter { w -> w.any { it.isLetter() } }
            if (words.isEmpty()) return false
            if (words.size == 1) return words[0][0].isUpperCase()
            if (words.size <= 5) {
                val caps = words.count { it[0].isUpperCase() }
                if (caps >= max(2, (words.size * 0.7f).toInt())) return true
            }
            return false
        }

        private fun startsWithLowercaseLatin(text: String): Boolean {
            val s = text.trimStart()
            return s.isNotEmpty() && s[0] in 'a'..'z'
        }

        /**
         * Google-Lens-style smart paragraph grouping:
         * - Keeps tabular / 2-column rows, Title-Case menu items, numbered/bulleted items, and colored warnings separate!
         * - Merges genuine multi-line wrapped prose paragraphs in their TRUE oriented frame (works at any camera tilt!).
         */
        fun mergeParagraphBlocks(
            rawBlocks: List<OcrBlock>,
            pixels: IntArray? = null,
            imgW: Int = 0,
            imgH: Int = 0,
        ): List<OcrBlock> {
            val harmonized = harmonizePageAngles(rawBlocks)
            if (harmonized.size <= 1) {
                if (harmonized.size == 1 && detectCenteredButton(pixels, imgW, imgH, harmonized[0].box, harmonized[0].angleDeg)) {
                    return listOf(harmonized[0].copy(alignment = TextAlignMode.CENTER))
                }
                return harmonized
            }

            val lines = mergeSameLineFragments(harmonized)
            if (lines.size <= 1) {
                if (lines.size == 1 && detectCenteredButton(pixels, imgW, imgH, lines[0].box, lines[0].angleDeg)) {
                    return listOf(lines[0].copy(alignment = TextAlignMode.CENTER))
                }
                return lines
            }

            val domAngle = lines.map { it.angleDeg }.sorted()[lines.size / 2]
            val ordered = lines.sortedBy { quadsToLocalBounds(it.quads, 0f, 0f, domAngle)[1] }
            val localCoords = ordered.map { quadsToLocalBounds(it.quads, 0f, 0f, it.angleDeg) }

            // Detect tabular / key-value / menu-price rows (separate horizontal siblings on the SAME row)
            val hasRowSibling = BooleanArray(ordered.size)
            for (i in ordered.indices) {
                val li = localCoords[i]
                val hi = max(1f, li[3] - li[1])
                for (j in i + 1 until ordered.size) {
                    if (abs(ordered[i].angleDeg - ordered[j].angleDeg) > 6.5f) continue
                    val lj = localCoords[j]
                    val hj = max(1f, lj[3] - lj[1])
                    val vOv = min(li[3], lj[3]) - max(li[1], lj[1])
                    if (vOv >= min(hi, hj) * 0.50f) {
                        val tol = min(hi, hj) * 0.2f
                        if (lj[0] > li[2] - tol || li[0] > lj[2] - tol) {
                            hasRowSibling[i] = true
                            hasRowSibling[j] = true
                        }
                    }
                }
            }

            val colorInfo = ordered.map { quickBgAndInk(pixels, imgW, imgH, it.box, it.quads.firstOrNull()) }

            val merged = ArrayList<OcrBlock>()
            val mergedLocalLines = ArrayList<MutableList<FloatArray>>()
            val mergedColors = ArrayList<Pair<FloatArray?, FloatArray?>>()
            val mergedGaps = ArrayList<MutableList<Float>>()
            val mergedIsTabular = ArrayList<Boolean>()

            for (i in ordered.indices) {
                val blk = ordered[i]
                val (curBg, curInk) = colorInfo[i]
                val startsBullet = BULLET_START_REGEX.containsMatchIn(blk.text)
                val curTabular = hasRowSibling[i]
                val curTitleCase = isTitleCaseItem(blk.text)
                val curLowerWrap = startsWithLowercaseLatin(blk.text)

                var bestIdx = -1
                if (!startsBullet && !curTabular) {
                    for (idx in merged.indices.reversed()) {
                        if (mergedIsTabular[idx]) continue
                        val prev = merged[idx]
                        if (abs(prev.angleDeg - blk.angleDeg) > 6.5f) continue

                        val refAngle = prev.angleDeg
                        val localPrev = mergedLocalLines[idx]
                        val lastL = localPrev.last()
                        val pu1 = localPrev.minOf { it[0] }
                        val pu2 = localPrev.maxOf { it[2] }
                        val cb = quadsToLocalBounds(blk.quads, 0f, 0f, refAngle)
                        val cu1 = cb[0]; val cv1 = cb[1]; val cu2 = cb[2]; val cv2 = cb[3]

                        val bh = max(1f, cv2 - cv1)
                        val bw = max(1f, cu2 - cu1)
                        val prevLineH = prev.avgLineHeight
                        val refH = max(prevLineH, bh)

                        val vGap = cv1 - lastL[3]
                        val maxGap = if (curLowerWrap) refH * 0.60f else refH * 0.52f
                        if (vGap < -refH * 0.25f || vGap > maxGap) continue

                        val prevGaps = mergedGaps[idx]
                        if (prevGaps.isNotEmpty()) {
                            val medGap = prevGaps.sorted()[prevGaps.size / 2]
                            if (vGap > max(medGap * 1.55f + 3f, refH * 0.48f)) continue
                        }

                        if (max(prevLineH, bh) / max(1f, min(prevLineH, bh)) > 1.32f) continue

                        val (pbg, pink) = mergedColors[idx]
                        if (pbg != null && curBg != null) {
                            if (abs(pbg[0] - curBg[0]) + abs(pbg[1] - curBg[1]) + abs(pbg[2] - curBg[2]) > 60f) continue
                        }
                        if (pink != null && curInk != null) {
                            if (abs(pink[0] - curInk[0]) + abs(pink[1] - curInk[1]) + abs(pink[2] - curInk[2]) > 85f) continue
                        }

                        val prevLastW = max(1f, lastL[2] - lastL[0])
                        val prevMaxW = localPrev.maxOf { it[2] - it[0] }
                        val prevTrimmed = prev.text.trimEnd()
                        val prevLastChar = prevTrimmed.lastOrNull()

                        if (curTitleCase && !curLowerWrap && isTitleCaseItem(prevTrimmed)) continue

                        if (prevLastChar != null && prevLastChar in ".!?。！？") {
                            val headSlice = blk.text.take(16)
                            if (localPrev.size == 1 && (curTitleCase || ':' in headSlice || '：' in headSlice)) continue
                            if (localPrev.size >= 2 && prevLastW < prevMaxW * 0.86f) continue
                        }
                        if (prevLastChar != null && prevLastChar in ":：" && localPrev.size == 1 && bw > prevLastW * 1.35f) {
                            continue
                        }

                        // Avoid gluing two short unrelated uppercase labels stacked vertically
                        val firstNonSpace = blk.text.trimStart().firstOrNull()
                        if (!curLowerWrap && localPrev.size == 1 && prevLastW < refH * 11.5f && firstNonSpace != null && firstNonSpace in 'A'..'Z') {
                            continue
                        }

                        val curCx = (cu1 + cu2) * 0.5f
                        val prevCx = (lastL[0] + lastL[2]) * 0.5f
                        val inter = min(cu2, pu2) - max(cu1, pu1)
                        val minW = min(bw, max(1f, pu2 - pu1))
                        val leftClose = abs(cu1 - pu1) <= refH * 2.0f
                        val centerClose = abs(curCx - prevCx) <= refH * 1.5f
                        val rightClose = abs(cu2 - pu2) <= refH * 1.6f
                        if (inter > minW * 0.30f && (leftClose || centerClose || rightClose)) {
                            bestIdx = idx
                            break
                        }
                    }
                }

                if (bestIdx >= 0) {
                    val prev = merged[bestIdx]
                    val pb = prev.box
                    val b = blk.box
                    val lastCh = prev.text.trimEnd().lastOrNull()
                    val firstCh = blk.text.trimStart().firstOrNull()
                    val joinedText = if (lastCh == '-' && firstCh != null && firstCh.code < 128) {
                        "${prev.text.trimEnd().dropLast(1)}${blk.text.trimStart()}"
                    } else {
                        val joiner = if (lastCh != null && firstCh != null && lastCh.code < 128 && firstCh.code < 128) " " else ""
                        "${prev.text.trimEnd()}$joiner${blk.text.trimStart()}"
                    }
                    val newLines = prev.lineBoxes + b
                    val newQuads = prev.quads + blk.quads
                    val curLocal = quadsToLocalBounds(blk.quads, 0f, 0f, prev.angleDeg)
                    mergedGaps[bestIdx].add(curLocal[1] - mergedLocalLines[bestIdx].last()[3])
                    mergedLocalLines[bestIdx].add(curLocal)

                    val allLoc = mergedLocalLines[bestIdx]
                    val hs = allLoc.map { max(1f, it[3] - it[1]) }.sorted()
                    val medH = hs[hs.size / 2]
                    val ou = max(1f, allLoc.maxOf { it[2] } - allLoc.minOf { it[0] })
                    val ov = max(1f, allLoc.maxOf { it[3] } - allLoc.minOf { it[1] })

                    merged[bestIdx] = OcrBlock(
                        text = joinedText,
                        box = OcrBox(
                            left = min(pb.left, b.left),
                            top = min(pb.top, b.top),
                            right = max(pb.right, b.right),
                            bottom = max(pb.bottom, b.bottom),
                        ),
                        score = (prev.score * prev.lineBoxes.size + blk.score) / newLines.size,
                        lineBoxes = newLines,
                        avgLineHeight = medH,
                        alignment = inferAlignmentLocal(allLoc),
                        angleDeg = prev.angleDeg,
                        orientedWidth = ou,
                        orientedHeight = ov,
                        quads = newQuads,
                    )
                } else {
                    val align = if (detectCenteredButton(pixels, imgW, imgH, blk.box, blk.angleDeg)) TextAlignMode.CENTER else TextAlignMode.LEFT
                    val loc = quadsToLocalBounds(blk.quads, 0f, 0f, blk.angleDeg)
                    merged.add(
                        OcrBlock(
                            text = blk.text,
                            box = blk.box,
                            score = blk.score,
                            lineBoxes = listOf(blk.box),
                            avgLineHeight = max(1f, loc[3] - loc[1]),
                            alignment = align,
                            angleDeg = blk.angleDeg,
                            orientedWidth = max(1f, loc[2] - loc[0]),
                            orientedHeight = max(1f, loc[3] - loc[1]),
                            quads = blk.quads,
                        )
                    )
                    mergedLocalLines.add(mutableListOf(loc))
                    mergedColors.add(curBg to curInk)
                    mergedGaps.add(mutableListOf())
                    mergedIsTabular.add(curTabular)
                }
            }
            return merged
        }
    }
}
