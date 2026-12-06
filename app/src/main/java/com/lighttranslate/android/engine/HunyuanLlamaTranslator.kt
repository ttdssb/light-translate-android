package com.lighttranslate.android.engine

import android.os.ParcelFileDescriptor
import com.lighttranslate.android.data.GgufModelSpec
import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.data.TranslationEngine
import com.lighttranslate.android.data.TranslationResult
import org.nehuatl.llamacpp.LlamaContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device Tencent Hunyuan HY-MT1.5-1.8B (GGUF) translation engine powered by llama.cpp ARM64 SIMD.
 * Supports 33+ languages directly with long-context coherence and real-time token streaming.
 */
class HunyuanLlamaTranslator(private val ggufRoot: File) {

    private val lock = Any()
    private val idCounter = AtomicInteger(1)

    @Volatile
    private var activeContext: LlamaContext? = null
    private var loadedModelId: String? = null

    fun modelFile(spec: GgufModelSpec): File = File(ggufRoot, spec.fileName)

    fun isModelInstalled(spec: GgufModelSpec): Boolean {
        val f = modelFile(spec)
        // GGUF files are several hundred MB; > 100 MB sanity guard prevents partial files
        return f.exists() && f.length() > 100L * 1024L * 1024L
    }

    fun getInstalledGgufIds(): Set<String> =
        PackCatalog.GGUF_MODELS.filter { isModelInstalled(it) }.map { it.id }.toSet()

    fun stopGeneration() {
        runCatching { activeContext?.stopCompletion() }
    }

    fun release() {
        synchronized(lock) {
            runCatching { activeContext?.release() }
            activeContext = null
            loadedModelId = null
        }
    }

    fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        spec: GgufModelSpec,
        onPartial: ((String) -> Unit)? = null,
    ): TranslationResult {
        val t0 = System.currentTimeMillis()
        val raw = text.trim()
        if (raw.isEmpty()) {
            return TranslationResult(
                sourceText = "",
                translatedText = "",
                detectedSourceLang = if (sourceLang == "auto") "en" else sourceLang,
                targetLang = targetLang,
                elapsedMs = 0L,
                engine = TranslationEngine.HUNYUAN_GGUF,
            )
        }

        val detected = if (sourceLang == "auto") LanguageDetector.detect(raw) else sourceLang
        val resolvedTarget = if (sourceLang == "auto") {
            PackCatalog.smartTargetLanguage(detected, targetLang)
        } else {
            targetLang
        }

        if (detected == resolvedTarget) {
            return TranslationResult(
                sourceText = raw,
                translatedText = raw,
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                engine = TranslationEngine.HUNYUAN_GGUF,
            )
        }

        if (!isModelInstalled(spec)) {
            return TranslationResult(
                sourceText = raw,
                translatedText = "",
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                engine = TranslationEngine.HUNYUAN_GGUF,
                error = "尚未下载「${spec.displayName}」（约 ${spec.approxSizeMb} MB），请前往「离线包」页一键下载，或切回「极速离线」模式。",
                missingGguf = true,
            )
        }

        return try {
            val translated = synchronized(lock) {
                val ctx = ensureContextLoaded(spec)
                val userPrompt = buildOfficialPrompt(raw, detected, resolvedTarget)

                // Apply GGUF built-in chat template (fallback to official Hunyuan HY-MT1.5 template)
                val formatted = runCatching {
                    ctx.getFormattedChat(
                        listOf(mapOf("role" to "user", "content" to userPrompt)),
                        "",
                    )
                }.getOrNull().takeIf { !it.isNullOrBlank() }
                    ?: "<｜hy_begin▁of▁sentence｜><｜hy_User｜>$userPrompt<｜hy_Assistant｜>"

                val streamed = StringBuilder()
                ctx.setTokenCallback { token ->
                    if (token.isNotEmpty()) {
                        streamed.append(token)
                        val cleanedNow = cleanOutput(streamed.toString())
                        if (cleanedNow.isNotEmpty()) {
                            onPartial?.invoke(cleanedNow)
                        }
                    }
                }

                val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
                val maxTokens = (raw.length * 3 + 96).coerceIn(256, 1536)

                val resultMap = ctx.completion(
                    mapOf(
                        "prompt" to formatted,
                        "temperature" to 0.4,
                        "top_k" to 20,
                        "top_p" to 0.6,
                        "penalty_repeat" to 1.05,
                        "n_predict" to maxTokens,
                        "n_threads" to threads,
                        "emit_partial_completion" to true,
                        "stop" to listOf(
                            "<｜hy_end▁of▁sentence｜>",
                            "<｜hy_User｜>",
                            "<｜hy_Assistant｜>",
                            "</s>",
                            "<|endoftext|>",
                        ),
                    )
                )

                val err = resultMap["error"] as? String
                if (!err.isNullOrBlank()) {
                    throw IllegalStateException(err)
                }

                val finalRaw = (resultMap["text"] as? String).takeIf { !it.isNullOrBlank() }
                    ?: streamed.toString()
                cleanOutput(finalRaw)
            }

            TranslationResult(
                sourceText = raw,
                translatedText = translated,
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                engine = TranslationEngine.HUNYUAN_GGUF,
            )
        } catch (e: Throwable) {
            TranslationResult(
                sourceText = raw,
                translatedText = "",
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                engine = TranslationEngine.HUNYUAN_GGUF,
                error = "混元大模型推理出错：${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    private fun ensureContextLoaded(spec: GgufModelSpec): LlamaContext {
        activeContext?.let { existing ->
            if (loadedModelId == spec.id) return existing
            runCatching { existing.release() }
            activeContext = null
            loadedModelId = null
        }

        val file = modelFile(spec)
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val fd = pfd.detachFd()
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)

        val ctx = LlamaContext(
            idCounter.getAndIncrement(),
            mapOf(
                "model" to file.absolutePath,
                "model_fd" to fd,
                "n_ctx" to 2048,
                "n_batch" to 512,
                "n_threads" to threads,
                "n_gpu_layers" to 0,
                "use_mmap" to true,
                "use_mlock" to false,
                "embedding" to false,
                "vocab_only" to false,
            ),
        )
        activeContext = ctx
        loadedModelId = spec.id
        return ctx
    }

    companion object {
        /**
         * Official Tencent HY-MT1.5-1.8B prompt templates (from tencent/HY-MT1.5-1.8B-GGUF README).
         */
        fun buildOfficialPrompt(sourceText: String, srcLang: String, dstLang: String): String {
            val involvesZh = srcLang in setOf("zh", "zh-Hant", "yue") ||
                dstLang in setOf("zh", "zh-Hant", "yue")
            return if (involvesZh) {
                val targetZh = PackCatalog.languageName(dstLang)
                "将以下文本翻译为${targetZh}，注意只需要输出翻译后的结果，不要额外解释：\n\n$sourceText"
            } else {
                val targetEn = PackCatalog.languageNameEn(dstLang)
                "Translate the following segment into ${targetEn}, without additional explanation.\n\n$sourceText"
            }
        }

        fun cleanOutput(raw: String): String {
            return raw
                .replace("<｜hy_end▁of▁sentence｜>", "")
                .replace("<｜hy_Assistant｜>", "")
                .replace("<｜hy_User｜>", "")
                .replace("</s>", "")
                .replace("<|endoftext|>", "")
                .trim()
        }
    }
}
