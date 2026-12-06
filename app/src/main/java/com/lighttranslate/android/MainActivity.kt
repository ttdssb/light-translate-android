package com.lighttranslate.android

import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.lighttranslate.android.ui.HistoryScreen
import com.lighttranslate.android.ui.HomeScreen
import com.lighttranslate.android.ui.LightTranslateTheme
import com.lighttranslate.android.ui.PacksScreen
import com.lighttranslate.android.ui.SettingsScreen
import com.lighttranslate.android.ui.TranslateViewModel
import java.util.Locale

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private val viewModel: TranslateViewModel by viewModels()
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        tts = TextToSpeech(this, this)
        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsState()
            var selectedTab by rememberSaveable { mutableIntStateOf(0) }

            LightTranslateTheme(themeMode = state.settings.themeMode) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Outlined.Translate, contentDescription = "翻译") },
                                label = { Text("翻译") },
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Outlined.CloudDownload, contentDescription = "离线包") },
                                label = { Text("离线包") },
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Outlined.History, contentDescription = "历史") },
                                label = { Text("历史") },
                            )
                            NavigationBarItem(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                icon = { Icon(Icons.Outlined.Settings, contentDescription = "设置") },
                                label = { Text("设置") },
                            )
                        }
                    },
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding)) {
                        when (selectedTab) {
                            0 -> HomeScreen(
                                state = state,
                                onInputChange = viewModel::onInputChanged,
                                onTranslateNow = viewModel::translateNow,
                                onStopTranslate = viewModel::stopTranslation,
                                onClear = viewModel::clearInput,
                                onSelectEngine = viewModel::setEngine,
                                onSelectSource = viewModel::setSourceLang,
                                onSelectTarget = viewModel::setTargetLang,
                                onSwap = viewModel::swapLanguages,
                                onSpeak = ::speakText,
                                onJumpToPacks = { pair ->
                                    viewModel.setPendingPairForPacks(pair)
                                    selectedTab = 1
                                },
                            )
                            1 -> PacksScreen(
                                state = state,
                                onDownloadGguf = viewModel::downloadGgufModel,
                                onDeleteGguf = viewModel::deleteGgufModel,
                                onUseGguf = { id ->
                                    viewModel.selectGgufModel(id)
                                    selectedTab = 0
                                },
                                onDownloadPacks = viewModel::downloadPacks,
                                onDeletePack = viewModel::deletePack,
                                onCancelDownload = viewModel::cancelDownload,
                                onClearError = viewModel::clearDownloadError,
                                onConsumePendingPair = { viewModel.setPendingPairForPacks(null) },
                            )
                            2 -> HistoryScreen(
                                items = state.history,
                                onSelectItem = { item ->
                                    viewModel.restoreHistoryItem(item)
                                    selectedTab = 0
                                },
                                onClearHistory = viewModel::clearHistory,
                            )
                            3 -> SettingsScreen(
                                settings = state.settings,
                                onThemeChange = viewModel::setThemeMode,
                                onMirrorChange = viewModel::setMirrorSource,
                                onAutoTranslateChange = viewModel::setAutoTranslate,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                viewModel.onInputChanged(shared)
                viewModel.translateNow()
            }
        }
    }

    override fun onInit(status: Int) {
        ttsReady = (status == TextToSpeech.SUCCESS)
    }

    private fun speakText(text: String, langCode: String) {
        if (!ttsReady || text.isBlank()) return
        val locale = when (langCode) {
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "en" -> Locale.US
            "ja" -> Locale.JAPANESE
            "ko" -> Locale.KOREAN
            "fr" -> Locale.FRENCH
            "de" -> Locale.GERMAN
            "it" -> Locale.ITALIAN
            else -> Locale.forLanguageTag(langCode)
        }
        tts?.language = locale
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "lt_tts")
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
