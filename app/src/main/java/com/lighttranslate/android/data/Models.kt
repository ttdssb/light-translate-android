package com.lighttranslate.android.data

data class LanguageInfo(
    val code: String,
    val nameZh: String,
    val nameEn: String,
    val nativeName: String,
)

enum class TranslationEngine(val key: String, val shortLabel: String, val fullLabel: String) {
    OPUS_ONNX("opus", "极速离线", "极速离线（Opus-MT ONNX）"),
    HUNYUAN_GGUF("hunyuan", "混元 1.8B", "混元大模型（HY-MT1.5-1.8B）");

    companion object {
        fun fromKey(key: String?): TranslationEngine =
            entries.firstOrNull { it.key == key } ?: HUNYUAN_GGUF
    }
}

data class GgufModelSpec(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val hfRepo: String,
    val fileName: String,
    val approxSizeMb: Int,
)

data class ModelPackSpec(
    val id: String,          // e.g. "en-zh"
    val fromCode: String,    // e.g. "en"
    val toCode: String,      // e.g. "zh"
    val hfRepo: String,      // e.g. "Xenova/opus-mt-en-zh"
    val approxSizeMb: Int = 110,
) {
    val requiredFiles: List<Pair<String, String>>
        get() = listOf(
            "config.json" to "config.json",
            "generation_config.json" to "generation_config.json",
            "source.spm" to "source.spm",
            "vocab.json" to "vocab.json",
            "onnx/encoder_model_quantized.onnx" to "encoder_model_quantized.onnx",
            "onnx/decoder_model_merged_quantized.onnx" to "decoder_model_merged_quantized.onnx",
        )
}

data class PackDownloadProgress(
    val packId: String,
    val currentFile: String,
    val progress: Float,     // 0f..1f
    val detail: String,
)

data class TranslationResult(
    val sourceText: String,
    val translatedText: String,
    val detectedSourceLang: String,
    val targetLang: String,
    val elapsedMs: Long,
    val engine: TranslationEngine = TranslationEngine.OPUS_ONNX,
    val usedPivot: Boolean = false,
    val error: String? = null,
    val missingPacks: List<ModelPackSpec> = emptyList(),
    val missingGguf: Boolean = false,
)

data class HistoryItem(
    val id: Long,
    val source: String,
    val translated: String,
    val srcLang: String,
    val dstLang: String,
    val timestamp: Long,
)

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色模式"),
    DARK("dark", "深色模式");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class MirrorSource(val key: String, val label: String, val baseUrl: String) {
    HF_MIRROR("hf_mirror", "国内镜像（hf-mirror，免梯直连）", "https://hf-mirror.com"),
    HUGGINGFACE("huggingface", "HuggingFace 官方源", "https://huggingface.co");

    companion object {
        fun fromKey(key: String?): MirrorSource = entries.firstOrNull { it.key == key } ?: HF_MIRROR
    }
}

data class AppSettings(
    val sourceLang: String = "auto",
    val targetLang: String = "zh",
    val engine: TranslationEngine = TranslationEngine.OPUS_ONNX,
    val selectedGgufId: String = "hy-mt1.5-1.8b-q4",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val mirrorSource: MirrorSource = MirrorSource.HF_MIRROR,
    val autoTranslate: Boolean = true,
)
