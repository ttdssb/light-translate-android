package com.lighttranslate.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    val brand = LocalBrandPalette.current
    val isHunyuan = state.settings.engine == TranslationEngine.HUNYUAN_GGUF
    val hasHunyuanInstalled = state.settings.selectedGgufId in state.installedGgufIds

    var swapSpinTarget by remember { mutableFloatStateOf(0f) }
    val swapRotation by animateFloatAsState(
        targetValue = swapSpinTarget,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "swapSpin",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ── Top Brand Header ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandLogoBadge(size = 36.dp, fontSizeSp = 18f)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = "轻译",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = cs.onBackground,
                    )
                    Text(
                        text = "100% 本地离线神经网络翻译",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            val ready = if (isHunyuan) hasHunyuanInstalled else state.installedPackIds.isNotEmpty()
            val badgeText = when {
                isHunyuan && hasHunyuanInstalled -> "混元 1.8B 就绪"
                isHunyuan -> "下载混元模型"
                state.installedPackIds.isNotEmpty() -> "已装 ${state.installedPackIds.size} 语言包"
                else -> "下载离线包"
            }
            StatusDotPill(
                text = badgeText,
                ready = ready,
                onClick = { onJumpToPacks(null) },
            )
        }

        // ── Sleek Segmented Engine Switcher ──
        SegmentedPillRow(
            items = TranslationEngine.entries,
            selected = state.settings.engine,
            onSelect = onSelectEngine,
            labelOf = { eng ->
                if (eng == TranslationEngine.HUNYUAN_GGUF) "混元 HY-MT1.5" else "极速离线"
            },
            subtitleOf = { eng ->
                if (eng == TranslationEngine.HUNYUAN_GGUF) "33+ 语种 · 长文自然" else "轻量省电 · 短句秒翻"
            },
            iconOf = { eng ->
                if (eng == TranslationEngine.HUNYUAN_GGUF) Icons.Outlined.AutoAwesome else Icons.Outlined.Bolt
            },
        )

        // ── Missing Model Callout (compact & refined) ──
        val needsModel = (isHunyuan && !hasHunyuanInstalled) || (!isHunyuan && state.installedPackIds.isEmpty())
        AnimatedVisibility(visible = needsModel, enter = fadeIn() + expandVertically()) {
            SoftCard(
                cornerRadius = 18.dp,
                containerColor = brand.accentSoftBg,
                borderColor = cs.primary.copy(alpha = 0.22f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TintedIconBadge(
                        icon = Icons.Outlined.Download,
                        tint = cs.primary,
                        containerColor = cs.primary.copy(alpha = 0.14f),
                        size = 38.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isHunyuan) "尚未下载混元 1.8B 模型" else "尚未安装离线语言包",
                            fontWeight = FontWeight.Bold,
                            color = brand.accentSoftText,
                            fontSize = 13.5.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (isHunyuan) "单包约 1.08 GB（支持断点续传），全语种离线直译"
                            else "按需下载轻量语种包，支持免梯国内源",
                            color = brand.accentSoftText.copy(alpha = 0.80f),
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    GradientActionButton(
                        text = "去下载",
                        onClick = { onJumpToPacks(if (isHunyuan) null else ("en" to "zh")) },
                        height = 36.dp,
                        cornerRadius = 10.dp,
                    )
                }
            }
        }

        // ── Sculptural Language Pair Bar with Spring-Spin Swap Button ──
        SoftCard(
            cornerRadius = 18.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LanguagePickerPill(
                    selectedCode = state.settings.sourceLang,
                    languages = PackCatalog.SUPPORTED_LANGUAGES,
                    onSelect = onSelectSource,
                    modifier = Modifier.weight(1f),
                )

                IconButton(
                    onClick = {
                        swapSpinTarget += 180f
                        onSwap()
                    },
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(brand.accentSoftBg),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SwapHoriz,
                        contentDescription = "互换语言",
                        tint = cs.primary,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(swapRotation),
                    )
                }

                LanguagePickerPill(
                    selectedCode = state.settings.targetLang,
                    languages = PackCatalog.TARGET_LANGUAGES,
                    onSelect = onSelectTarget,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ── Unified Dual-Zone Translation Canvas (Source on top, Translation smoothly below) ──
        SoftCard(
            cornerRadius = 24.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ── Top Zone: Source Input ──
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val srcLabel = if (state.settings.sourceLang == "auto") {
                            state.result?.let { "原文 · 已识别为${PackCatalog.languageName(it.detectedSourceLang)}" }
                                ?: "原文 · 自动检测"
                        } else {
                            "原文 · ${PackCatalog.languageName(state.settings.sourceLang)}"
                        }
                        Text(
                            text = srcLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                        )

                        if (state.inputText.isNotEmpty()) {
                            Surface(
                                onClick = onClear,
                                shape = CircleShape,
                                color = cs.surfaceVariant,
                                modifier = Modifier.size(26.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "清空",
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.inputText,
                        onValueChange = onInputChange,
                        textStyle = TextStyle(
                            fontSize = 17.5.sp,
                            lineHeight = 26.sp,
                            color = cs.onSurface,
                        ),
                        placeholder = {
                            Text(
                                text = if (isHunyuan) "输入或粘贴任意长文本，本地混元 1.8B 离线流畅翻译…"
                                else "输入或粘贴文字，实时本地离线翻译…",
                                fontSize = 16.sp,
                                lineHeight = 24.sp,
                                color = cs.onSurfaceVariant.copy(alpha = 0.55f),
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
                            .heightIn(min = 116.dp, max = 220.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${state.inputText.length} 字",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        )

                        Spacer(Modifier.width(10.dp))

                        Surface(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val pasted = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                if (!pasted.isNullOrBlank()) {
                                    onInputChange(pasted)
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = cs.surfaceVariant,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.ContentPaste,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "粘贴",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        if (state.isTranslating && isHunyuan) {
                            Surface(
                                onClick = onStopTranslate,
                                shape = RoundedCornerShape(12.dp),
                                color = cs.error.copy(alpha = 0.14f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Outlined.Stop,
                                        contentDescription = null,
                                        tint = cs.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "停止生成",
                                        color = cs.error,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp,
                                    )
                                }
                            }
                        } else {
                            GradientActionButton(
                                text = "翻译",
                                onClick = onTranslateNow,
                                enabled = state.inputText.isNotBlank() && !state.isTranslating,
                                height = 38.dp,
                                cornerRadius = 12.dp,
                            )
                        }
                    }
                }

                // ── Subtle Hairline Separator ──
                HorizontalDivider(
                    thickness = 0.8.dp,
                    color = brand.hairline,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                // ── Bottom Zone: Tinted Live Translation Output ──
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(brand.cardTinted)
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val res = state.result
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val headerText = when {
                            state.isTranslating && isHunyuan -> "混元 1.8B 离线生成中…"
                            state.isTranslating -> "本地离线翻译中…"
                            res != null -> {
                                val dir = "${PackCatalog.languageName(res.detectedSourceLang)} → ${PackCatalog.languageName(res.targetLang)}"
                                val tag = when {
                                    res.engine == TranslationEngine.HUNYUAN_GGUF -> "混元 1.8B"
                                    res.usedPivot -> "英语中转"
                                    else -> "极速离线"
                                }
                                "$dir · $tag"
                            }
                            else -> "译文 · ${PackCatalog.languageName(state.settings.targetLang)}"
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = brand.accentSoftBg,
                        ) {
                            Text(
                                text = headerText,
                                color = brand.accentSoftText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }

                        if (state.isTranslating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = cs.primary,
                            )
                        } else if (res != null && res.error == null && res.elapsedMs > 0) {
                            Text(
                                text = if (res.elapsedMs >= 1000) String.format("本地 %.1fs", res.elapsedMs / 1000f)
                                else "本地 ${res.elapsedMs}ms",
                                color = cs.onSurfaceVariant,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    when {
                        state.isTranslating && state.streamingText.isNotEmpty() -> {
                            Text(
                                text = "${state.streamingText}▍",
                                fontSize = 18.sp,
                                lineHeight = 28.sp,
                                color = cs.onSurface,
                            )
                        }
                        state.isTranslating -> {
                            Text(
                                text = if (isHunyuan) "正在加载混元 1.8B 并理解上下文（首次冷启动约需 2~4 秒）…"
                                else "正在本地神经网络推理…",
                                color = cs.onSurfaceVariant,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        res == null -> {
                            Text(
                                text = "译文将在此实时呈现。\n全系统选中文字也可直接呼出「轻译」悬浮卡片翻译。",
                                color = cs.onSurfaceVariant.copy(alpha = 0.65f),
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        res.error != null -> {
                            Text(
                                text = res.error,
                                color = cs.error,
                                fontSize = 14.sp,
                                lineHeight = 21.sp,
                            )
                            if (res.missingGguf || res.missingPacks.isNotEmpty()) {
                                FilledTonalButton(
                                    onClick = {
                                        onJumpToPacks(
                                            if (res.missingGguf) null else (res.detectedSourceLang to res.targetLang)
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (res.missingGguf) "去下载混元 1.8B 模型" else "去下载所需离线包")
                                }
                            }
                        }
                        else -> {
                            SelectionContainer {
                                Text(
                                    text = res.translatedText,
                                    fontSize = 18.5.sp,
                                    lineHeight = 28.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = cs.onSurface,
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    onClick = { onSpeak(res.translatedText, res.targetLang) },
                                    shape = RoundedCornerShape(11.dp),
                                    color = cs.surfaceVariant,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.VolumeUp,
                                            contentDescription = null,
                                            tint = cs.onSurface,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text("朗读", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }

                                Spacer(Modifier.width(8.dp))

                                Surface(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("translation", res.translatedText))
                                        Toast.makeText(context, "已复制译文", Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(11.dp),
                                    color = brand.accentSoftBg,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Outlined.ContentCopy,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = "复制译文",
                                            color = cs.primary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun LanguagePickerPill(
    selectedCode: String,
    languages: List<LanguageInfo>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = PackCatalog.languageName(selectedCode),
                fontWeight = FontWeight.Bold,
                fontSize = 14.5.sp,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(3.dp))
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(17.dp),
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
