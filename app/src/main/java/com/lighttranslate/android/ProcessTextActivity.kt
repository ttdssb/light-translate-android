package com.lighttranslate.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.lighttranslate.android.ui.LightTranslateTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Native Android ACTION_PROCESS_TEXT floating card!
 * Supports switching between fast Opus-MT ONNX and Hunyuan HY-MT1.5-1.8B right inside the popup.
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
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.surface),
                    border = BorderStroke(1.dp, cs.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val title = result?.let {
                                "轻译 · ${PackCatalog.languageName(it.detectedSourceLang)} → ${PackCatalog.languageName(it.targetLang)}"
                            } ?: "轻译 · ${activeEngine.shortLabel}"
                            Text(
                                text = title,
                                color = cs.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                            )
                            IconButton(
                                onClick = { finish() },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(18.dp))
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = cs.surfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = selectedText,
                                fontSize = 13.sp,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp),
                            )
                        }

                        if (loading) {
                            if (streamingText.isNotEmpty()) {
                                Text(
                                    text = streamingText,
                                    fontSize = 16.sp,
                                    lineHeight = 24.sp,
                                    color = cs.onSurface,
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = if (activeEngine == TranslationEngine.HUNYUAN_GGUF) "混元 1.8B 正在离线翻译…" else "正在本地离线翻译…",
                                        fontSize = 14.sp,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            val res = result
                            if (res?.error != null) {
                                Text(res.error, color = cs.error, fontSize = 14.sp)
                            } else if (res != null) {
                                Text(
                                    text = res.translatedText,
                                    fontSize = 16.sp,
                                    lineHeight = 24.sp,
                                    color = cs.onSurface,
                                )
                                Text(
                                    text = "${res.engine.shortLabel} · ${res.elapsedMs} ms",
                                    fontSize = 11.5.sp,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }

                        Spacer(Modifier.height(2.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    hunyuanTranslator.stopGeneration()
                                    val next = if (activeEngine == TranslationEngine.HUNYUAN_GGUF) {
                                        TranslationEngine.OPUS_ONNX
                                    } else {
                                        TranslationEngine.HUNYUAN_GGUF
                                    }
                                    activeEngine = next
                                    prefs.saveSettings(initialSettings.copy(engine = next))
                                }
                            ) {
                                Text(if (activeEngine == TranslationEngine.HUNYUAN_GGUF) "切极速" else "切混元 1.8B")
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
                                    Text("主应用")
                                }

                                val translated = result?.takeIf { it.error == null }?.translatedText
                                if (!translated.isNullOrBlank()) {
                                    Spacer(Modifier.width(4.dp))
                                    Button(
                                        onClick = {
                                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("translation", translated))
                                            Toast.makeText(this@ProcessTextActivity, "已复制译文", Toast.LENGTH_SHORT).show()
                                            finish()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("复制")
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
