package com.lighttranslate.android

import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.engine.HunyuanLlamaTranslator
import com.lighttranslate.android.engine.LanguageDetector
import com.lighttranslate.android.engine.OcrBlock
import com.lighttranslate.android.engine.OcrBox
import com.lighttranslate.android.engine.PaddleOcrEngine
import com.lighttranslate.android.engine.PhotoOverlayRenderer
import com.lighttranslate.android.engine.SentencePieceTokenizer
import com.lighttranslate.android.engine.TextAlignMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SentencePieceAndDetectorTest {

    @Test
    fun detectCommonLanguagesAccurately() {
        assertEquals("zh", LanguageDetector.detect("你好世界，这是纯本地离线翻译。"))
        assertEquals("en", LanguageDetector.detect("Light and fast offline translation."))
        assertEquals("ja", LanguageDetector.detect("こんにちは、オフライン翻訳です。"))
        assertEquals("ko", LanguageDetector.detect("안녕하세요, 오프라인 번역입니다."))
        assertEquals("ru", LanguageDetector.detect("Привет мир, это офлайн перевод."))
        assertEquals("fr", LanguageDetector.detect("Bonjour, merci beaucoup pour votre aide."))
        assertEquals("de", LanguageDetector.detect("Hallo, ich danke dir für das Buch."))
    }

    @Test
    fun planPivotPacksBetweenAnyTwoLanguages() {
        val installed = setOf("en-zh", "zh-en")
        val plan = PackCatalog.planRequiredPacks("ja", "zh", bidirectional = true, installedIds = installed)
        assertNotNull(plan)
        val (have, missing) = plan!!
        assertEquals(setOf("en-zh", "zh-en"), have.map { it.id }.toSet())
        assertEquals(setOf("ja-en", "en-ja"), missing.map { it.id }.toSet())
    }

    @Test
    fun hunyuanPromptAndOutputCleaningFollowsOfficialTemplate() {
        val zhPrompt = HunyuanLlamaTranslator.buildOfficialPrompt("Hello world", "en", "zh")
        assertTrue(zhPrompt.contains("将以下文本翻译为中文"))
        assertTrue(zhPrompt.endsWith("Hello world"))

        val nonZhPrompt = HunyuanLlamaTranslator.buildOfficialPrompt("Bonjour", "fr", "ja")
        assertTrue(nonZhPrompt.contains("Translate the following segment into Japanese"))

        val cleaned = HunyuanLlamaTranslator.cleanOutput("  你好世界<｜hy_end▁of▁sentence｜> ")
        assertEquals("你好世界", cleaned)
    }

    @Test
    fun paddleOcrPostProcessingDetectsDecodesAndMergesBlocks() {
        // 1. Test BFS box extraction on a 64x32 synthetic probability map
        val rw = 64
        val rh = 32
        val prob = FloatArray(rw * rh)
        for (y in 8..18) {
            for (x in 10..40) {
                prob[y * rw + x] = 0.85f
            }
        }
        val boxes = PaddleOcrEngine.extractBoxesFromProbMap(prob, rw, rh, origW = 640, origH = 320)
        assertEquals(1, boxes.size)
        assertTrue(boxes[0].width > 200 && boxes[0].height > 80)

        // 2. Test CTC greedy decode (collapsing duplicates & blanks)
        val vocab = arrayOf("", "H", "i", "!")
        // Timesteps: [H, H, blank, i, !] -> "Hi!"
        val logits = floatArrayOf(
            0.0f, 0.9f, 0.0f, 0.0f,
            0.0f, 0.8f, 0.0f, 0.0f,
            0.9f, 0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.95f, 0.0f,
            0.0f, 0.0f, 0.0f, 0.88f,
        )
        val (decoded, conf) = PaddleOcrEngine.ctcGreedyDecode(logits, timesteps = 5, numClasses = 4, vocab = vocab)
        assertEquals("Hi!", decoded)
        assertTrue(conf > 0.8f)

        // 3. Test multi-line paragraph merging (4 lines merge cleanly without the old 2-line cutoff bug!)
        val blocks = listOf(
            OcrBlock("Title", OcrBox(20, 10, 200, 44)),
            OcrBlock("Line one of a long", OcrBox(20, 100, 320, 124)),
            OcrBlock("paragraph that wraps", OcrBox(20, 132, 315, 156)),
            OcrBlock("across four separate", OcrBox(21, 164, 310, 188)),
            OcrBlock("OCR text boxes.", OcrBox(20, 196, 220, 220)),
        )
        val merged = PaddleOcrEngine.mergeParagraphBlocks(blocks)
        assertEquals(2, merged.size)
        assertEquals("Title", merged[0].text)
        assertEquals(4, merged[1].lineBoxes.size)
        assertEquals(24f, merged[1].avgLineHeight, 0.5f)
        assertEquals(TextAlignMode.LEFT, merged[1].alignment)
        assertEquals(
            "Line one of a long paragraph that wraps across four separate OCR text boxes.",
            merged[1].text,
        )

        // 4. Test non-translatable token skipping (prices, numbers, dates, already target language)
        assertTrue(PaddleOcrEngine.shouldSkipTranslation("$12.99", "zh"))
        assertTrue(PaddleOcrEngine.shouldSkipTranslation("2026-12-27", "zh"))
        assertTrue(PaddleOcrEngine.shouldSkipTranslation("第3页", "zh"))
        assertFalse(PaddleOcrEngine.shouldSkipTranslation("Grilled Salmon", "zh"))
    }

    @Test
    fun coonsPatchGradientInpaintingContrastAndAntiCollisionWorkAccurately() {
        // 1. Exact linear gradient reconstruction via Coons patch: f(x, y) = 240 - 60*u - 30*v
        val bw = 40
        val bh = 20
        val top = FloatArray(bw * 3)
        val bot = FloatArray(bw * 3)
        val left = FloatArray(bh * 3)
        val right = FloatArray(bh * 3)
        fun gradR(u: Float, v: Float) = 240f - 60f * u - 30f * v
        fun gradG(u: Float, v: Float) = 230f - 50f * u - 25f * v
        fun gradB(u: Float, v: Float) = 215f - 40f * u - 20f * v

        for (x in 0 until bw) {
            val u = x.toFloat() / (bw - 1)
            top[x * 3] = gradR(u, 0f); top[x * 3 + 1] = gradG(u, 0f); top[x * 3 + 2] = gradB(u, 0f)
            bot[x * 3] = gradR(u, 1f); bot[x * 3 + 1] = gradG(u, 1f); bot[x * 3 + 2] = gradB(u, 1f)
        }
        for (y in 0 until bh) {
            val v = y.toFloat() / (bh - 1)
            left[y * 3] = gradR(0f, v); left[y * 3 + 1] = gradG(0f, v); left[y * 3 + 2] = gradB(0f, v)
            right[y * 3] = gradR(1f, v); right[y * 3 + 1] = gradG(1f, v); right[y * 3 + 2] = gradB(1f, v)
        }
        val patch = PhotoOverlayRenderer.buildCoonsPatch(top, bot, left, right, bw, bh)
        var maxErr = 0f
        for (y in 0 until bh) {
            val v = y.toFloat() / (bh - 1)
            for (x in 0 until bw) {
                val u = x.toFloat() / (bw - 1)
                val o = (y * bw + x) * 3
                maxErr = maxOf(
                    maxErr,
                    kotlin.math.abs(patch[o] - gradR(u, v)),
                    kotlin.math.abs(patch[o + 1] - gradG(u, v)),
                    kotlin.math.abs(patch[o + 2] - gradB(u, v)),
                )
            }
        }
        assertTrue("Expected near-zero gradient error, got $maxErr", maxErr < 0.05f)

        // 2. Original crimson red ink preserved on light cream paper; low-contrast gray boosted/fallback
        val (r1, g1, b1) = PhotoOverlayRenderer.ensureReadableInk(176f, 36f, 44f, 240f, 234f, 220f, minRatio = 4.5f)
        assertTrue("Red hue should be preserved: ($r1,$g1,$b1)", r1 > 140 && g1 < 60)
        val (r2, g2, b2) = PhotoOverlayRenderer.ensureReadableInk(200f, 200f, 200f, 230f, 230f, 230f, minRatio = 4.5f)
        assertTrue("Low-contrast ink must fall back to readable dark color", PhotoOverlayRenderer.contrastRatio(r2.toFloat(), g2.toFloat(), b2.toFloat(), 230f, 230f, 230f) >= 4.5f)

        // 3. Test anti-collision free space & strict pairwise ZERO-OVERLAP collision solver!
        val box = OcrBox(50, 100, 200, 130)
        val obstacles = listOf(
            OcrBox(240, 102, 360, 128),
            OcrBox(50, 155, 220, 180),
        )
        val (freeL, freeR, freeB) = PhotoOverlayRenderer.freeSpaceAround(box, obstacles, imgW = 500, imgH = 400, margin = 4)
        assertEquals(46, freeL)
        assertEquals(36, freeR)
        assertEquals(21, freeB)

        val chaoticBoxes = listOf(
            OcrBox(10, 10, 200, 48),
            OcrBox(14, 30, 220, 68),
            OcrBox(12, 52, 195, 92),
            OcrBox(155, 12, 320, 46),
            OcrBox(160, 36, 330, 74),
        )
        val resolved = PhotoOverlayRenderer.resolveBoxCollisions(chaoticBoxes, gutter = 3)
        assertEquals(chaoticBoxes.size, resolved.size)
        for (i in resolved.indices) {
            for (j in i + 1 until resolved.size) {
                val a = resolved[i]
                val b = resolved[j]
                val ovX = minOf(a.right, b.right) - maxOf(a.left, b.left)
                val ovY = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                assertTrue("Boxes $a and $b must not overlap!", ovX <= 0 || ovY <= 0)
            }
        }
    }

    @Test
    fun pcaOrientedBoxesValleySplitAndTableProtectionWorkAccurately() {
        // 1. 15-degree tilted text bar in probability map -> PCA recovers ~15deg angle & true thin height!
        val rw = 160
        val rh = 96
        val tiltedMap = FloatArray(rw * rh)
        val angleRad = Math.toRadians(15.0)
        val ca = kotlin.math.cos(angleRad)
        val sa = kotlin.math.sin(angleRad)
        val cx = 80.0
        val cy = 48.0
        for (y in 0 until rh) {
            for (x in 0 until rw) {
                val dx = x - cx
                val dy = y - cy
                val u = dx * ca + dy * sa
                val v = -dx * sa + dy * ca
                if (kotlin.math.abs(u) <= 50.0 && kotlin.math.abs(v) <= 4.0) {
                    tiltedMap[y * rw + x] = 0.90f
                }
            }
        }
        val quads = PaddleOcrEngine.extractOrientedQuadsFromProbMap(tiltedMap, rw, rh, origW = 1600, origH = 960)
        assertEquals(1, quads.size)
        assertTrue("Expected angle near 15 deg, got ${quads[0].angleDeg}", kotlin.math.abs(quads[0].angleDeg - 15f) < 3.0f)
        // Axis-aligned enclosing height would be > 300px, true oriented height must stay compact (< 220px)
        assertTrue("True oriented height should be much smaller than width", quads[0].height < quads[0].width * 0.30f)

        // 2. Two dense horizontal lines bridged by a 1px artifact -> valley splitter cleanly yields 2 boxes!
        val fusedMap = FloatArray(120 * 64)
        for (x in 10..105) {
            for (y in 12..20) fusedMap[y * 120 + x] = 0.88f
            for (y in 25..33) fusedMap[y * 120 + x] = 0.88f
        }
        // Single-pixel bridge connecting row 1 and row 2
        for (y in 21..24) fusedMap[y * 120 + 50] = 0.80f
        val splitQuads = PaddleOcrEngine.extractOrientedQuadsFromProbMap(fusedMap, 120, 64, origW = 1200, origH = 640)
        assertEquals("Fused 2-line blob must split into 2 clean lines!", 2, splitQuads.size)

        // 3. Tabular 2-column rows & Title-Case menus must NOT merge vertically!
        val tableBlocks = listOf(
            OcrBlock("Model", OcrBox(20, 40, 80, 62)),
            OcrBlock("Compact Wireless Speaker", OcrBox(140, 40, 400, 62)),
            OcrBlock("Power", OcrBox(20, 72, 80, 94)),
            OcrBlock("USB-C Fast Charging", OcrBox(140, 72, 360, 94)),
        )
        val mergedTable = PaddleOcrEngine.mergeParagraphBlocks(tableBlocks)
        assertEquals("2-column table cells must remain 4 separate blocks!", 4, mergedTable.size)

        val menuBlocks = listOf(
            OcrBlock("Espresso Double Shot", OcrBox(30, 60, 240, 82)),
            OcrBlock("Caramel Macchiato Iced", OcrBox(30, 94, 250, 116)),
            OcrBlock("Vanilla Oat Milk Latte", OcrBox(30, 128, 240, 150)),
        )
        val mergedMenu = PaddleOcrEngine.mergeParagraphBlocks(menuBlocks)
        assertEquals("Title-Case coffee menu items must remain 3 separate blocks!", 3, mergedMenu.size)
    }

    @Test
    fun pureKotlinSentencePieceViterbiEncodesAndDecodes() {
        val spmBytes = buildSyntheticSpm(
            listOf(
                Triple("<unk>", 0f, 2),
                Triple("<s>", 0f, 3),
                Triple("</s>", 0f, 3),
                Triple("\u2581hello", -1.2f, 1),
                Triple("\u2581world", -1.5f, 1),
                Triple("!", -2.0f, 1),
                Triple("\u2581", -5.0f, 1),
                Triple("h", -8.0f, 1),
            )
        )
        val vocab = JSONObject(
            mapOf(
                "</s>" to 0,
                "<unk>" to 1,
                "\u2581hello" to 10,
                "\u2581world" to 11,
                "!" to 12,
                "<pad>" to 65000,
            )
        )
        val tok = SentencePieceTokenizer.fromBytesAndJson(spmBytes, vocab, eosId = 0, padId = 65000)
        val pieces = tok.encodeToPieces("hello world!")
        assertEquals(listOf("\u2581hello", "\u2581world", "!"), pieces)

        val ids = tok.encode("hello world!")
        assertTrue(ids.contentEquals(longArrayOf(10L, 11L, 12L, 0L)))

        val decoded = tok.decode(listOf(65000, 10, 11, 12, 0))
        assertEquals("hello world!", decoded)
    }

    private fun buildSyntheticSpm(pieces: List<Triple<String, Float, Int>>): ByteArray {
        val root = ByteArrayOutputStream()
        for ((str, score, type) in pieces) {
            val sub = ByteArrayOutputStream()
            val strBytes = str.toByteArray(Charsets.UTF_8)
            // Field 1 (string): tag = (1 << 3) | 2 = 0x0A
            sub.write(0x0A)
            writeVarint(sub, strBytes.size)
            sub.write(strBytes)
            // Field 2 (float32): tag = (2 << 3) | 5 = 0x15
            sub.write(0x15)
            sub.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(score).array())
            // Field 3 (varint): tag = (3 << 3) | 0 = 0x18
            sub.write(0x18)
            writeVarint(sub, type)

            val subBytes = sub.toByteArray()
            root.write(0x0A)
            writeVarint(root, subBytes.size)
            root.write(subBytes)
        }
        return root.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while (true) {
            if ((v and 0x7F.inv()) == 0) {
                out.write(v)
                return
            }
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
    }
}
