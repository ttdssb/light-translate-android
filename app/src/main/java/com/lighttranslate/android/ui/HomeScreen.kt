package com.lighttranslate.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighttranslate.android.data.LanguageInfo
import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.data.TranslationEngine

@Composable
fun HomeScreen(
    state: TranslateUiState,
    onInputChange: (String) -> Unit,
    onTranslateNow: () -> Unit,
    onStopTranslate: () -> Unit,
    onClear: () -> Unit,
    onSelectEngine: (TranslationEngine) -> Unit,
    onSelectSource: (String) -> Unit,
    onSelectTarget: (String) -> Unit,
    onSwap: () -> Unit,
    onSpeak: (String, String) -> Unit,
    onJumpToPacks: (Pair<String, String>?) -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val isHunyuan = state.settings.engine == TranslationEngine.HUNYUAN_GGUF
    val hasHunyuanInstalled = state.settings.selectedGgufId in state.installedGgufIds

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ── Top Brand & Offline Status Header ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "译",
                        color = cs.onPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = "轻译离线版",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (isHunyuan) "混元 HY-MT1.5-1.8B · 高清长文本" else "Opus-MT ONNX · 极速轻量",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            val ready = if (isHunyuan) hasHunyuanInstalled else state.installedPackIds.isNotEmpty()
            val badgeText = when {
                isHunyuan && hasHunyuanInstalled -> "混元 1.8B 就绪"
                isHunyuan -> "下载混元模型"
                state.installedPackIds.isNotEmpty() -> "已装 ${state.installedPackIds.size} 离线包"
                else -> "去下载离线包"
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (ready) cs.secondaryContainer else cs.primaryContainer,
                modifier = Modifier.clickable { onJumpToPacks(null) },
            ) {
                Text(
                    text = badgeText,
                    color = if (ready) cs.onSecondaryContainer else cs.onPrimaryContainer,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // ── Engine Mode Switcher (极速离线 <-> 混元 1.8B) ──
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = cs.surfaceVariant,
            border = BorderStroke(1.dp, cs.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TranslationEngine.entries.forEach { engine ->
                    val selected = state.settings.engine == engine
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = if (selected) cs.primary else Color.Transparent,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectEngine(engine) },
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = if (engine == TranslationEngine.HUNYUAN_GGUF) "混元 HY-MT1.5 (1.8B)" else "极速离线 (Opus-MT)",
                                color = if (selected) cs.onPrimary else cs.onSurface,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp,
                            )
                            Text(
                                text = if (engine == TranslationEngine.HUNYUAN_GGUF) "33语种 · 长文本更自然" else "轻量省电 · 短句秒翻",
                                color = if (selected) cs.onPrimary.copy(alpha = 0.85f) else cs.onSurfaceVariant,
                                fontSize = 10.5.sp,
                            )
                        }
                    }
                }
            }
        }

        // ── Setup Callout when current engine's model isn't installed yet ──
        if (isHunyuan && !hasHunyuanInstalled) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "尚未下载混元 HY-MT1.5-1.8B 模型",
                            fontWeight = FontWeight.Bold,
                            color = cs.onPrimaryContainer,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "仅需下载 1 个模型（约 1.08 GB，支持断点续传），即可离线高质量互译 33+ 种语言。",
                            color = cs.onPrimaryContainer.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = { onJumpToPacks(null) },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("去下载")
                    }
                }
            }
        } else if (!isHunyuan && state.installedPackIds.isEmpty()) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "首次使用请先下载离线语言包",
                            fontWeight = FontWeight.Bold,
                            color = cs.onPrimaryContainer,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "可下载轻量化中英包，或切到上方「混元 1.8B」下载单包全语种高清模型。",
                            color = cs.onPrimaryContainer.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = { onJumpToPacks("en" to "zh") },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("去下载")
                    }
                }
            }
        }

        // ── Language Selector Bar ──
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = cs.surface),
            border = BorderStroke(1.dp, cs.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LanguagePickerButton(
                    selectedCode = state.settings.sourceLang,
                    languages = PackCatalog.SUPPORTED_LANGUAGES,
                    onSelect = onSelectSource,
                    modifier = Modifier.weight(1f),
                )

                IconButton(
                    onClick = onSwap,
                    modifier = Modifier
                        .padding(horizontal = 6.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(cs.primaryContainer),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SwapHoriz,
                        contentDescription = "互换语言",
                        tint = cs.primary,
                    )
                }

                LanguagePickerButton(
                    selectedCode = state.settings.targetLang,
                    languages = PackCatalog.TARGET_LANGUAGES,
                    onSelect = onSelectTarget,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ── Source Input Card ──
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cs.surface),
            border = BorderStroke(1.dp, cs.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                OutlinedTextField(
                    value = state.inputText,
                    onValueChange = onInputChange,
                    placeholder = {
                        Text(
                            if (isHunyuan) "输入或粘贴长文本，点击「翻译」由本地混元 1.8B 离线流畅翻译…"
                            else "输入或粘贴需要离线翻译的文字…",
                            color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 220.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${state.inputText.length} 字",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))

                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val pasted = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!pasted.isNullOrBlank()) {
                                onInputChange(pasted)
                            }
                        }
                    ) {
                        Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("粘贴")
                    }

                    if (state.inputText.isNotEmpty()) {
                        TextButton(onClick = onClear) {
                            Icon(Icons.Outlined.Clear, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("清空")
                        }
                    }

                    Spacer(Modifier.width(4.dp))
                    if (state.isTranslating && isHunyuan) {
                        OutlinedButton(
                            onClick = onStopTranslate,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("停止")
                        }
                    } else {
                        Button(
                            onClick = onTranslateNow,
                            enabled = state.inputText.isNotBlank() && !state.isTranslating,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("翻译")
                        }
                    }
                }
            }
        }

        // ── Translation Result Card (supports live token streaming for HY-MT1.5!) ──
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cs.surface),
            border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val res = state.result
                    val headerText = when {
                        state.isTranslating && isHunyuan -> "混元 1.8B 正在离线生成…"
                        state.isTranslating -> "正在本地离线翻译…"
                        res != null -> {
                            val dir = "${PackCatalog.languageName(res.detectedSourceLang)} → ${PackCatalog.languageName(res.targetLang)}"
                            val tag = if (res.engine == TranslationEngine.HUNYUAN_GGUF) " · 混元 1.8B"
                            else if (res.usedPivot) " · 英语中转"
                            else " · 极速离线"
                            "$dir$tag"
                        }
                        else -> "离线译文"
                    }
                    Text(
                        text = headerText,
                        color = cs.primary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    )

                    if (state.isTranslating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else if (res != null && res.error == null && res.elapsedMs > 0) {
                        Text(
                            text = if (res.elapsedMs >= 1000) String.format("本地 %.1f s", res.elapsedMs / 1000f)
                            else "本地 ${res.elapsedMs} ms",
                            color = cs.onSurfaceVariant,
                            fontSize = 11.5.sp,
                        )
                    }
                }

                val res = state.result
                when {
                    state.isTranslating && state.streamingText.isNotEmpty() -> {
                        Text(
                            text = state.streamingText,
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                            color = cs.onSurface,
                        )
                    }
                    state.isTranslating -> {
                        Text(
                            text = if (isHunyuan) "正在加载混元 1.8B 模型并理解上下文（首次加载约需 2~4 秒）…" else "正在推理译文…",
                            color = cs.onSurfaceVariant,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    res == null -> {
                        Text(
                            text = "译文将在此显示；支持顶部一键切换「极速离线」与「混元 1.8B」高清长文本翻译。",
                            color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                    }
                    res.error != null -> {
                        Text(
                            text = res.error,
                            color = cs.error,
                            fontSize = 14.sp,
                        )
                        if (res.missingGguf || res.missingPacks.isNotEmpty()) {
                            FilledTonalButton(
                                onClick = {
                                    onJumpToPacks(
                                        if (res.missingGguf) null else (res.detectedSourceLang to res.targetLang)
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (res.missingGguf) "去下载混元 1.8B 模型" else "去下载所需离线包")
                            }
                        }
                    }
                    else -> {
                        Text(
                            text = res.translatedText,
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                            color = cs.onSurface,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { onSpeak(res.translatedText, res.targetLang) }
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("朗读")
                            }
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("translation", res.translatedText))
                                    Toast.makeText(context, "已复制译文", Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = cs.primary),
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("复制译文")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguagePickerButton(
    selectedCode: String,
    languages: List<LanguageInfo>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = cs.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true },
        ) {
            Text(
                text = PackCatalog.languageName(selectedCode),
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = cs.onSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            languages.forEach { lang ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = if (lang.code == "auto") lang.nameZh else "${lang.nameZh} · ${lang.nativeName}",
                            fontWeight = if (lang.code == selectedCode) FontWeight.Bold else FontWeight.Normal,
                            color = if (lang.code == selectedCode) cs.primary else cs.onSurface,
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(lang.code)
                    },
                )
            }
        }
    }
}
