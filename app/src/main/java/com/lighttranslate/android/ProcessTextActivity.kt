package com.lighttranslate.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighttranslate.android.data.AppPreferences
import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.data.TranslationEngine
import com.lighttranslate.android.data.TranslationResult
import com.lighttranslate.android.engine.HunyuanLlamaTranslator
import com.lighttranslate.android.engine.OnnxTranslator
import com.lighttranslate.android.ui.BrandLogoBadge
import com.lighttranslate.android.ui.GradientActionButton
import com.lighttranslate.android.ui.LightTranslateTheme
import com.lighttranslate.android.ui.LocalBrandPalette
import com.lighttranslate.android.ui.SoftCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Polished native Android ACTION_PROCESS_TEXT floating translation card.
 */
class ProcessTextActivity : ComponentActivity() {

    private lateinit var onnxTranslator: OnnxTranslator
    private lateinit var hunyuanTranslator: HunyuanLlamaTranslator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val selectedText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
        if (selectedText.isEmpty()) {
            finish()
            return
        }

        val prefs = AppPreferences(this)
        val initialSettings = prefs.loadSettings()
        onnxTranslator = OnnxTranslator(File(filesDir, "models"))
        hunyuanTranslator = HunyuanLlamaTranslator(File(filesDir, "gguf"))

        setContent {
            var activeEngine by remember { mutableStateOf(initialSettings.engine) }
            var result by remember { mutableStateOf<TranslationResult?>(null) }
            var streamingText by remember { mutableStateOf("") }
            var loading by remember { mutableStateOf(true) }

            LaunchedEffect(selectedText, activeEngine) {
                loading = true
                streamingText = ""
                result = null
                val res = withContext(Dispatchers.Default) {
                    if (activeEngine == TranslationEngine.HUNYUAN_GGUF) {
                        val spec = PackCatalog.findGgufModel(initialSettings.selectedGgufId)
                        hunyuanTranslator.translate(
                            text = selectedText,
                            sourceLang = "auto",
                            targetLang = initialSettings.targetLang,
                            spec = spec,
                            onPartial = { partial -> streamingText = partial },
                        )
                    } else {
                        onnxTranslator.translate(
                            text = selectedText,
                            sourceLang = "auto",
                            targetLang = initialSettings.targetLang,
                        )
                    }
                }
                result = res
                streamingText = ""
                loading = false
            }

            LightTranslateTheme(themeMode = initialSettings.themeMode) {
                val cs = MaterialTheme.colorScheme
                val brand = LocalBrandPalette.current
                val isHunyuan = activeEngine == TranslationEngine.HUNYUAN_GGUF

                SoftCard(
                    cornerRadius = 24.dp,
                    borderColor = cs.primary.copy(alpha = 0.25f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        // ── Top Brand & Direction Header ──
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BrandLogoBadge(size = 26.dp, fontSizeSp = 13f)
                                Spacer(Modifier.width(8.dp))
                                val title = result?.let {
                                    "${PackCatalog.languageName(it.detectedSourceLang)} → ${PackCatalog.languageName(it.targetLang)}"
                                } ?: "轻译 · ${activeEngine.shortLabel}"
                                Text(
                                    text = title,
                                    color = cs.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                )
                            }
                            Surface(
                                onClick = { finish() },
                                shape = CircleShape,
                                color = cs.surfaceVariant,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "关闭",
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }

                        // ── Source Text Preview ──
                        Text(
                            text = selectedText,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )

                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(thickness = 0.75.dp, color = brand.hairline, modifier = Modifier.padding(horizontal = 16.dp))

                        // ── Tinted Translation Result Body ──
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(brand.cardTinted)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (loading) {
                                if (streamingText.isNotEmpty()) {
                                    Text(
                                        text = "$streamingText▍",
                                        fontSize = 17.sp,
                                        lineHeight = 26.sp,
                                        color = cs.onSurface,
                                    )
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(vertical = 8.dp),
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = if (isHunyuan) "混元 1.8B 离线生成中…" else "本地离线翻译中…",
                                            fontSize = 14.sp,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                val res = result
                                if (res?.error != null) {
                                    Text(res.error, color = cs.error, fontSize = 14.sp, lineHeight = 20.sp)
                                } else if (res != null) {
                                    SelectionContainer {
                                        Text(
                                            text = res.translatedText,
                                            fontSize = 17.5.sp,
                                            lineHeight = 26.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.onSurface,
                                        )
                                    }
                                    Text(
                                        text = "${res.engine.shortLabel} · 本地 ${res.elapsedMs} ms",
                                        fontSize = 11.5.sp,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    onClick = {
                                        hunyuanTranslator.stopGeneration()
                                        val next = if (isHunyuan) TranslationEngine.OPUS_ONNX else TranslationEngine.HUNYUAN_GGUF
                                        activeEngine = next
                                        prefs.saveSettings(initialSettings.copy(engine = next))
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = brand.accentSoftBg,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = if (isHunyuan) Icons.Outlined.Bolt else Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (isHunyuan) "切极速" else "切混元 1.8B",
                                            color = brand.accentSoftText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        onClick = {
                                            val openIntent = Intent(this@ProcessTextActivity, MainActivity::class.java).apply {
                                                action = Intent.ACTION_SEND
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, selectedText)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            startActivity(openIntent)
                                            finish()
                                        }
                                    ) {
                                        Text("主应用", fontSize = 13.sp)
                                    }

                                    val translated = result?.takeIf { it.error == null }?.translatedText
                                    if (!translated.isNullOrBlank()) {
                                        Spacer(Modifier.width(4.dp))
                                        GradientActionButton(
                                            text = "复制",
                                            icon = Icons.Outlined.ContentCopy,
                                            onClick = {
                                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("translation", translated))
                                                Toast.makeText(this@ProcessTextActivity, "已复制译文", Toast.LENGTH_SHORT).show()
                                                finish()
                                            },
                                            height = 36.dp,
                                            cornerRadius = 10.dp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (::onnxTranslator.isInitialized) onnxTranslator.closeAll()
        if (::hunyuanTranslator.isInitialized) {
            hunyuanTranslator.stopGeneration()
            hunyuanTranslator.release()
        }
        super.onDestroy()
    }
}
