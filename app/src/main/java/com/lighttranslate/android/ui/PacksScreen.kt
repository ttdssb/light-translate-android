package com.lighttranslate.android.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "离线模型与语言包管理",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "所有模型均由你自主按需下载，支持断点续传；下载后 100% 本地断网运行。",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }

        // ── Active Download Progress Banner ──
        if (state.downloadProgress != null) {
            item {
                val prog = state.downloadProgress
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = prog.detail,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onCancelDownload) {
                                Text("暂停")
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { prog.progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // ── Download Error Banner ──
        if (state.downloadError != null) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = cs.error.copy(alpha = 0.12f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.downloadError,
                            color = cs.error,
                            fontSize = 12.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onClearError) {
                            Text("知道了")
                        }
                    }
                }
            }
        }

        // ── Highlight Section: Tencent Hunyuan HY-MT1.5-1.8B Dedicated Translation LLM ──
        item {
            Text(
                text = "高清长文本专用大模型（推荐 · 单包覆盖 33+ 语种）",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = cs.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        items(PackCatalog.GGUF_MODELS, key = { it.id }) { spec ->
            val installed = spec.id in state.installedGgufIds
            val active = installed &&
                state.settings.engine == TranslationEngine.HUNYUAN_GGUF &&
                state.settings.selectedGgufId == spec.id

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (active) cs.primaryContainer.copy(alpha = 0.45f) else cs.surface
                ),
                border = BorderStroke(
                    width = if (active) 1.5.dp else 1.dp,
                    color = if (active) cs.primary else cs.outline,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = spec.displayName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = spec.subtitle,
                                fontSize = 12.sp,
                                color = cs.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (installed) "已安装 · 约 ${spec.approxSizeMb} MB · 100% 离线"
                                else "约 ${spec.approxSizeMb} MB · 支持断点续传",
                                fontSize = 11.5.sp,
                                color = if (installed) cs.secondary else cs.onSurfaceVariant,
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
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("卸载")
                            }
                            Spacer(Modifier.width(8.dp))
                            if (active) {
                                FilledTonalButton(
                                    onClick = {},
                                    enabled = false,
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("当前使用中")
                                }
                            } else {
                                Button(
                                    onClick = { onUseGguf(spec.id) },
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("切换使用")
                                }
                            }
                        } else {
                            Button(
                                onClick = { onDownloadGguf(spec) },
                                enabled = !isDownloading,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("下载安装 (~${spec.approxSizeMb} MB)")
                            }
                        }
                    }
                }
            }
        }

        // ── Lightweight Opus-MT Section ──
        item {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "极速轻量语言包（Opus-MT ONNX · 省电秒翻）",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = cs.onSurface,
            )
        }

        // ── Any-two-languages Pair Planner Card ──
        item {
            val plan = PackCatalog.planRequiredPacks(langA, langB, bidirectional, state.installedPackIds)
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = cs.surface),
                border = BorderStroke(1.dp, cs.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "任意两种语言互译配对（按需下载）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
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
                            fontWeight = FontWeight.Bold,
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
                            Text("双向互译", fontSize = 13.sp)
                        }

                        if (plan != null) {
                            val (_, missing) = plan
                            val totalMb = missing.sumOf { it.approxSizeMb }
                            Button(
                                onClick = { onDownloadPacks(missing) },
                                enabled = missing.isNotEmpty() && !isDownloading && langA != langB,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(
                                    if (missing.isEmpty() && langA != langB) "已就绪 ✓"
                                    else "下载 ${missing.size} 个 (~${totalMb}MB)"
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
                        color = if (plan != null && plan.second.isEmpty() && langA != langB) cs.secondary else cs.onSurfaceVariant,
                    )
                }
            }
        }

        // ── Search Bar ──
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                placeholder = { Text("筛选轻量语言包（如 中文、日语、fr、de…）") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ── Individual Pack Rows ──
        items(filteredPacks, key = { it.id }) { spec ->
            val installed = spec.id in state.installedPackIds
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = cs.surface),
                border = BorderStroke(1.dp, cs.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${PackCatalog.languageName(spec.fromCode)} → ${PackCatalog.languageName(spec.toCode)}  (${spec.id})",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (installed) "已安装 · 可完全离线使用" else "约 ${spec.approxSizeMb} MB · 点击按需下载",
                            fontSize = 12.sp,
                            color = if (installed) cs.secondary else cs.onSurfaceVariant,
                        )
                    }

                    if (installed) {
                        OutlinedButton(
                            onClick = { onDeletePack(spec) },
                            enabled = !isDownloading,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("卸载")
                        }
                    } else {
                        Button(
                            onClick = { onDownloadPacks(listOf(spec)) },
                            enabled = !isDownloading,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("下载")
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
            shape = RoundedCornerShape(10.dp),
            color = cs.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true },
        ) {
            Text(
                text = "${PackCatalog.languageName(selectedCode)} ($selectedCode)",
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            )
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
