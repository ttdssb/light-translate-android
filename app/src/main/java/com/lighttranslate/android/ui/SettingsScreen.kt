package com.lighttranslate.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "偏好设置",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )

        // ── Theme Mode Card ──
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cs.surface),
            border = BorderStroke(1.dp, cs.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("外观主题", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                Spacer(Modifier.height(6.dp))
                ThemeMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onThemeChange(mode) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeChange(mode) },
                        )
                        Text(mode.label, fontSize = 14.sp)
                    }
                }
            }
        }

        // ── Mirror Source Card ──
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cs.surface),
            border = BorderStroke(1.dp, cs.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("离线语言包下载源", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    "仅在下载新语言包时使用网络，翻译过程全程 100% 离线。",
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                MirrorSource.entries.forEach { mirror ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onMirrorChange(mirror) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.mirrorSource == mirror,
                            onClick = { onMirrorChange(mirror) },
                        )
                        Text(mirror.label, fontSize = 13.5.sp)
                    }
                }
            }
        }

        // ── Auto-translate Switch ──
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cs.surface),
            border = BorderStroke(1.dp, cs.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("输入时自动实时翻译", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        "关闭后仅在点击「翻译」按钮时触发，更省电。",
                        fontSize = 12.sp,
                        color = cs.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.autoTranslate,
                    onCheckedChange = onAutoTranslateChange,
                )
            }
        }

        // ── Native Text Selection Tip ──
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cs.primaryContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    "小技巧：全系统划词弹窗翻译",
                    fontWeight = FontWeight.Bold,
                    color = cs.onPrimaryContainer,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "在微信、浏览器、PDF 阅读器或笔记中长按选中外文，点击系统弹出菜单里的「轻译」（或更多 → 轻译），无需切换应用即可弹出悬浮卡片离线翻译！",
                    color = cs.onPrimaryContainer.copy(alpha = 0.88f),
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                )
            }
        }
    }
}
