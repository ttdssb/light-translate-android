package com.lighttranslate.android.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lighttranslate.android.data.AppPreferences
import com.lighttranslate.android.data.AppSettings
import com.lighttranslate.android.data.GgufModelSpec
import com.lighttranslate.android.data.HistoryItem
import com.lighttranslate.android.data.MirrorSource
import com.lighttranslate.android.data.ModelPackSpec
import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.data.PackDownloadProgress
import com.lighttranslate.android.data.ThemeMode
import com.lighttranslate.android.data.TranslationEngine
import com.lighttranslate.android.data.TranslationResult
import com.lighttranslate.android.engine.HunyuanLlamaTranslator
import com.lighttranslate.android.engine.LanguageDetector
import com.lighttranslate.android.engine.OcrResult
import com.lighttranslate.android.engine.OnnxTranslator
import com.lighttranslate.android.engine.PackDownloader
import com.lighttranslate.android.engine.PaddleOcrEngine
import com.lighttranslate.android.engine.PhotoOverlayRenderer
import com.lighttranslate.android.engine.TranslatedOcrBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class PhotoTranslateState(
    val originalBitmap: Bitmap? = null,
    val translatedBitmap: Bitmap? = null,
    val ocrResult: OcrResult? = null,
    val translatedText: String = "",
    val detectedSourceLang: String = "",
    val targetLang: String = "zh",
    val statusMessage: String = "",
    val isProcessing: Boolean = false,
    val error: String? = null,
    val missingGguf: Boolean = false,
    val missingPacks: List<ModelPackSpec> = emptyList(),
)

data class TranslateUiState(
    val settings: AppSettings = AppSettings(),
    val inputText: String = "",
    val result: TranslationResult? = null,
    val streamingText: String = "",
    val isTranslating: Boolean = false,
    val installedPackIds: Set<String> = emptySet(),
    val installedGgufIds: Set<String> = emptySet(),
    val downloadProgress: PackDownloadProgress? = null,
    val downloadError: String? = null,
    val history: List<HistoryItem> = emptyList(),
    val pendingPairForPacks: Pair<String, String>? = null,
    val photoState: PhotoTranslateState = PhotoTranslateState(),
)

class TranslateViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application
    private val prefs = AppPreferences(application)
    private val modelsRoot = File(application.filesDir, "models").apply { mkdirs() }
    private val ggufRoot = File(application.filesDir, "gguf").apply { mkdirs() }
    val onnxTranslator = OnnxTranslator(modelsRoot)
    val hunyuanTranslator = HunyuanLlamaTranslator(ggufRoot)
    private val ocrEngine = PaddleOcrEngine(application)
    private val downloader = PackDownloader(modelsRoot, ggufRoot)

    private val _uiState = MutableStateFlow(
        TranslateUiState(
            settings = prefs.loadSettings(),
            installedPackIds = onnxTranslator.getInstalledPackIds(),
            installedGgufIds = hunyuanTranslator.getInstalledGgufIds(),
            history = prefs.loadHistory(),
        )
    )
    val uiState: StateFlow<TranslateUiState> = _uiState.asStateFlow()

    private var translateJob: Job? = null
    private var downloadJob: Job? = null
    private var photoJob: Job? = null

    fun onInputChanged(text: String) {
        _uiState.update { it.copy(inputText = text) }
        if (text.isBlank()) {
            stopTranslation()
            _uiState.update { it.copy(result = null, streamingText = "", isTranslating = false) }
            return
        }
        // Auto-translate on typing only in fast Opus mode (for 1.8B LLM, let user finish typing or tap Translate)
        val cfg = _uiState.value.settings
        if (cfg.autoTranslate && cfg.engine == TranslationEngine.OPUS_ONNX) {
            scheduleTranslate(debounceMs = 380L)
        }
    }

    fun translateNow() {
        scheduleTranslate(debounceMs = 0L)
    }

    fun stopTranslation() {
        hunyuanTranslator.stopGeneration()
        translateJob?.cancel()
        _uiState.update { it.copy(isTranslating = false) }
    }

    private fun scheduleTranslate(debounceMs: Long) {
        hunyuanTranslator.stopGeneration()
        translateJob?.cancel()
        val text = _uiState.value.inputText.trim()
        if (text.isEmpty()) return

        translateJob = viewModelScope.launch(Dispatchers.Default) {
            if (debounceMs > 0L) delay(debounceMs)
            _uiState.update { it.copy(isTranslating = true, streamingText = "") }
            val cfg = _uiState.value.settings
            val res = if (cfg.engine == TranslationEngine.HUNYUAN_GGUF) {
                val spec = PackCatalog.findGgufModel(cfg.selectedGgufId)
                hunyuanTranslator.translate(
                    text = text,
                    sourceLang = cfg.sourceLang,
                    targetLang = cfg.targetLang,
                    spec = spec,
                    onPartial = { partial ->
                        _uiState.update { it.copy(streamingText = partial) }
                    },
                )
            } else {
                onnxTranslator.translate(text, cfg.sourceLang, cfg.targetLang)
            }
            _uiState.update {
                it.copy(
                    result = res,
                    streamingText = "",
                    isTranslating = false,
                )
            }
            if (res.error == null && res.translatedText.isNotBlank()) {
                recordHistory(res)
            }
        }
    }

    fun setEngine(engine: TranslationEngine) {
        if (_uiState.value.settings.engine == engine) return
        stopTranslation()
        // Free RAM of inactive heavy engine
        if (engine == TranslationEngine.OPUS_ONNX) {
            viewModelScope.launch(Dispatchers.IO) { hunyuanTranslator.release() }
        } else {
            viewModelScope.launch(Dispatchers.IO) { onnxTranslator.closeAll() }
        }
        val next = _uiState.value.settings.copy(engine = engine)
        prefs.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
        if (_uiState.value.inputText.isNotBlank()) {
            translateNow()
        }
    }

    fun selectGgufModel(modelId: String) {
        val next = _uiState.value.settings.copy(
            selectedGgufId = modelId,
            engine = TranslationEngine.HUNYUAN_GGUF,
        )
        prefs.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
    }

    fun setSourceLang(code: String) {
        val next = _uiState.value.settings.copy(sourceLang = code)
        prefs.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
        if (_uiState.value.inputText.isNotBlank()) translateNow()
    }

    fun setTargetLang(code: String) {
        val next = _uiState.value.settings.copy(targetLang = code)
        prefs.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
        if (_uiState.value.inputText.isNotBlank()) translateNow()
    }

    fun swapLanguages() {
        val cfg = _uiState.value.settings
        val currentSrc = if (cfg.sourceLang == "auto") {
            _uiState.value.result?.detectedSourceLang ?: if (cfg.targetLang == "zh") "en" else "zh"
        } else {
            cfg.sourceLang
        }
        val currentDst = cfg.targetLang
        val next = cfg.copy(sourceLang = currentDst, targetLang = currentSrc)
        prefs.saveSettings(next)

        val prevTranslated = _uiState.value.result?.takeIf { it.error == null }?.translatedText
        _uiState.update {
            it.copy(
                settings = next,
                inputText = if (!prevTranslated.isNullOrBlank()) prevTranslated else it.inputText,
            )
        }
        if (_uiState.value.inputText.isNotBlank()) translateNow()
    }

    fun clearInput() {
        stopTranslation()
        _uiState.update { it.copy(inputText = "", result = null, streamingText = "", isTranslating = false) }
    }

    fun setThemeMode(mode: ThemeMode) {
        val next = _uiState.value.settings.copy(themeMode = mode)
        prefs.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
    }

    fun setMirrorSource(mirror: MirrorSource) {
        val next = _uiState.value.settings.copy(mirrorSource = mirror)
        prefs.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
    }

    fun setAutoTranslate(enabled: Boolean) {
        val next = _uiState.value.settings.copy(autoTranslate = enabled)
        prefs.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _uiState.update { it.copy(downloadProgress = null) }
    }

    fun downloadGgufModel(spec: GgufModelSpec) {
        if (_uiState.value.downloadProgress != null) return
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(downloadError = null) }
            val mirror = _uiState.value.settings.mirrorSource
            try {
                downloader.downloadGguf(spec, mirror) { prog ->
                    _uiState.update { it.copy(downloadProgress = prog) }
                }
                val nextSettings = _uiState.value.settings.copy(
                    selectedGgufId = spec.id,
                    engine = TranslationEngine.HUNYUAN_GGUF,
                )
                prefs.saveSettings(nextSettings)
                _uiState.update {
                    it.copy(
                        settings = nextSettings,
                        downloadProgress = null,
                        installedGgufIds = hunyuanTranslator.getInstalledGgufIds(),
                    )
                }
                if (_uiState.value.inputText.isNotBlank()) {
                    translateNow()
                }
            } catch (e: Exception) {
                val cancelled = e is kotlinx.coroutines.CancellationException || e.message?.contains("取消") == true
                _uiState.update {
                    it.copy(
                        downloadProgress = null,
                        downloadError = if (cancelled) null else (e.message ?: "模型下载失败，可再次点击断点续传"),
                        installedGgufIds = hunyuanTranslator.getInstalledGgufIds(),
                    )
                }
            }
        }
    }

    fun deleteGgufModel(spec: GgufModelSpec) {
        if (_uiState.value.downloadProgress != null) return
        viewModelScope.launch(Dispatchers.IO) {
            hunyuanTranslator.release()
            downloader.deleteGguf(spec)
            _uiState.update { it.copy(installedGgufIds = hunyuanTranslator.getInstalledGgufIds()) }
        }
    }

    fun downloadPacks(packs: List<ModelPackSpec>) {
        if (packs.isEmpty() || _uiState.value.downloadProgress != null) return
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(downloadError = null) }
            val mirror = _uiState.value.settings.mirrorSource
            try {
                for ((idx, spec) in packs.withIndex()) {
                    val prefix = if (packs.size > 1) "[${idx + 1}/${packs.size}] " else ""
                    downloader.downloadPack(spec, mirror) { prog ->
                        _uiState.update {
                            it.copy(
                                downloadProgress = prog.copy(
                                    detail = "$prefix${PackCatalog.languageName(spec.fromCode)}→${PackCatalog.languageName(spec.toCode)}: ${prog.detail}"
                                )
                            )
                        }
                    }
                    _uiState.update { it.copy(installedPackIds = onnxTranslator.getInstalledPackIds()) }
                }
                _uiState.update {
                    it.copy(
                        downloadProgress = null,
                        installedPackIds = onnxTranslator.getInstalledPackIds(),
                    )
                }
                if (_uiState.value.inputText.isNotBlank()) {
                    translateNow()
                }
            } catch (e: Exception) {
                val cancelled = e is kotlinx.coroutines.CancellationException || e.message?.contains("取消") == true
                _uiState.update {
                    it.copy(
                        downloadProgress = null,
                        downloadError = if (cancelled) null else (e.message ?: "下载失败，请检查网络或切换下载镜像源"),
                        installedPackIds = onnxTranslator.getInstalledPackIds(),
                    )
                }
            }
        }
    }

    fun deletePack(spec: ModelPackSpec) {
        if (_uiState.value.downloadProgress != null) return
        viewModelScope.launch(Dispatchers.IO) {
            onnxTranslator.evictPack(spec.id)
            downloader.deletePack(spec)
            _uiState.update { it.copy(installedPackIds = onnxTranslator.getInstalledPackIds()) }
        }
    }

    fun clearDownloadError() {
        _uiState.update { it.copy(downloadError = null) }
    }

    fun setPendingPairForPacks(pair: Pair<String, String>?) {
        _uiState.update { it.copy(pendingPairForPacks = pair) }
    }

    fun restoreHistoryItem(item: HistoryItem) {
        val next = _uiState.value.settings.copy(sourceLang = item.srcLang, targetLang = item.dstLang)
        prefs.saveSettings(next)
        _uiState.update {
            it.copy(
                settings = next,
                inputText = item.source,
                result = TranslationResult(
                    sourceText = item.source,
                    translatedText = item.translated,
                    detectedSourceLang = item.srcLang,
                    targetLang = item.dstLang,
                    elapsedMs = 0L,
                    engine = next.engine,
                ),
            )
        }
    }

    fun clearHistory() {
        prefs.saveHistory(emptyList())
        _uiState.update { it.copy(history = emptyList()) }
    }

    private fun recordHistory(res: TranslationResult) {
        val current = _uiState.value.history
        if (current.firstOrNull()?.source == res.sourceText &&
            current.firstOrNull()?.dstLang == res.targetLang
        ) {
            return
        }
        val item = HistoryItem(
            id = System.currentTimeMillis(),
            source = res.sourceText,
            translated = res.translatedText,
            srcLang = res.detectedSourceLang,
            dstLang = res.targetLang,
            timestamp = System.currentTimeMillis(),
        )
        val updated = (listOf(item) + current).take(100)
        prefs.saveHistory(updated)
        _uiState.update { it.copy(history = updated) }
    }

    fun translatePhotoUri(uri: Uri) {
        photoJob?.cancel()
        hunyuanTranslator.stopGeneration()
        photoJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update {
                it.copy(
                    photoState = PhotoTranslateState(
                        isProcessing = true,
                        statusMessage = "正在读取并校正照片方向…",
                        targetLang = it.settings.targetLang,
                    )
                )
            }
            val bitmap = PhotoOverlayRenderer.loadUprightBitmap(appContext, uri, maxSide = 2048)
            if (bitmap == null) {
                _uiState.update {
                    it.copy(
                        photoState = PhotoTranslateState(
                            isProcessing = false,
                            error = "无法读取该图片，请重新拍照或选择其他图片。",
                            targetLang = it.settings.targetLang,
                        )
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    photoState = it.photoState.copy(
                        originalBitmap = bitmap,
                        translatedBitmap = null,
                        statusMessage = "正在离线 OCR 识别图片文字…",
                    )
                )
            }
            runPhotoOcrAndTranslate(bitmap = bitmap, cachedOcr = null)
        }
    }

    fun retranslateCurrentPhoto() {
        val current = _uiState.value.photoState
        val bmp = current.originalBitmap ?: return
        photoJob?.cancel()
        hunyuanTranslator.stopGeneration()
        photoJob = viewModelScope.launch(Dispatchers.Default) {
            _uiState.update {
                it.copy(
                    photoState = it.photoState.copy(
                        isProcessing = true,
                        error = null,
                        missingGguf = false,
                        missingPacks = emptyList(),
                        statusMessage = "正在重新离线翻译图片…",
                    )
                )
            }
            runPhotoOcrAndTranslate(bitmap = bmp, cachedOcr = current.ocrResult)
        }
    }

    fun clearPhoto() {
        photoJob?.cancel()
        hunyuanTranslator.stopGeneration()
        _uiState.update { it.copy(photoState = PhotoTranslateState(targetLang = it.settings.targetLang)) }
    }

    private fun runPhotoOcrAndTranslate(bitmap: Bitmap, cachedOcr: OcrResult?) {
        val t0 = System.currentTimeMillis()
        try {
            val ocr = cachedOcr ?: ocrEngine.recognize(bitmap)
            if (ocr.blocks.isEmpty()) {
                _uiState.update {
                    it.copy(
                        photoState = it.photoState.copy(
                            ocrResult = ocr,
                            isProcessing = false,
                            statusMessage = "未识别到文字",
                            error = "照片中未检测到清晰文字，请靠近文字重新对焦拍摄。",
                        )
                    )
                }
                return
            }

            val cfg = _uiState.value.settings
            val detectedSrc = LanguageDetector.detect(ocr.fullText)
            val resolvedTarget = PackCatalog.smartTargetLanguage(detectedSrc, cfg.targetLang)
            val total = ocr.blocks.size

            _uiState.update {
                it.copy(
                    photoState = it.photoState.copy(
                        ocrResult = ocr,
                        detectedSourceLang = detectedSrc,
                        targetLang = resolvedTarget,
                        statusMessage = "已识别 $total 处文字（${ocr.elapsedMs}ms），正在用${cfg.engine.shortLabel}翻译…",
                    )
                )
            }

            val translatedBlocks = ArrayList<TranslatedOcrBlock>(total)
            val preservedBoxes = ArrayList<com.lighttranslate.android.engine.OcrBox>()
            val outLines = ArrayList<String>(total)
            val ggufSpec = PackCatalog.findGgufModel(cfg.selectedGgufId)

            for ((idx, blk) in ocr.blocks.withIndex()) {
                if (PaddleOcrEngine.shouldSkipTranslation(blk.text, resolvedTarget)) {
                    preservedBoxes.add(blk.box)
                    outLines.add(blk.text)
                    continue
                }
                _uiState.update {
                    it.copy(
                        photoState = it.photoState.copy(
                            statusMessage = "正在翻译第 ${idx + 1}/$total 处文字（${cfg.engine.shortLabel}）…",
                        )
                    )
                }
                val res = if (cfg.engine == TranslationEngine.HUNYUAN_GGUF) {
                    hunyuanTranslator.translate(
                        text = blk.text,
                        sourceLang = detectedSrc,
                        targetLang = resolvedTarget,
                        spec = ggufSpec,
                    )
                } else {
                    onnxTranslator.translate(
                        text = blk.text,
                        sourceLang = detectedSrc,
                        targetLang = resolvedTarget,
                    )
                }
                if (res.error != null) {
                    _uiState.update {
                        it.copy(
                            photoState = it.photoState.copy(
                                isProcessing = false,
                                statusMessage = "翻译中断",
                                error = res.error,
                                missingGguf = res.missingGguf,
                                missingPacks = res.missingPacks,
                            )
                        )
                    }
                    return
                }
                val tTxt = res.translatedText.ifBlank { blk.text }
                translatedBlocks.add(TranslatedOcrBlock(blk, tTxt))
                outLines.add(tTxt)
            }

            // Include unrecognized/low-confidence detected boxes as obstacles so translations NEVER overwrite them!
            val usedLineBoxes = ocr.blocks.flatMap { it.lineBoxes }.toSet()
            for (detBox in ocr.allDetectedBoxes) {
                if (detBox !in usedLineBoxes) preservedBoxes.add(detBox)
            }

            _uiState.update {
                it.copy(photoState = it.photoState.copy(statusMessage = "正在无缝回填渲染到原图…"))
            }
            val rendered = PhotoOverlayRenderer.renderOverlay(bitmap, translatedBlocks, preservedBoxes)
            val joined = outLines.joinToString("\n")
            val elapsed = System.currentTimeMillis() - t0
            val elapsedLabel = if (elapsed >= 1000L) String.format("%.1fs", elapsed / 1000f) else "${elapsed}ms"

            _uiState.update {
                it.copy(
                    photoState = it.photoState.copy(
                        translatedBitmap = rendered,
                        translatedText = joined,
                        detectedSourceLang = detectedSrc,
                        targetLang = resolvedTarget,
                        isProcessing = false,
                        error = null,
                        missingGguf = false,
                        missingPacks = emptyList(),
                        statusMessage = "译图完成 · ${translatedBlocks.size} 处 · ${PackCatalog.languageName(detectedSrc)} → ${PackCatalog.languageName(resolvedTarget)} · $elapsedLabel",
                    )
                )
            }
            recordHistory(
                TranslationResult(
                    sourceText = ocr.fullText,
                    translatedText = joined,
                    detectedSourceLang = detectedSrc,
                    targetLang = resolvedTarget,
                    elapsedMs = elapsed,
                    engine = cfg.engine,
                )
            )
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) return
            _uiState.update {
                it.copy(
                    photoState = it.photoState.copy(
                        isProcessing = false,
                        statusMessage = "拍照翻译失败",
                        error = "拍照翻译出错：${e.message ?: e.javaClass.simpleName}",
                    )
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        onnxTranslator.closeAll()
        hunyuanTranslator.release()
        ocrEngine.close()
    }
}
