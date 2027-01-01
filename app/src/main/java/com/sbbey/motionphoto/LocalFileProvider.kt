package com.sbbey.motionphoto

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * 零依赖轻量文件共享 ContentProvider（替代 androidx.core.content.FileProvider）：
 * 仅允许只读访问应用 cacheDir 与 externalFilesDir/Pictures 下的文件，并严格校验规范路径防穿越。
 */
class LocalFileProvider : ContentProvider() {

    companion object {
        fun getUriForFile(context: Context, file: File): Uri {
            val canonical = file.canonicalFile
            val cacheRoot = context.cacheDir.canonicalFile
            val extRoot = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.canonicalFile

            val (rootName, baseRoot) = when {
                isInside(canonical, cacheRoot) -> "cache" to cacheRoot
                extRoot != null && isInside(canonical, extRoot) -> "ext" to extRoot
                else -> throw IllegalArgumentException("File outside allowed directories: $file")
            }

            val p = canonical.path
            val bp = baseRoot.path
            var rel = if (p.startsWith(bp)) p.substring(bp.length) else p
            while (rel.startsWith("/")) rel = rel.substring(1)
            val builder = Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.fileprovider")
                .appendPath(rootName)
            var start = 0
            while (start < rel.length) {
                val sep = rel.indexOf("/", start)
                val end = if (sep < 0) rel.length else sep
                if (end > start) builder.appendPath(rel.substring(start, end))
                if (sep < 0) break
                start = sep + 1
            }
            return builder.build()
        }

        private fun isInside(target: File, root: File): Boolean {
            val rootPath = root.path
            val targetPath = target.path
            return targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)
        }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolveSafeFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        val name = resolveSafeFile(uri).name.lowercase()
        return when {
            name.endsWith(".jpg") || name.endsWith(".jpeg") -> "image/jpeg"
            name.endsWith(".heic") || name.endsWith(".heif") -> "image/heic"
            name.endsWith(".png") -> "image/png"
            name.endsWith(".webp") -> "image/webp"
            name.endsWith(".mov") -> "video/quicktime"
            name.endsWith(".mp4") || name.endsWith(".m4v") -> "video/mp4"
            else -> "application/octet-stream"
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only provider")
        val file = resolveSafeFile(uri)
        if (!file.exists() || !file.isFile) {
            throw FileNotFoundException("Not found: $uri")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    private fun resolveSafeFile(uri: Uri): File {
        val ctx = context ?: throw SecurityException("No context")
        val segs = uri.pathSegments
        if (segs.size < 2) throw SecurityException("Invalid uri: $uri")
        val baseRoot = when (segs[0]) {
            "cache" -> ctx.cacheDir.canonicalFile
            "ext" -> ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.canonicalFile
            else -> null
        } ?: throw SecurityException("Unknown root: ${segs[0]}")

        var current = baseRoot
        for (i in 1 until segs.size) {
            current = File(current, segs[i])
        }
        val canonical = current.canonicalFile
        if (!isInside(canonical, baseRoot)) {
            throw SecurityException("Path traversal rejected: $uri")
        }
        return canonical
    }
}
