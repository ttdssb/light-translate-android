package com.lighttranslate.android

import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighttranslate.android.ui.CameraTranslateScreen
import com.lighttranslate.android.ui.HistoryScreen
import com.lighttranslate.android.ui.HomeScreen
import com.lighttranslate.android.ui.LightTranslateTheme
import com.lighttranslate.android.ui.LocalBrandPalette
import com.lighttranslate.android.ui.PacksScreen
import com.lighttranslate.android.ui.SettingsScreen
import com.lighttranslate.android.ui.TranslateViewModel
import java.util.Locale

private data class NavTabItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val NAV_TABS = listOf(
    NavTabItem("翻译", Icons.Filled.Translate, Icons.Outlined.Translate),
    NavTabItem("拍照", Icons.Filled.PhotoCamera, Icons.Outlined.PhotoCamera),
    NavTabItem("模型", Icons.Filled.CloudDownload, Icons.Outlined.CloudDownload),
    NavTabItem("历史", Icons.Filled.History, Icons.Outlined.History),
    NavTabItem("设置", Icons.Filled.Settings, Icons.Outlined.Settings),
)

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
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        PolishedBottomNavBar(
                            selectedIndex = selectedTab,
                            onSelect = { selectedTab = it },
                        )
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        Crossfade(
                            targetState = selectedTab,
                            animationSpec = tween(160),
                            label = "tabFade",
                        ) { tab ->
                            when (tab) {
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
                                        selectedTab = 2
                                    },
                                )
                                1 -> CameraTranslateScreen(
                                    state = state,
                                    onPhotoSelected = viewModel::translatePhotoUri,
                                    onRetranslatePhoto = viewModel::retranslateCurrentPhoto,
                                    onSelectTarget = viewModel::setTargetLang,
                                    onSelectEngine = viewModel::setEngine,
                                    onJumpToPacks = { pair ->
                                        viewModel.setPendingPairForPacks(pair)
                                        selectedTab = 2
                                    },
                                )
                                2 -> PacksScreen(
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
                                3 -> HistoryScreen(
                                    items = state.history,
                                    onSelectItem = { item ->
                                        viewModel.restoreHistoryItem(item)
                                        selectedTab = 0
                                    },
                                    onClearHistory = viewModel::clearHistory,
                                )
                                4 -> SettingsScreen(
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

@Composable
private fun PolishedBottomNavBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val brand = LocalBrandPalette.current

    Surface(
        color = brand.cardElevated,
        shadowElevation = if (brand.isDark) 0.dp else 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 0.6.dp, color = brand.hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NAV_TABS.forEachIndexed { idx, tab ->
                    val active = idx == selectedIndex
                    val pillColor by animateColorAsState(
                        targetValue = if (active) brand.accentSoftBg else Color.Transparent,
                        animationSpec = tween(180),
                        label = "navPill",
                    )
                    val tint by animateColorAsState(
                        targetValue = if (active) cs.primary else cs.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "navTint",
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSelect(idx) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(pillColor)
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (active) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            color = tint,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
