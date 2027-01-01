package com.lighttranslate.android.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.lighttranslate.android.data.PackCatalog
import com.lighttranslate.android.data.TranslationEngine
import com.lighttranslate.android.engine.PhotoOverlayRenderer
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private enum class PhotoViewMode(val label: String) {
    TRANSLATED("译图"),
    ORIGINAL("原图"),
    TEXT("对照"),
}

@Composable
fun CameraTranslateScreen(
    state: TranslateUiState,
    onPhotoSelected: (Uri) -> Unit,
    onRetranslatePhoto: () -> Unit,
    onSelectTarget: (String) -> Unit,
    onSelectEngine: (TranslationEngine) -> Unit,
    onJumpToPacks: (Pair<String, String>?) -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val brand = LocalBrandPalette.current
    val photoState = state.photoState
    val isHunyuan = state.settings.engine == TranslationEngine.HUNYUAN_GGUF

    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var viewMode by remember { mutableStateOf(PhotoViewMode.TRANSLATED) }
    var targetExpanded by remember { mutableStateOf(false) }

    var zoomScale by remember(photoState.originalBitmap) { mutableFloatStateOf(1f) }
    var panOffset by remember(photoState.originalBitmap) { mutableStateOf(Offset.Zero) }
    var isPeekingOriginal by remember(photoState.originalBitmap) { mutableStateOf(false) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            viewMode = PhotoViewMode.TRANSLATED
            onPhotoSelected(uri)
        }
    }

    fun launchCameraCapture() {
        val dir = File(context.cacheDir, "camera_photos").apply { mkdirs() }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            Toast.makeText(context, "需要相机权限才能拍照翻译，也可直接从相册选图", Toast.LENGTH_SHORT).show()
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            viewMode = PhotoViewMode.TRANSLATED
            onPhotoSelected(uri)
        }
    }

    fun requestTakePhoto() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ── Top Toolbar ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "拍照译图",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = "离线 PaddleOCR · 原图无缝贴字",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    onClick = {
                        val next = if (isHunyuan) TranslationEngine.OPUS_ONNX else TranslationEngine.HUNYUAN_GGUF
                        onSelectEngine(next)
                        if (photoState.originalBitmap != null) onRetranslatePhoto()
                    },
                    shape = RoundedCornerShape(11.dp),
                    color = brand.accentSoftBg,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isHunyuan) Icons.Outlined.AutoAwesome else Icons.Outlined.Bolt,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = state.settings.engine.shortLabel,
                            color = brand.accentSoftText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Box {
                    Surface(
                        onClick = { targetExpanded = true },
                        shape = RoundedCornerShape(11.dp),
                        color = brand.cardElevated,
                        shadowElevation = if (brand.isDark) 0.dp else 1.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "译为 ${PackCatalog.languageName(state.settings.targetLang)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                            )
                            Icon(
                                Icons.Outlined.KeyboardArrowDown,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = targetExpanded,
                        onDismissRequest = { targetExpanded = false },
                    ) {
                        PackCatalog.TARGET_LANGUAGES.forEach { lang ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${lang.nameZh} · ${lang.nativeName}",
                                        fontWeight = if (lang.code == state.settings.targetLang) FontWeight.Bold else FontWeight.Normal,
                                        color = if (lang.code == state.settings.targetLang) cs.primary else cs.onSurface,
                                    )
                                },
                                onClick = {
                                    targetExpanded = false
                                    onSelectTarget(lang.code)
                                    if (photoState.originalBitmap != null) onRetranslatePhoto()
                                },
                            )
                        }
                    }
                }
            }
        }

        // ── Empty State: Flagship AR Viewfinder Hero Card ──
        if (photoState.originalBitmap == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                SoftCard(
                    cornerRadius = 28.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        brand.brandGradientStart.copy(alpha = if (brand.isDark) 0.14f else 0.08f),
                                        Color.Transparent,
                                        Color.Transparent,
                                    )
                                )
                            )
                            .padding(horizontal = 24.dp, vertical = 30.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // AR Viewfinder 4-corner reticle framing the camera lens
                        Box(
                            modifier = Modifier.size(92.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val cornerColor = cs.primary
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val stroke = 3.2.dp.toPx()
                                val len = 20.dp.toPx()
                                val pad = 4.dp.toPx()
                                val r = size.width - pad
                                val b = size.height - pad
                                // Top-Left
                                drawLine(cornerColor, Offset(pad, pad), Offset(pad + len, pad), stroke, StrokeCap.Round)
                                drawLine(cornerColor, Offset(pad, pad), Offset(pad, pad + len), stroke, StrokeCap.Round)
                                // Top-Right
                                drawLine(cornerColor, Offset(r - len, pad), Offset(r, pad), stroke, StrokeCap.Round)
                                drawLine(cornerColor, Offset(r, pad), Offset(r, pad + len), stroke, StrokeCap.Round)
                                // Bottom-Left
                                drawLine(cornerColor, Offset(pad, b), Offset(pad + len, b), stroke, StrokeCap.Round)
                                drawLine(cornerColor, Offset(pad, b - len), Offset(pad, b), stroke, StrokeCap.Round)
                                // Bottom-Right
                                drawLine(cornerColor, Offset(r - len, b), Offset(r, b), stroke, StrokeCap.Round)
                                drawLine(cornerColor, Offset(r, b - len), Offset(r, b), stroke, StrokeCap.Round)
                            }
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(CircleShape)
                                    .background(brand.brandBrush),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PhotoCamera,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }

                        Spacer(Modifier.height(20.dp))

                        Text(
                            text = "拍一拍，原图无缝译字",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = cs.onSurface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "内置离线中英 OCR 与自适应无缝背景修复，\n拍下菜单、路牌、书页或导入截图，断网也能直接看中文。",
                            fontSize = 13.sp,
                            color = cs.onSurfaceVariant,
                            lineHeight = 20.sp,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(Modifier.height(16.dp))

                        // Feature capability chips
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf("零谷歌离线", "倾斜对齐", "智能防叠字").forEach { tag ->
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = brand.accentSoftBg,
                                ) {
                                    Text(
                                        text = tag,
                                        color = brand.accentSoftText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(24.dp))

                        GradientActionButton(
                            text = "立即拍照翻译",
                            icon = Icons.Outlined.PhotoCamera,
                            onClick = ::requestTakePhoto,
                            height = 52.dp,
                            cornerRadius = 16.dp,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Spacer(Modifier.height(10.dp))

                        Surface(
                            onClick = { galleryLauncher.launch("image/*") },
                            shape = RoundedCornerShape(16.dp),
                            color = cs.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.PhotoLibrary,
                                    contentDescription = null,
                                    tint = cs.onSurface,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "从相册选择图片 / 截图",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // ── Segmented View Mode Toggle: 译图 | 原图 | 对照 ──
            SegmentedPillRow(
                items = PhotoViewMode.entries,
                selected = viewMode,
                onSelect = { viewMode = it },
                labelOf = { it.label },
                iconOf = { mode ->
                    when (mode) {
                        PhotoViewMode.TRANSLATED -> Icons.Outlined.AutoAwesome
                        PhotoViewMode.ORIGINAL -> Icons.Outlined.Image
                        PhotoViewMode.TEXT -> Icons.Outlined.Subject
                    }
                },
            )

            // ── Error / Missing Model Banner ──
            if (photoState.error != null) {
                SoftCard(
                    cornerRadius = 14.dp,
                    containerColor = cs.error.copy(alpha = 0.12f),
                    borderColor = cs.error.copy(alpha = 0.25f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(
                            text = photoState.error,
                            color = cs.error,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (photoState.missingGguf || photoState.missingPacks.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            FilledTonalButton(
                                onClick = {
                                    onJumpToPacks(
                                        if (photoState.missingGguf) null
                                        else (photoState.detectedSourceLang to photoState.targetLang)
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (photoState.missingGguf) "去下载混元 1.8B 模型" else "去下载所需离线包")
                            }
                        }
                    }
                }
            }

            // ── Main Content Stage: Immersive Dark Photo Canvas or Text Comparison ──
            if (viewMode == PhotoViewMode.TEXT) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SoftCard(cornerRadius = 18.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "识别原文",
                                color = cs.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            SelectionContainer {
                                Text(
                                    text = photoState.ocrResult?.fullText?.ifBlank { "（无识别结果）" } ?: "识别中…",
                                    fontSize = 14.5.sp,
                                    lineHeight = 22.sp,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    SoftCard(
                        cornerRadius = 18.dp,
                        containerColor = brand.cardTinted,
                        borderColor = cs.primary.copy(alpha = 0.22f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "译文 · ${PackCatalog.languageName(photoState.targetLang)}",
                                color = cs.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp,
                            )
                            Spacer(Modifier.height(8.dp))
                            SelectionContainer {
                                Text(
                                    text = photoState.translatedText.ifBlank { if (photoState.isProcessing) "翻译中…" else "（暂无译文）" },
                                    fontSize = 16.5.sp,
                                    lineHeight = 26.sp,
                                    color = cs.onSurface,
                                )
                            }
                        }
                    }
                }
            } else {
                val translatedBmp = photoState.translatedBitmap
                val bmpToShow = if (viewMode == PhotoViewMode.TRANSLATED && translatedBmp != null && !isPeekingOriginal) {
                    translatedBmp
                } else {
                    photoState.originalBitmap
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(brand.photoStageBg)
                        .pointerInput(photoState.originalBitmap, photoState.translatedBitmap, viewMode) {
                            detectTapGestures(
                                onDoubleTap = {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                },
                                onPress = {
                                    if (viewMode == PhotoViewMode.TRANSLATED && photoState.translatedBitmap != null) {
                                        isPeekingOriginal = false
                                        try {
                                            val released = withTimeoutOrNull(240L) { tryAwaitRelease() }
                                            if (released == null) {
                                                isPeekingOriginal = true
                                                tryAwaitRelease()
                                            }
                                        } finally {
                                            isPeekingOriginal = false
                                        }
                                    }
                                },
                            )
                        }
                        .pointerInput(photoState.originalBitmap) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                isPeekingOriginal = false
                                val newScale = (zoomScale * zoom).coerceIn(1f, 4f)
                                zoomScale = newScale
                                panOffset = if (newScale > 1f) panOffset + pan else Offset.Zero
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = bmpToShow.asImageBitmap(),
                        contentDescription = "拍照翻译结果",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoomScale,
                                scaleY = zoomScale,
                                translationX = panOffset.x,
                                translationY = panOffset.y,
                            ),
                    )

                    // Floating Glass Status Pill (top)
                    if (isPeekingOriginal) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Black.copy(alpha = 0.72f),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp),
                        ) {
                            Text(
                                text = "正在查看原图 · 松手恢复译图",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    } else if (photoState.isProcessing) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Black.copy(alpha = 0.72f),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                                Text(
                                    text = photoState.statusMessage,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    } else if (photoState.statusMessage.isNotEmpty() && zoomScale <= 1.01f) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.Black.copy(alpha = 0.56f),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 10.dp),
                        ) {
                            Text(
                                text = if (photoState.translatedBitmap != null) "双指缩放 · 双击还原 · 长按对比原图"
                                else photoState.statusMessage,
                                color = Color.White.copy(alpha = 0.92f),
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            // ── Sleek Bottom Action Dock ──
            SoftCard(
                cornerRadius = 18.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhotoDockButton(
                        icon = Icons.Outlined.PhotoCamera,
                        label = "重拍",
                        onClick = ::requestTakePhoto,
                        modifier = Modifier.weight(1f),
                    )
                    PhotoDockButton(
                        icon = Icons.Outlined.PhotoLibrary,
                        label = "换图",
                        onClick = { galleryLauncher.launch("image/*") },
                        modifier = Modifier.weight(1f),
                    )
                    if (photoState.translatedBitmap != null) {
                        PhotoDockButton(
                            icon = Icons.Outlined.SaveAlt,
                            label = "存图",
                            onClick = {
                                val ok = PhotoOverlayRenderer.saveBitmapToGallery(context, photoState.translatedBitmap)
                                Toast.makeText(
                                    context,
                                    if (ok) "已保存到相册 Pictures/LightTranslate" else "保存失败",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (photoState.translatedText.isNotBlank()) {
                        GradientActionButton(
                            text = "复制",
                            icon = Icons.Outlined.ContentCopy,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("photo_translation", photoState.translatedText))
                                Toast.makeText(context, "已复制全部译文", Toast.LENGTH_SHORT).show()
                            },
                            height = 42.dp,
                            cornerRadius = 12.dp,
                            modifier = Modifier.weight(1.15f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoDockButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceVariant,
        modifier = modifier.height(42.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, tint = cs.onSurface, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        }
    }
}
