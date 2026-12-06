package com.lighttranslate.android.engine

import com.lighttranslate.android.data.GgufModelSpec
import com.lighttranslate.android.data.MirrorSource
import com.lighttranslate.android.data.ModelPackSpec
import com.lighttranslate.android.data.PackDownloadProgress
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class PackDownloader(
    private val modelsRoot: File,
    private val ggufRoot: File,
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun downloadPack(
        spec: ModelPackSpec,
        mirror: MirrorSource,
        onProgress: (PackDownloadProgress) -> Unit,
    ) {
        val targetDir = File(modelsRoot, spec.id)
        if (!targetDir.exists()) targetDir.mkdirs()

        val files = spec.requiredFiles
        val totalFiles = files.size

        files.forEachIndexed { index, (remotePath, localName) ->
            val dest = File(targetDir, localName)
            if (dest.exists() && dest.length() > 0L) {
                onProgress(
                    PackDownloadProgress(
                        packId = spec.id,
                        currentFile = localName,
                        progress = (index + 1f) / totalFiles,
                        detail = "已存在 $localName (${index + 1}/$totalFiles)",
                    )
                )
                return@forEachIndexed
            }

            val url = "${mirror.baseUrl}/${spec.hfRepo}/resolve/main/$remotePath"
            val partFile = File(targetDir, "$localName.part")

            downloadSingleFileResumable(
                url = url,
                partFile = partFile,
                destFile = dest,
                onChunk = { downloaded, total ->
                    val fileFrac = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0.5f
                    val overall = (index + fileFrac) / totalFiles
                    val mbStr = formatMb(downloaded, total)
                    onProgress(
                        PackDownloadProgress(
                            packId = spec.id,
                            currentFile = localName,
                            progress = overall.coerceIn(0f, 1f),
                            detail = "下载 $localName ($mbStr)",
                        )
                    )
                },
            )
        }

        onProgress(
            PackDownloadProgress(
                packId = spec.id,
                currentFile = "",
                progress = 1f,
                detail = "安装完成",
            )
        )
    }

    /**
     * Resumable download for large GGUF models (~1.08 GB): automatically resumes from .part if interrupted!
     */
    fun downloadGguf(
        spec: GgufModelSpec,
        mirror: MirrorSource,
        onProgress: (PackDownloadProgress) -> Unit,
    ) {
        if (!ggufRoot.exists()) ggufRoot.mkdirs()
        val dest = File(ggufRoot, spec.fileName)
        if (dest.exists() && dest.length() > 100L * 1024L * 1024L) {
            onProgress(PackDownloadProgress(spec.id, spec.fileName, 1f, "模型已就绪"))
            return
        }

        val partFile = File(ggufRoot, "${spec.fileName}.part")
        val url = "${mirror.baseUrl}/${spec.hfRepo}/resolve/main/${spec.fileName}"

        onProgress(
            PackDownloadProgress(
                packId = spec.id,
                currentFile = spec.fileName,
                progress = 0f,
                detail = if (partFile.exists() && partFile.length() > 0L) {
                    "正在断点续传 ${spec.displayName}…"
                } else {
                    "正在连接下载 ${spec.displayName}…"
                },
            )
        )

        downloadSingleFileResumable(
            url = url,
            partFile = partFile,
            destFile = dest,
            onChunk = { downloaded, total ->
                val frac = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                val mbStr = formatMb(downloaded, total)
                onProgress(
                    PackDownloadProgress(
                        packId = spec.id,
                        currentFile = spec.fileName,
                        progress = frac,
                        detail = "${spec.displayName} ($mbStr)",
                    )
                )
            },
        )

        onProgress(PackDownloadProgress(spec.id, spec.fileName, 1f, "混元大模型安装完成"))
    }

    private fun downloadSingleFileResumable(
        url: String,
        partFile: File,
        destFile: File,
        onChunk: (downloaded: Long, total: Long) -> Unit,
    ) {
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "LightTranslate-Android/1.1")
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                if (resp.code == 416) {
                    // Already completely downloaded
                    partFile.delete()
                }
                throw IOException("下载失败 (HTTP ${resp.code})")
            }

            val isResuming = (resp.code == 206 && existingBytes > 0L)
            val body = resp.body ?: throw IOException("响应内容为空")
            val contentLen = body.contentLength()
            val totalBytes = when {
                contentLen <= 0L -> -1L
                isResuming -> existingBytes + contentLen
                else -> contentLen
            }

            var downloaded = if (isResuming) existingBytes else 0L
            val input = body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var lastReport = 0L

            FileOutputStream(partFile, isResuming).use { out ->
                while (true) {
                    if (Thread.currentThread().isInterrupted) {
                        throw IOException("已取消下载")
                    }
                    val read = input.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    downloaded += read

                    val now = System.currentTimeMillis()
                    if (now - lastReport >= 250L) {
                        lastReport = now
                        onChunk(downloaded, totalBytes)
                    }
                }
            }
            onChunk(downloaded, totalBytes)
        }

        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
    }

    fun deletePack(spec: ModelPackSpec) {
        val dir = File(modelsRoot, spec.id)
        if (dir.exists()) dir.deleteRecursively()
    }

    fun deleteGguf(spec: GgufModelSpec) {
        File(ggufRoot, spec.fileName).delete()
        File(ggufRoot, "${spec.fileName}.part").delete()
    }

    private fun formatMb(downloaded: Long, total: Long): String =
        if (total > 0) {
            String.format("%.1f / %.1f MB", downloaded / 1048576f, total / 1048576f)
        } else {
            String.format("%.1f MB", downloaded / 1048576f)
        }
}
