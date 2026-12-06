package com.lighttranslate.android.ui

import android.app.Application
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
import com.lighttranslate.android.engine.OnnxTranslator
import com.lighttranslate.android.engine.PackDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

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
)

class TranslateViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = AppPreferences(application)
    private val modelsRoot = File(application.filesDir, "models").apply { mkdirs() }
    private val ggufRoot = File(application.filesDir, "gguf").apply { mkdirs() }
    val onnxTranslator = OnnxTranslator(modelsRoot)
    val hunyuanTranslator = HunyuanLlamaTranslator(ggufRoot)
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

    override fun onCleared() {
        super.onCleared()
        onnxTranslator.closeAll()
        hunyuanTranslator.release()
    }
}
