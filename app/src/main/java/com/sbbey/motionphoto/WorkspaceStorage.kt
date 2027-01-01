package com.sbbey.motionphoto

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream

/**
 * 流式工作区与相册存储管理：
 * - 导入素材直接流式写入 cacheDir/workspace/，避免把整份几十 MB 文件读入 ByteArray
 * - 输出结果写入 cacheDir/output/（仅保留当前最新一份，供分享和预览），不再在外部存储永久堆积副本
 * - 支持一键计算与清理缓存（含旧版本遗留的 externalFilesDir/Pictures/LivePhotoConvert）
 */
object WorkspaceStorage {

    private const val MAX_IMPORT_BYTES = 256L * 1024L * 1024L
    private const val STALE_MS = 24L * 60L * 60L * 1000L

    fun workspaceDir(context: Context): File =
        File(context.cacheDir, "workspace").apply { mkdirs() }

    fun outputDir(context: Context): File =
        File(context.cacheDir, "output").apply { mkdirs() }

    fun googleCacheDir(context: Context): File =
        File(context.cacheDir, "GooglePhotos").apply { mkdirs() }

    fun copyUriToFile(context: Context, uri: Uri, destFile: File): Long {
        destFile.parentFile?.mkdirs()
        val tmp = File(destFile.parentFile, "${destFile.name}.part")
        var total = 0L
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选文件")
            input.use { ins ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = ins.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > MAX_IMPORT_BYTES) {
                            throw IllegalStateException("文件超过 256MB，不支持")
                        }
                        out.write(buf, 0, r)
                    }
                    out.flush()
                }
            }
            if (total <= 0L) throw IllegalStateException("所选文件为空")
            if (destFile.exists()) destFile.delete()
            if (!tmp.renameTo(destFile)) {
                tmp.inputStream().use { ins ->
                    FileOutputStream(destFile).use { out -> JpegUtil.copyStream(ins, out) }
                }
                tmp.delete()
            }
            return total
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun deleteTree(file: File) {
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteTree(it) }
        }
        file.delete()
    }

    private fun clearDirChildren(dir: File) {
        dir.listFiles()?.forEach { deleteTree(it) }
    }

    /** 清理输出目录中的旧文件，只保留当前即将写入的目标，防止持续占用空间。 */
    fun cleanOutputDir(context: Context) {
        clearDirChildren(outputDir(context))
    }

    /** 清理 Google 相册下载缓存。 */
    fun cleanGoogleCache(context: Context) {
        clearDirChildren(googleCacheDir(context))
    }

    /** 清理旧版本残留在应用外部私有目录的冗余输出与超过 24 小时的临时缓存。 */
    fun pruneStaleFiles(context: Context) {
        val cutoff = System.currentTimeMillis() - STALE_MS
        listOf(workspaceDir(context), outputDir(context), googleCacheDir(context)).forEach { dir ->
            dir.listFiles()?.forEach { f ->
                if (f.lastModified() < cutoff) deleteTree(f)
            }
        }
        // 清理旧版本 v2.1.0 及以前遗留在 externalFilesDir/Pictures/LivePhotoConvert 的无用副本
        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let { picDir ->
            val legacyDir = File(picDir, "LivePhotoConvert")
            if (legacyDir.exists()) {
                legacyDir.listFiles()?.forEach { f ->
                    if (f.lastModified() < cutoff) deleteTree(f)
                }
            }
        }
    }

    fun calculateCacheBytes(context: Context): Long {
        var total = 0L
        fun sumDir(dir: File?) {
            dir?.listFiles()?.forEach { f ->
                if (f.isDirectory) sumDir(f) else total += f.length()
            }
        }
        sumDir(workspaceDir(context))
        sumDir(outputDir(context))
        sumDir(googleCacheDir(context))
        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let { picDir ->
            sumDir(File(picDir, "LivePhotoConvert"))
        }
        return total
    }

    fun clearAllCaches(context: Context): Long {
        val freed = calculateCacheBytes(context)
        clearDirChildren(workspaceDir(context))
        clearDirChildren(outputDir(context))
        clearDirChildren(googleCacheDir(context))
        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let { picDir ->
            deleteTree(File(picDir, "LivePhotoConvert"))
        }
        return freed
    }

    fun queryDisplayName(context: Context, uri: Uri): String? {
        try {
            context.contentResolver.query(
                uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!JpegUtil.isBlankStr(name)) return name
                }
            }
        } catch (_: Throwable) {}
        val last = uri.lastPathSegment ?: return null
        val slash = last.lastIndexOf("/")
        val tail = if (slash >= 0) last.substring(slash + 1) else last
        return if (JpegUtil.isBlankStr(tail)) null else tail
    }

    fun hasMediaVideoPermission(context: Context): Boolean {
        return when {
            Build.VERSION.SDK_INT >= 33 ->
                context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
            else ->
                context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * 通过 SQL 条件精准查询同名 .MOV 视频（避免全表扫描）。
     */
    fun findPairingMovUri(context: Context, baseName: String): Uri? {
        if (JpegUtil.isBlankStr(baseName)) return null
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
        val selection = "${MediaStore.Video.Media.DISPLAY_NAME} IN (?, ?, ?)"
        val args = arrayOf("$baseName.MOV", "$baseName.mov", "$baseName.Mov")
        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                if (c.moveToFirst()) {
                    val id = c.getString(0)
                    if (!JpegUtil.isBlankStr(id)) {
                        return Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    }
                }
            }
        } catch (_: Throwable) {}
        // 大小写变体兜底（部分厂商文件名大小写混合，如 .MoV）
        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?",
                arrayOf("$baseName.%"),
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val targetLower = "${baseName.lowercase()}.mov"
                while (c.moveToNext()) {
                    val display = c.getString(1) ?: continue
                    val id = c.getString(0) ?: continue
                    if (display.lowercase() == targetLower) {
                        return Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    }
                }
            }
        } catch (_: Throwable) {}
        return null
    }

    /**
     * 将转换结果保存到系统相册（Pictures/LivePhotos）。
     * API 29+ 走 MediaStore 分区存储；API 26-28 在有存储权限时写入公共 Pictures/LivePhotos，否则回退应用相册目录并通知媒体扫描。
     */
    fun saveToGallery(context: Context, sourceFile: File, displayName: String = sourceFile.name): Uri {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/LivePhotos")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = context.contentResolver.insert(collection, values)
                ?: throw IllegalStateException("无法创建相册条目")
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { JpegUtil.copyStream(it, out) }
                } ?: throw IllegalStateException("无法写入相册")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                return uri
            } catch (t: Throwable) {
                try { context.contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
                throw t
            }
        } else {
            val hasWrite = context.checkSelfPermission(
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            @Suppress("DEPRECATION")
            val targetDir = if (hasWrite) {
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "LivePhotos")
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "LivePhotos")
            }
            targetDir.mkdirs()
            val dst = File(targetDir, displayName)
            sourceFile.inputStream().use { ins ->
                FileOutputStream(dst).use { out -> JpegUtil.copyStream(ins, out) }
            }
            MediaScannerCompat.scan(context, dst)
            return Uri.fromFile(dst)
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        return "%.2f MB".format(kb / 1024.0)
    }
}
