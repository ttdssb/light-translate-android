package com.lighttranslate.android

import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.engine.HunyuanLlamaTranslator
import com.lighttranslate.android.engine.LanguageDetector
import com.lighttranslate.android.engine.SentencePieceTokenizer
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
