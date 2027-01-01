package com.lighttranslate.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Luminous cobalt-to-iris squircle app emblem used in header & floating popup.
 */
@Composable
fun BrandLogoBadge(
    size: Dp = 36.dp,
    fontSizeSp: Float = 18f,
) {
    val brand = LocalBrandPalette.current
    Box(
        modifier = Modifier
            .size(size)
            .shadow(
                elevation = if (brand.isDark) 0.dp else 4.dp,
                shape = RoundedCornerShape(size * 0.30f),
                ambientColor = brand.brandGradientStart.copy(alpha = 0.35f),
                spotColor = brand.brandGradientEnd.copy(alpha = 0.35f),
            )
            .clip(RoundedCornerShape(size * 0.30f))
            .background(brand.brandBrush),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "译",
            color = Color.White,
            fontWeight = FontWeight.ExtraBold,
            fontSize = fontSizeSp.sp,
        )
    }
}

/**
 * Modern iOS/Linear-style tinted icon squircle for settings rows, hero sections, and empty states.
 */
@Composable
fun TintedIconBadge(
    icon: ImageVector,
    tint: Color,
    containerColor: Color,
    size: Dp = 38.dp,
    iconSize: Dp = 20.dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.30f))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Clean borderless-feel elevated surface card (soft shadow in light mode, subtle rim in dark mode).
 */
@Composable
fun SoftCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    containerColor: Color = LocalBrandPalette.current.cardElevated,
    borderColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val brand = LocalBrandPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    val effectiveBorder = borderColor?.let { BorderStroke(1.dp, it) }
        ?: if (brand.isDark) BorderStroke(0.75.dp, brand.hairline) else BorderStroke(0.5.dp, brand.hairline)
    val shadowElev = if (brand.isDark) 0.dp else 2.dp

    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = containerColor,
            border = effectiveBorder,
            shadowElevation = shadowElev,
            modifier = modifier,
            content = content,
        )
    } else {
        Surface(
            shape = shape,
            color = containerColor,
            border = effectiveBorder,
            shadowElevation = shadowElev,
            modifier = modifier,
            content = content,
        )
    }
}

/**
 * Tactile Apple/Arc-style segmented pill selector with smooth animated color transitions.
 */
@Composable
fun <T> SegmentedPillRow(
    items: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    labelOf: (T) -> String,
    subtitleOf: ((T) -> String)? = null,
    iconOf: ((T) -> ImageVector)? = null,
    modifier: Modifier = Modifier,
) {
    val brand = LocalBrandPalette.current
    val cs = MaterialTheme.colorScheme

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = brand.pillTrack,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEach { item ->
                val isSelected = item == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) brand.pillSelected else Color.Transparent,
                    animationSpec = tween(180),
                    label = "segBg",
                )
                val fg by animateColorAsState(
                    targetValue = if (isSelected) cs.primary else cs.onSurfaceVariant,
                    animationSpec = tween(180),
                    label = "segFg",
                )
                val shadowDp = if (isSelected && !brand.isDark) 2.dp else 0.dp

                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = bg,
                    shadowElevation = shadowDp,
                    border = if (isSelected && brand.isDark) BorderStroke(0.75.dp, cs.primary.copy(alpha = 0.35f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(11.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(item) },
                ) {
                    Column(
                        modifier = Modifier.padding(
                            vertical = if (subtitleOf != null) 8.dp else 9.dp,
                            horizontal = 6.dp,
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (iconOf != null) {
                                Icon(
                                    imageVector = iconOf(item),
                                    contentDescription = null,
                                    tint = fg,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                            }
                            Text(
                                text = labelOf(item),
                                color = if (isSelected) cs.onSurface else cs.onSurfaceVariant,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 13.sp,
                                maxLines = 1,
                            )
                        }
                        if (subtitleOf != null) {
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = subtitleOf(item),
                                color = if (isSelected) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.78f),
                                fontSize = 10.5.sp,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Gradient primary CTA button with crisp rounded pill feel.
 */
@Composable
fun GradientActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = 46.dp,
    cornerRadius: Dp = 14.dp,
) {
    val brand = LocalBrandPalette.current
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .height(height)
            .shadow(
                elevation = if (enabled && !brand.isDark) 4.dp else 0.dp,
                shape = shape,
                ambientColor = brand.brandGradientStart.copy(alpha = 0.30f),
                spotColor = brand.brandGradientEnd.copy(alpha = 0.30f),
            )
            .clip(shape)
            .then(
                if (enabled) Modifier.background(brand.brandBrush)
                else Modifier.background(cs.surfaceVariant)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) Color.White else cs.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = text,
                color = if (enabled) Color.White else cs.onSurfaceVariant.copy(alpha = 0.5f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.5.sp,
            )
        }
    }
}

/**
 * Small status indicator pill with a glowing dot (e.g. "混元 1.8B 就绪").
 */
@Composable
fun StatusDotPill(
    text: String,
    ready: Boolean,
    onClick: () -> Unit,
) {
    val brand = LocalBrandPalette.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (ready) brand.emeraldBg else brand.accentSoftBg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (ready) brand.emeraldDot else brand.brandGradientStart),
            )
            Text(
                text = text,
                color = if (ready) brand.emeraldText else brand.accentSoftText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
