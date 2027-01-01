package com.lighttranslate.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lighttranslate.android.data.AppSettings
import com.lighttranslate.android.data.MirrorSource
import com.lighttranslate.android.data.ThemeMode

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onThemeChange: (ThemeMode) -> Unit,
    onMirrorChange: (MirrorSource) -> Unit,
    onAutoTranslateChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val brand = LocalBrandPalette.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 2.dp)) {
            Text(
                text = "偏好设置",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                text = "轻译 Android · 纯本地离线，零谷歌服务依赖",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }

        // ── Theme Mode Card (Sleek 3-way Segmented Pill) ──
        SoftCard(
            cornerRadius = 20.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TintedIconBadge(
                        icon = Icons.Outlined.Palette,
                        tint = cs.primary,
                        containerColor = brand.accentSoftBg,
                        size = 36.dp,
                        iconSize = 18.dp,
                    )
                    Column {
                        Text("外观主题", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("支持暖瓷浅色与深曜黑模式", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    }
                }

                SegmentedPillRow(
                    items = ThemeMode.entries,
                    selected = settings.themeMode,
                    onSelect = onThemeChange,
                    labelOf = { mode ->
                        when (mode) {
                            ThemeMode.SYSTEM -> "跟随系统"
                            ThemeMode.LIGHT -> "浅色"
                            ThemeMode.DARK -> "深色"
                        }
                    },
                    iconOf = { mode ->
                        when (mode) {
                            ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
                            ThemeMode.LIGHT -> Icons.Outlined.LightMode
                            ThemeMode.DARK -> Icons.Outlined.DarkMode
                        }
                    },
                )
            }
        }

        // ── Auto-translate Switch Card ──
        SoftCard(
            cornerRadius = 20.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TintedIconBadge(
                    icon = Icons.Outlined.Bolt,
                    tint = brand.warmAmberText,
                    containerColor = brand.warmAmberBg,
                    size = 36.dp,
                    iconSize = 18.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("输入时自动实时翻译", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "仅在「极速离线」模式生效；关闭后点击翻译才触发，更省电。",
                        fontSize = 12.sp,
                        color = cs.onSurfaceVariant,
                        lineHeight = 17.sp,
                    )
                }
                Switch(
                    checked = settings.autoTranslate,
                    onCheckedChange = onAutoTranslateChange,
                )
            }
        }

        // ── Mirror Source Card (Selectable Tinted Tiles) ──
        SoftCard(
            cornerRadius = 20.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TintedIconBadge(
                        icon = Icons.Outlined.CloudDownload,
                        tint = brand.emeraldText,
                        containerColor = brand.emeraldBg,
                        size = 36.dp,
                        iconSize = 18.dp,
                    )
                    Column {
                        Text("离线模型下载镜像源", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "仅下载模型时联网，翻译与拍照全程断网运行",
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                MirrorSource.entries.forEach { mirror ->
                    val selected = settings.mirrorSource == mirror
                    Surface(
                        onClick = { onMirrorChange(mirror) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) brand.accentSoftBg else cs.surfaceVariant.copy(alpha = 0.6f),
                        border = if (selected) BorderStroke(1.dp, cs.primary.copy(alpha = 0.45f)) else null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = mirror.label,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) brand.accentSoftText else cs.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── Native Global Text Selection Tip Card ──
        SoftCard(
            cornerRadius = 20.dp,
            containerColor = brand.accentSoftBg,
            borderColor = cs.primary.copy(alpha = 0.18f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                TintedIconBadge(
                    icon = Icons.Outlined.TouchApp,
                    tint = Color.White,
                    containerColor = cs.primary,
                    size = 38.dp,
                    iconSize = 19.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "全系统划词悬浮翻译",
                            fontWeight = FontWeight.Bold,
                            color = brand.accentSoftText,
                            fontSize = 14.5.sp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "在微信、浏览器、PDF 或笔记中长按选中外文，点击系统弹出菜单中的「轻译」（或更多 → 轻译），无需切换 App 即可弹出精致悬浮卡片离线翻译。",
                        color = brand.accentSoftText.copy(alpha = 0.85f),
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}
