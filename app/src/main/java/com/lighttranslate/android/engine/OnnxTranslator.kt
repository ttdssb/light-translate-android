package com.lighttranslate.android.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.lighttranslate.android.data.ModelPackSpec
import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.data.TranslationResult
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Pure local ONNX Runtime MarianMT (Opus-MT) neural machine translation engine.
 * Zero Google services dependency; supports KV-cache fast decoding and automatic English pivot.
 */
class OnnxTranslator(private val modelsRoot: File) {

    private val ortEnv: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val lock = Any()

    // Keep up to 2 loaded packs in RAM (e.g. en-zh + zh-en, or pivot legs) to balance speed & mobile RAM
    private val loadedPacks = object : LinkedHashMap<String, LoadedPack>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LoadedPack>?): Boolean {
            if (size > 2) {
                eldest?.value?.close()
                return true
            }
            return false
        }
    }

    private data class MarianConfig(
        val padTokenId: Int,
        val eosTokenId: Int,
        val decoderStartTokenId: Int,
        val decoderLayers: Int,
        val decoderAttentionHeads: Int,
        val dModel: Int,
        val maxPositionEmbeddings: Int,
    ) {
        val headDim: Int get() = dModel / decoderAttentionHeads
    }

    private class LoadedPack(
        val spec: ModelPackSpec,
        val config: MarianConfig,
        val tokenizer: SentencePieceTokenizer,
        val encoder: OrtSession,
        val decoder: OrtSession,
    ) {
        fun close() {
            runCatching { encoder.close() }
            runCatching { decoder.close() }
        }
    }

    fun packDir(spec: ModelPackSpec): File = File(modelsRoot, spec.id)

    fun isPackInstalled(spec: ModelPackSpec): Boolean {
        val dir = packDir(spec)
        if (!dir.isDirectory) return false
        return spec.requiredFiles.all { (_, localName) ->
            val f = File(dir, localName)
            f.exists() && f.length() > 0L
        }
    }

    fun getInstalledPackIds(): Set<String> =
        PackCatalog.ALL_PACKS.filter { isPackInstalled(it) }.map { it.id }.toSet()

    fun evictPack(packId: String) {
        synchronized(lock) {
            loadedPacks.remove(packId)?.close()
        }
    }

    fun closeAll() {
        synchronized(lock) {
            loadedPacks.values.forEach { it.close() }
            loadedPacks.clear()
        }
    }

    fun translate(text: String, sourceLang: String = "auto", targetLang: String = "zh"): TranslationResult {
        val t0 = System.currentTimeMillis()
        val raw = text.trim()
        if (raw.isEmpty()) {
            return TranslationResult(
                sourceText = "",
                translatedText = "",
                detectedSourceLang = if (sourceLang == "auto") "en" else sourceLang,
                targetLang = targetLang,
                elapsedMs = 0L,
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
            )
        }

        val route = PackCatalog.resolveRoute(detected, resolvedTarget)
            ?: return TranslationResult(
                sourceText = raw,
                translatedText = "",
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                error = "离线模型仓库暂不支持「${PackCatalog.languageName(detected)} → ${PackCatalog.languageName(resolvedTarget)}」。",
            )

        val missing = route.filterNot { isPackInstalled(it) }
        if (missing.isNotEmpty()) {
            val missingNames = missing.joinToString("、") {
                "${PackCatalog.languageName(it.fromCode)}→${PackCatalog.languageName(it.toCode)}"
            }
            return TranslationResult(
                sourceText = raw,
                translatedText = "",
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                error = "尚未下载「$missingNames」离线模型包，请点击下方按钮前往下载。",
                missingPacks = missing,
            )
        }

        return try {
            val translated = synchronized(lock) {
                var current = raw
                for (stepSpec in route) {
                    val pack = loadOrGetPack(stepSpec)
                    current = translateDocument(pack, current)
                }
                current
            }
            TranslationResult(
                sourceText = raw,
                translatedText = translated,
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                usedPivot = route.size > 1,
            )
        } catch (e: Exception) {
            TranslationResult(
                sourceText = raw,
                translatedText = "",
                detectedSourceLang = detected,
                targetLang = resolvedTarget,
                elapsedMs = System.currentTimeMillis() - t0,
                error = "离线翻译出错：${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    private fun loadOrGetPack(spec: ModelPackSpec): LoadedPack {
        loadedPacks[spec.id]?.let { return it }

        val dir = packDir(spec)
        val cfgJson = JSONObject(File(dir, "config.json").readText(Charsets.UTF_8))
        val cfg = MarianConfig(
            padTokenId = cfgJson.optInt("pad_token_id", 65000),
            eosTokenId = cfgJson.optInt("eos_token_id", 0),
            decoderStartTokenId = cfgJson.optInt("decoder_start_token_id", cfgJson.optInt("pad_token_id", 65000)),
            decoderLayers = cfgJson.optInt("decoder_layers", 6),
            decoderAttentionHeads = cfgJson.optInt("decoder_attention_heads", 8),
            dModel = cfgJson.optInt("d_model", 512),
            maxPositionEmbeddings = cfgJson.optInt("max_position_embeddings", 512),
        )

        val tokenizer = SentencePieceTokenizer.load(
            spmFile = File(dir, "source.spm"),
            vocabFile = File(dir, "vocab.json"),
            eosId = cfg.eosTokenId,
            padId = cfg.padTokenId,
        )

        val opts = OrtSession.SessionOptions().apply {
            val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

        val encoder = ortEnv.createSession(File(dir, "encoder_model_quantized.onnx").absolutePath, opts)
        val decoder = ortEnv.createSession(File(dir, "decoder_model_merged_quantized.onnx").absolutePath, opts)

        val pack = LoadedPack(spec, cfg, tokenizer, encoder, decoder)
        loadedPacks[spec.id] = pack
        return pack
    }

    private fun translateDocument(pack: LoadedPack, text: String): String {
        val lines = text.split("\n")
        return lines.joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                ""
            } else {
                val sentences = splitSentences(trimmed)
                val joiner = if (pack.spec.toCode in setOf("zh", "ja", "th")) "" else " "
                sentences.joinToString(joiner) { sent ->
                    translateSentence(pack, sent)
                }.trim()
            }
        }
    }

    private fun splitSentences(text: String): List<String> {
        if (text.length <= 72) return listOf(text)
        val regex = Regex("(?<=[。！？!?；;])\\s*|(?<=\\.)\\s+(?=[A-Z0-9\\u4e00-\\u9fff])")
        val parts = text.split(regex).map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.isEmpty()) listOf(text) else parts
    }

    private fun translateSentence(pack: LoadedPack, sentence: String): String {
        val cfg = pack.config
        val inputIds = pack.tokenizer.encode(sentence, maxTokens = minOf(256, cfg.maxPositionEmbeddings))
        val seqLen = inputIds.size.toLong()
        val attnMask = LongArray(inputIds.size) { 1L }

        val inputIdsTensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(inputIds), longArrayOf(1L, seqLen))
        val attnMaskTensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(attnMask), longArrayOf(1L, seqLen))

        var encResult: OrtSession.Result? = null
        val pastTensors = HashMap<String, OnnxTensor>(cfg.decoderLayers * 4)

        try {
            encResult = pack.encoder.run(
                mapOf(
                    "input_ids" to inputIdsTensor,
                    "attention_mask" to attnMaskTensor,
                )
            )
            val encHiddenTensor = encResult[0] as OnnxTensor

            // Initialize empty KV-cache tensors for step 0: shape [1, n_heads, 0, head_dim]
            val emptyShape = longArrayOf(1L, cfg.decoderAttentionHeads.toLong(), 0L, cfg.headDim.toLong())
            for (l in 0 until cfg.decoderLayers) {
                pastTensors["past_key_values.$l.decoder.key"] =
                    OnnxTensor.createTensor(ortEnv, ByteBuffer.allocateDirect(0).asFloatBuffer(), emptyShape)
                pastTensors["past_key_values.$l.decoder.value"] =
                    OnnxTensor.createTensor(ortEnv, ByteBuffer.allocateDirect(0).asFloatBuffer(), emptyShape)
                pastTensors["past_key_values.$l.encoder.key"] =
                    OnnxTensor.createTensor(ortEnv, ByteBuffer.allocateDirect(0).asFloatBuffer(), emptyShape)
                pastTensors["past_key_values.$l.encoder.value"] =
                    OnnxTensor.createTensor(ortEnv, ByteBuffer.allocateDirect(0).asFloatBuffer(), emptyShape)
            }

            val decoderOutputNames = pack.decoder.outputNames.toList()
            val generated = ArrayList<Int>(64)
            var currentToken = cfg.decoderStartTokenId.toLong()
            val maxSteps = minOf(256, (inputIds.size * 3 + 24).coerceAtLeast(48))

            // Track recent tokens for lightweight anti-loop repetition damping
            var repeatCount = 0
            var lastToken = -1

            for (step in 0 until maxSteps) {
                val stepInput = OnnxTensor.createTensor(
                    ortEnv,
                    LongBuffer.wrap(longArrayOf(currentToken)),
                    longArrayOf(1L, 1L),
                )
                val useCacheTensor = OnnxTensor.createTensor(
                    ortEnv,
                    booleanArrayOf(step > 0),
                )

                val feeds = HashMap<String, OnnxTensor>(cfg.decoderLayers * 4 + 4)
                feeds["encoder_attention_mask"] = attnMaskTensor
                feeds["input_ids"] = stepInput
                feeds["encoder_hidden_states"] = encHiddenTensor
                feeds["use_cache_branch"] = useCacheTensor
                feeds.putAll(pastTensors)

                var decResult: OrtSession.Result? = null
                try {
                    decResult = pack.decoder.run(feeds)
                    val logitsTensor = decResult[0] as OnnxTensor
                    val nextToken = argmaxLogits(
                        logitsTensor = logitsTensor,
                        padTokenId = cfg.padTokenId,
                        generated = generated,
                    )

                    if (nextToken == cfg.eosTokenId) {
                        break
                    }
                    if (nextToken == lastToken) {
                        repeatCount++
                        if (repeatCount >= 5) break
                    } else {
                        lastToken = nextToken
                        repeatCount = 0
                    }

                    generated.add(nextToken)
                    currentToken = nextToken.toLong()

                    // Clone present KV tensors into our owned pastTensors before closing decResult
                    for (idx in 1 until decoderOutputNames.size) {
                        val outName = decoderOutputNames[idx]
                        val pastKey = outName.replace("present.", "past_key_values.")
                        if (step == 0 || pastKey.contains(".decoder.")) {
                            val presentTensor = decResult[idx] as OnnxTensor
                            val cloned = cloneFloatTensor(presentTensor)
                            pastTensors.put(pastKey, cloned)?.close()
                        }
                    }
                } finally {
                    decResult?.close()
                    stepInput.close()
                    useCacheTensor.close()
                }
            }

            return pack.tokenizer.decode(generated)
        } finally {
            pastTensors.values.forEach { runCatching { it.close() } }
            pastTensors.clear()
            runCatching { encResult?.close() }
            runCatching { inputIdsTensor.close() }
            runCatching { attnMaskTensor.close() }
        }
    }

    private fun argmaxLogits(
        logitsTensor: OnnxTensor,
        padTokenId: Int,
        generated: List<Int>,
    ): Int {
        val fb = logitsTensor.floatBuffer
        val vocabSize = fb.remaining()
        var bestId = 0
        var bestVal = Float.NEGATIVE_INFINITY

        // Lightweight repetition penalty on recent 4 tokens to avoid greedy loops
        val recentStart = (generated.size - 4).coerceAtLeast(0)
        for (i in 0 until vocabSize) {
            if (i == padTokenId) continue
            var v = fb.get(i)
            for (r in recentStart until generated.size) {
                if (generated[r] == i) {
                    v = if (v > 0f) v / 1.15f else v * 1.15f
                    break
                }
            }
            if (v > bestVal) {
                bestVal = v
                bestId = i
            }
        }
        return bestId
    }

    private fun cloneFloatTensor(src: OnnxTensor): OnnxTensor {
        val shape = src.info.shape
        val srcBuf = src.floatBuffer.duplicate()
        val count = srcBuf.remaining()
        val copy = ByteBuffer.allocateDirect(count * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        copy.put(srcBuf)
        copy.rewind()
        return OnnxTensor.createTensor(ortEnv, copy, shape)
    }
}
