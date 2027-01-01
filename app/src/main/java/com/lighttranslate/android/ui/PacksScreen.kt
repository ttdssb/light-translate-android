package com.lighttranslate.android.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighttranslate.android.data.GgufModelSpec
import com.lighttranslate.android.data.ModelPackSpec
import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.data.TranslationEngine

@Composable
fun PacksScreen(
    state: TranslateUiState,
    onDownloadGguf: (GgufModelSpec) -> Unit,
    onDeleteGguf: (GgufModelSpec) -> Unit,
    onUseGguf: (String) -> Unit,
    onDownloadPacks: (List<ModelPackSpec>) -> Unit,
    onDeletePack: (ModelPackSpec) -> Unit,
    onCancelDownload: () -> Unit,
    onClearError: () -> Unit,
    onConsumePendingPair: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val brand = LocalBrandPalette.current
    var langA by remember { mutableStateOf("en") }
    var langB by remember { mutableStateOf("zh") }
    var bidirectional by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }

    LaunchedEffect(state.pendingPairForPacks) {
        val pending = state.pendingPairForPacks
        if (pending != null) {
            if (pending.first != "auto") langA = pending.first
            if (pending.second != "auto" && pending.second != langA) langB = pending.second
            onConsumePendingPair()
        }
    }

    val filteredPacks = remember(searchQuery, state.installedPackIds) {
        val kw = searchQuery.trim().lowercase()
        PackCatalog.ALL_PACKS.filter { spec ->
            if (kw.isEmpty()) true
            else {
                val hay = "${PackCatalog.languageName(spec.fromCode)} ${PackCatalog.languageName(spec.toCode)} ${spec.fromCode} ${spec.toCode}".lowercase()
                kw in hay
            }
        }
    }

    val isDownloading = state.downloadProgress != null

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "离线模型中心",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "所有模型自主按需下载、支持断点续传；下载完成后 100% 本地断网运行。",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }

        // ── Active Download Progress Card ──
        if (state.downloadProgress != null) {
            item {
                val prog = state.downloadProgress
                val pct = (prog.progress * 100).toInt().coerceIn(0, 100)
                SoftCard(
                    cornerRadius = 18.dp,
                    containerColor = brand.accentSoftBg,
                    borderColor = cs.primary.copy(alpha = 0.25f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = prog.detail,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = brand.accentSoftText,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "$pct%",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = cs.primary,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                            Surface(
                                onClick = onCancelDownload,
                                shape = RoundedCornerShape(8.dp),
                                color = cs.primary.copy(alpha = 0.14f),
                            ) {
                                Text(
                                    text = "暂停",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { prog.progress },
                            color = cs.primary,
                            trackColor = cs.primary.copy(alpha = 0.18f),
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    }
                }
            }
        }

        // ── Download Error Banner ──
        if (state.downloadError != null) {
            item {
                SoftCard(
                    cornerRadius = 16.dp,
                    containerColor = cs.error.copy(alpha = 0.10f),
                    borderColor = cs.error.copy(alpha = 0.24f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.downloadError,
                            color = cs.error,
                            fontSize = 12.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onClearError) {
                            Text("知道了", color = cs.error)
                        }
                    }
                }
            }
        }

        // ── Flagship Spotlight Section: Hunyuan HY-MT1.5-1.8B ──
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                TintedIconBadge(
                    icon = Icons.Outlined.AutoAwesome,
                    tint = cs.primary,
                    containerColor = brand.accentSoftBg,
                    size = 30.dp,
                    iconSize = 16.dp,
                )
                Column {
                    Text(
                        text = "旗舰离线大模型（推荐）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = cs.onBackground,
                    )
                    Text(
                        text = "单个模型覆盖 33+ 语种，长文本连贯自然",
                        fontSize = 11.5.sp,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        items(PackCatalog.GGUF_MODELS, key = { it.id }) { spec ->
            val installed = spec.id in state.installedGgufIds
            val active = installed &&
                state.settings.engine == TranslationEngine.HUNYUAN_GGUF &&
                state.settings.selectedGgufId == spec.id

            SoftCard(
                cornerRadius = 20.dp,
                borderColor = if (active) cs.primary.copy(alpha = 0.55f) else null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    brand.brandGradientStart.copy(alpha = if (active) 0.10f else 0.04f),
                                    Color.Transparent,
                                )
                            )
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = spec.displayName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.5.sp,
                                color = cs.onSurface,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = spec.subtitle,
                                fontSize = 12.5.sp,
                                color = cs.onSurfaceVariant,
                                lineHeight = 18.sp,
                            )
                        }
                        if (active) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = brand.emeraldBg,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        tint = brand.emeraldText,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "使用中",
                                        color = brand.emeraldText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val sizeTag = "约 ${spec.approxSizeMb} MB"
                        val statusTag = if (installed) "已安装 · 100% 离线" else "支持断点续传"
                        Surface(shape = RoundedCornerShape(8.dp), color = cs.surfaceVariant) {
                            Text(
                                text = sizeTag,
                                fontSize = 11.sp,
                                color = cs.onSurfaceVariant,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (installed) brand.emeraldBg else brand.accentSoftBg,
                        ) {
                            Text(
                                text = statusTag,
                                fontSize = 11.sp,
                                color = if (installed) brand.emeraldText else brand.accentSoftText,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (installed) {
                            OutlinedButton(
                                onClick = { onDeleteGguf(spec) },
                                enabled = !isDownloading,
                                shape = RoundedCornerShape(11.dp),
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("卸载", fontSize = 13.sp)
                            }
                            if (!active) {
                                Spacer(Modifier.width(8.dp))
                                GradientActionButton(
                                    text = "切换使用",
                                    onClick = { onUseGguf(spec.id) },
                                    height = 38.dp,
                                    cornerRadius = 11.dp,
                                )
                            }
                        } else {
                            GradientActionButton(
                                text = "下载安装 (~${spec.approxSizeMb} MB)",
                                icon = Icons.Outlined.Download,
                                onClick = { onDownloadGguf(spec) },
                                enabled = !isDownloading,
                                height = 40.dp,
                                cornerRadius = 12.dp,
                            )
                        }
                    }
                }
            }
        }

        // ── Lightweight Opus-MT Section ──
        item {
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TintedIconBadge(
                    icon = Icons.Outlined.Bolt,
                    tint = brand.warmAmberText,
                    containerColor = brand.warmAmberBg,
                    size = 30.dp,
                    iconSize = 16.dp,
                )
                Column {
                    Text(
                        text = "极速轻量语言包（Opus-MT）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = cs.onBackground,
                    )
                    Text(
                        text = "体积小巧、省电秒翻，支持任意双语按需配对",
                        fontSize = 11.5.sp,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        // ── Pair Planner Card ──
        item {
            val plan = PackCatalog.planRequiredPacks(langA, langB, bidirectional, state.installedPackIds)
            SoftCard(
                cornerRadius = 20.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "任意双语互译配对",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SimpleLangDropdown(
                            selectedCode = langA,
                            onSelect = { langA = it },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (bidirectional) "⇄" else "→",
                            color = cs.primary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                        )
                        SimpleLangDropdown(
                            selectedCode = langB,
                            onSelect = { langB = it },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { bidirectional = !bidirectional },
                        ) {
                            Checkbox(
                                checked = bidirectional,
                                onCheckedChange = { bidirectional = it },
                            )
                            Text("双向互译", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }

                        if (plan != null) {
                            val (_, missing) = plan
                            val totalMb = missing.sumOf { it.approxSizeMb }
                            val ready = missing.isEmpty() && langA != langB
                            if (ready) {
                                Surface(shape = RoundedCornerShape(10.dp), color = brand.emeraldBg) {
                                    Text(
                                        text = "已就绪 ✓",
                                        color = brand.emeraldText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    )
                                }
                            } else {
                                GradientActionButton(
                                    text = "下载 ${missing.size} 个 (~${totalMb}MB)",
                                    onClick = { onDownloadPacks(missing) },
                                    enabled = missing.isNotEmpty() && !isDownloading && langA != langB,
                                    height = 38.dp,
                                    cornerRadius = 11.dp,
                                )
                            }
                        }
                    }

                    val summaryText = when {
                        langA == langB -> "请选择两种不同的语言。"
                        plan == null -> "轻量化包暂不支持该方向（推荐直接下载上方混元 1.8B 单包覆盖全语种）。"
                        plan.second.isEmpty() -> "已支持「${PackCatalog.languageName(langA)} ${if (bidirectional) "⇄" else "→"} ${PackCatalog.languageName(langB)}」本地离线翻译！"
                        else -> {
                            val names = plan.second.joinToString("、") {
                                "${PackCatalog.languageName(it.fromCode)}→${PackCatalog.languageName(it.toCode)}"
                            }
                            "需按需下载：$names"
                        }
                    }
                    Text(
                        text = summaryText,
                        fontSize = 12.sp,
                        color = if (plan != null && plan.second.isEmpty() && langA != langB) brand.emeraldText else cs.onSurfaceVariant,
                    )
                }
            }
        }

        // ── Search Bar ──
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = cs.onSurfaceVariant) },
                placeholder = { Text("筛选轻量语言包（如 中文、日语、fr、de…）", fontSize = 13.5.sp) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = brand.cardElevated,
                    unfocusedContainerColor = brand.cardElevated,
                    focusedBorderColor = cs.primary,
                    unfocusedBorderColor = brand.hairline,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ── Individual Pack Cards ──
        items(filteredPacks, key = { it.id }) { spec ->
            val installed = spec.id in state.installedPackIds
            SoftCard(
                cornerRadius = 16.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${PackCatalog.languageName(spec.fromCode)} → ${PackCatalog.languageName(spec.toCode)}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.5.sp,
                            color = cs.onSurface,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (installed) "已安装 · ${spec.id} · 完全离线" else "${spec.id} · 约 ${spec.approxSizeMb} MB",
                            fontSize = 12.sp,
                            color = if (installed) brand.emeraldText else cs.onSurfaceVariant,
                        )
                    }

                    if (installed) {
                        Surface(
                            onClick = { if (!isDownloading) onDeletePack(spec) },
                            shape = RoundedCornerShape(10.dp),
                            color = cs.surfaceVariant,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("卸载", fontSize = 12.5.sp, color = cs.onSurfaceVariant, fontWeight = FontWeight.Medium)
                            }
                        }
                    } else {
                        Surface(
                            onClick = { if (!isDownloading) onDownloadPacks(listOf(spec)) },
                            shape = RoundedCornerShape(10.dp),
                            color = brand.accentSoftBg,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, tint = cs.primary, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("下载", fontSize = 12.5.sp, color = cs.primary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun SimpleLangDropdown(
    selectedCode: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(12.dp),
            color = cs.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${PackCatalog.languageName(selectedCode)} ($selectedCode)",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                )
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PackCatalog.TARGET_LANGUAGES.forEach { lang ->
                DropdownMenuItem(
                    text = { Text("${lang.nameZh} (${lang.code})") },
                    onClick = {
                        expanded = false
                        onSelect(lang.code)
                    },
                )
            }
        }
    }
}
