package com.lighttranslate.android.data

object PackCatalog {

    val SUPPORTED_LANGUAGES: List<LanguageInfo> = listOf(
        LanguageInfo("auto", "自动检测", "Auto", "Auto"),
        LanguageInfo("zh", "中文", "Chinese", "中文"),
        LanguageInfo("en", "英语", "English", "English"),
        LanguageInfo("ja", "日语", "Japanese", "日本語"),
        LanguageInfo("ko", "韩语", "Korean", "한국어"),
        LanguageInfo("fr", "法语", "French", "Français"),
        LanguageInfo("de", "德语", "German", "Deutsch"),
        LanguageInfo("es", "西班牙语", "Spanish", "Español"),
        LanguageInfo("ru", "俄语", "Russian", "Русский"),
        LanguageInfo("pt", "葡萄牙语", "Portuguese", "Português"),
        LanguageInfo("it", "意大利语", "Italian", "Italiano"),
        LanguageInfo("ar", "阿拉伯语", "Arabic", "العربية"),
        LanguageInfo("vi", "越南语", "Vietnamese", "Tiếng Việt"),
        LanguageInfo("th", "泰语", "Thai", "ไทย"),
        LanguageInfo("id", "印尼语", "Indonesian", "Bahasa Indonesia"),
        LanguageInfo("zh-Hant", "繁体中文", "Traditional Chinese", "繁體中文"),
        LanguageInfo("yue", "粤语", "Cantonese", "粵語"),
    )

    val TARGET_LANGUAGES: List<LanguageInfo> = SUPPORTED_LANGUAGES.filter { it.code != "auto" }

    private val langMap: Map<String, LanguageInfo> = SUPPORTED_LANGUAGES.associateBy { it.code }

    fun languageName(code: String): String = langMap[code]?.nameZh ?: code.uppercase()

    fun languageNameEn(code: String): String = langMap[code]?.nameEn ?: code.uppercase()

    fun smartTargetLanguage(detectedSource: String, preferredTarget: String): String {
        if (preferredTarget != detectedSource) return preferredTarget
        return if (detectedSource == "zh") "en" else "zh"
    }

    /**
     * Tencent Hunyuan dedicated mobile translation GGUF models (1 file covers 33+ languages directly!).
     */
    val GGUF_MODELS: List<GgufModelSpec> = listOf(
        GgufModelSpec(
            id = "hy-mt1.5-1.8b-q4",
            displayName = "混元 HY-MT1.5-1.8B (Q4_K_M · 推荐)",
            subtitle = "1个模型支持 33+ 语种长文本高质量互译，速度与质量最均衡",
            hfRepo = "tencent/HY-MT1.5-1.8B-GGUF",
            fileName = "HY-MT1.5-1.8B-Q4_K_M.gguf",
            approxSizeMb = 1081,
        ),
        GgufModelSpec(
            id = "hy-mt1.5-1.8b-q6",
            displayName = "混元 HY-MT1.5-1.8B (Q6_K · 旗舰高清)",
            subtitle = "更高量化精度，适合 12GB+ 内存旗舰手机",
            hfRepo = "tencent/HY-MT1.5-1.8B-GGUF",
            fileName = "HY-MT1.5-1.8B-Q6_K.gguf",
            approxSizeMb = 1407,
        ),
    )

    fun findGgufModel(id: String): GgufModelSpec =
        GGUF_MODELS.firstOrNull { it.id == id } ?: GGUF_MODELS.first()

    /**
     * Verified INT8 quantized Opus-MT ONNX repos hosted on HuggingFace & hf-mirror.com.
     * Any non-English pair (e.g. ja <-> zh, fr <-> de) automatically pivots through English!
     */
    val ALL_PACKS: List<ModelPackSpec> = listOf(
        ModelPackSpec("en-zh", "en", "zh", "Xenova/opus-mt-en-zh", 110),
        ModelPackSpec("zh-en", "zh", "en", "Xenova/opus-mt-zh-en", 110),
        ModelPackSpec("ja-en", "ja", "en", "Xenova/opus-mt-ja-en", 105),
        ModelPackSpec("en-ja", "en", "ja", "Xenova/opus-mt-en-jap", 105),
        ModelPackSpec("ko-en", "ko", "en", "Xenova/opus-mt-ko-en", 105),
        ModelPackSpec("fr-en", "fr", "en", "Xenova/opus-mt-fr-en", 105),
        ModelPackSpec("en-fr", "en", "fr", "Xenova/opus-mt-en-fr", 105),
        ModelPackSpec("de-en", "de", "en", "Xenova/opus-mt-de-en", 105),
        ModelPackSpec("en-de", "en", "de", "Xenova/opus-mt-en-de", 105),
        ModelPackSpec("es-en", "es", "en", "Xenova/opus-mt-es-en", 105),
        ModelPackSpec("en-es", "en", "es", "Xenova/opus-mt-en-es", 105),
        ModelPackSpec("ru-en", "ru", "en", "Xenova/opus-mt-ru-en", 105),
        ModelPackSpec("en-ru", "en", "ru", "Xenova/opus-mt-en-ru", 105),
        ModelPackSpec("it-en", "it", "en", "Xenova/opus-mt-it-en", 105),
        ModelPackSpec("en-it", "en", "it", "Xenova/opus-mt-en-it", 105),
        ModelPackSpec("ar-en", "ar", "en", "Xenova/opus-mt-ar-en", 105),
        ModelPackSpec("en-ar", "en", "ar", "Xenova/opus-mt-en-ar", 105),
        ModelPackSpec("vi-en", "vi", "en", "Xenova/opus-mt-vi-en", 105),
        ModelPackSpec("en-vi", "en", "vi", "Xenova/opus-mt-en-vi", 105),
        ModelPackSpec("th-en", "th", "en", "Xenova/opus-mt-th-en", 105),
        ModelPackSpec("id-en", "id", "en", "Xenova/opus-mt-id-en", 105),
        ModelPackSpec("en-id", "en", "id", "Xenova/opus-mt-en-id", 105),
    )

    private val byPair: Map<Pair<String, String>, ModelPackSpec> =
        ALL_PACKS.associateBy { it.fromCode to it.toCode }

    fun findDirectPack(from: String, to: String): ModelPackSpec? = byPair[from to to]

    fun resolveRoute(from: String, to: String): List<ModelPackSpec>? {
        if (from == to) return emptyList()
        val direct = findDirectPack(from, to)
        if (direct != null) return listOf(direct)
        if (from != "en" && to != "en") {
            val leg1 = findDirectPack(from, "en")
            val leg2 = findDirectPack("en", to)
            if (leg1 != null && leg2 != null) return listOf(leg1, leg2)
        }
        return null
    }

    fun planRequiredPacks(
        langA: String,
        langB: String,
        bidirectional: Boolean,
        installedIds: Set<String>,
    ): Pair<List<ModelPackSpec>, List<ModelPackSpec>>? {
        if (langA == langB || langA == "auto" || langB == "auto") return emptyList<ModelPackSpec>() to emptyList()
        val needed = LinkedHashMap<String, ModelPackSpec>()
        val route1 = resolveRoute(langA, langB) ?: return null
        route1.forEach { needed[it.id] = it }
        if (bidirectional) {
            val route2 = resolveRoute(langB, langA)
            route2?.forEach { needed[it.id] = it }
        }
        val have = needed.values.filter { it.id in installedIds }
        val missing = needed.values.filter { it.id !in installedIds }
        return have to missing
    }
}
