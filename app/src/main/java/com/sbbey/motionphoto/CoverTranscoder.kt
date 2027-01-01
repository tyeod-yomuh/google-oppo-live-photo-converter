package com.sbbey.motionphoto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.os.Build
import android.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.min

/**
 * 封面转码与安全预览解码器：
 * - 若输入已是 JPEG，直接零重压缩透传（保留原始像素与全量 EXIF/ICC）。
 * - 若输入是 iPhone HEIC / PNG / WebP 等非 JPEG：
 *   1. 使用 ImageDecoder (API 28+) 自动应用 HEIF irot/imir 与 sRGB 色域映射，解决 iPhone HEIC 方向旋转与 Display P3 偏色问题。
 *   2. 对无 irot 但含 EXIF Orientation 的边缘文件自动补正旋转；API < 28 下使用 BitmapFactory + ExifInterface Matrix 旋转。
 *   3. 读取原图所有核心 EXIF 元数据（拍摄时间、GPS、机型、焦距等）并写入转码后的 JPEG，同时显式将 Orientation 设为 1（避免二次旋转）。
 */
object CoverTranscoder {

    private val PRESERVED_EXIF_TAGS = arrayOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        "OffsetTime",
        "OffsetTimeOriginal",
        "OffsetTimeDigitized",
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        "LensMake",
        "LensModel",
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        "PhotographicSensitivity",
        ExifInterface.TAG_FOCAL_LENGTH,
        "FocalLengthIn35mmFilm",
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP
    )

    data class CoverResult(
        val jpegBytes: ByteArray,
        val wasTranscoded: Boolean,
        val width: Int,
        val height: Int,
        val originalOrientation: Int
    )

    /**
     * 确保得到标准 JPEG 封面字节流。
     * @param sourceFile 原始图像文件（若为复合动态图，则仅读取 [0, coverLength) 作为封面）
     * @param coverLength 封面在文件中的字节数
     * @param workDir 临时工作目录，用于转码与 EXIF 写入
     */
    fun ensureJpegCover(sourceFile: File, coverLength: Long, workDir: File): CoverResult {
        val len = coverLength.coerceIn(0L, sourceFile.length())
        if (len <= 0L) throw IllegalStateException("封面文件为空")

        val magic = ByteArray(12)
        RandomAccessFile(sourceFile, "r").use { raf ->
            raf.readFully(magic, 0, min(12L, len).toInt())
        }

        if (magic[0] == 0xFF.toByte() && magic[1] == 0xD8.toByte()) {
            // 已经是 JPEG：直接切片读取并透传，绝不二次重压缩
            if (len > 48L * 1024 * 1024) {
                throw IllegalStateException("封面 JPEG 过大（超过 48MB）")
            }
            val jpegBytes = ByteArray(len.toInt())
            RandomAccessFile(sourceFile, "r").use { raf -> raf.readFully(jpegBytes) }
            val ori = ExifUtil.readOrientation(jpegBytes) ?: ExifInterface.ORIENTATION_NORMAL
            val dims = readJpegBounds(jpegBytes)
            return CoverResult(jpegBytes, wasTranscoded = false, dims.first, dims.second, ori)
        }

        // 非 JPEG（如 iPhone HEIC / PNG / WebP）：先抽离独立文件再转码
        val inputImageFile = if (len == sourceFile.length()) {
            sourceFile
        } else {
            File(workDir, "cover_raw.tmp").also { tmp ->
                RandomAccessFile(sourceFile, "r").use { raf ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var rem = len
                        while (rem > 0L) {
                            val r = raf.read(buf, 0, min(buf.size.toLong(), rem).toInt())
                            if (r < 0) break
                            out.write(buf, 0, r)
                            rem -= r
                        }
                    }
                }
            }
        }

        val srcExif = try { ExifInterface(inputImageFile.absolutePath) } catch (_: Throwable) { null }
        val srcOrientation = srcExif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ?: ExifInterface.ORIENTATION_NORMAL
        val isHeif = magic.size >= 12 && JpegUtil.isHeif(magic)
        val heifHasContainerTransform = if (isHeif) hasHeifTransformBox(inputImageFile) else false

        var bitmap: Bitmap? = null
        var uprightBitmap: Bitmap? = null
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                val source = ImageDecoder.createSource(inputImageFile)
                bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                    val pixels = info.size.width.toLong() * info.size.height.toLong()
                    val sample = computeSafeSampleSize(info.size.width, info.size.height, pixels)
                    if (sample > 1) decoder.setTargetSampleSize(sample)
                }
                // ImageDecoder 对 JPEG/PNG/WebP 必会应用 EXIF 旋转；对 HEIF 会应用 irot/imir。
                // 仅当 HEIF 容器中完全没有 irot/imir 且 EXIF Orientation != 1 时，才手动补齐 EXIF 矩阵旋转。
                uprightBitmap = if (isHeif && !heifHasContainerTransform && srcOrientation != ExifInterface.ORIENTATION_NORMAL) {
                    applyExifOrientation(bitmap, srcOrientation)
                } else {
                    bitmap
                }
            } else {
                // API 26-27 (Android 8.x): BitmapFactory 不自动应用 EXIF Orientation
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(inputImageFile.absolutePath, opts)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = computeSafeSampleSize(
                        opts.outWidth, opts.outHeight,
                        opts.outWidth.toLong() * opts.outHeight.toLong()
                    )
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                bitmap = BitmapFactory.decodeFile(inputImageFile.absolutePath, decodeOpts)
                    ?: throw IllegalStateException("无法解码封面（仅支持 JPEG / HEIC / PNG / WebP 等系统可解码格式）")
                uprightBitmap = applyExifOrientation(bitmap, srcOrientation)
            }

            val outW = uprightBitmap.width
            val outH = uprightBitmap.height
            val outJpegFile = File(workDir, "cover_transcoded.jpg")
            FileOutputStream(outJpegFile).use { fos ->
                if (!uprightBitmap.compress(Bitmap.CompressFormat.JPEG, 94, fos)) {
                    throw IllegalStateException("封面转 JPEG 失败")
                }
            }

            // 写入原图 EXIF 元数据（时间/GPS/机型），并显式锁定 Orientation = 1（像素已摆正）
            try {
                val dstExif = ExifInterface(outJpegFile.absolutePath)
                if (srcExif != null) {
                    for (tag in PRESERVED_EXIF_TAGS) {
                        val v = srcExif.getAttribute(tag)
                        if (!v.isNullOrEmpty()) dstExif.setAttribute(tag, v)
                    }
                }
                dstExif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                dstExif.saveAttributes()
            } catch (_: Throwable) {}

            val transcodedBytes = ByteArrayOutputStream(outJpegFile.length().toInt()).use { baos ->
                FileInputStream(outJpegFile).use { JpegUtil.copyStream(it, baos) }
                baos.toByteArray()
            }
            outJpegFile.delete()
            return CoverResult(transcodedBytes, wasTranscoded = true, outW, outH, srcOrientation)
        } finally {
            if (uprightBitmap != null && uprightBitmap !== bitmap && !uprightBitmap.isRecycled) {
                uprightBitmap.recycle()
            }
            if (bitmap != null && !bitmap.isRecycled) {
                bitmap.recycle()
            }
            if (inputImageFile !== sourceFile) {
                inputImageFile.delete()
            }
        }
    }

    /** 解码轻量缩略图用于界面展示（按采样率缩小，正确处理方向，仅占用极少内存）。 */
    fun decodePreviewBitmap(file: File, maxDim: Int = 720): Bitmap? {
        return try {
            val magic = ByteArray(12)
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 12) return null
                raf.readFully(magic)
            }
            if (Build.VERSION.SDK_INT >= 28) {
                val source = ImageDecoder.createSource(file)
                val isHeif = JpegUtil.isHeif(magic)
                val srcOri = if (isHeif && !hasHeifTransformBox(file)) {
                    try {
                        ExifInterface(file.absolutePath).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                        )
                    } catch (_: Throwable) {
                        ExifInterface.ORIENTATION_NORMAL
                    }
                } else ExifInterface.ORIENTATION_NORMAL

                val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (longest > maxDim) {
                        val scale = maxDim.toFloat() / longest
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
                if (srcOri != ExifInterface.ORIENTATION_NORMAL) {
                    val rotated = applyExifOrientation(bmp, srcOri)
                    if (rotated !== bmp) bmp.recycle()
                    rotated
                } else bmp
            } else {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                var sample = 1
                val longest = max(opts.outWidth, opts.outHeight)
                while (longest / sample > maxDim * 2) sample *= 2
                val bmp = BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: return null
                val ori = try {
                    ExifInterface(file.absolutePath).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )
                } catch (_: Throwable) {
                    ExifInterface.ORIENTATION_NORMAL
                }
                val rotated = applyExifOrientation(bmp, ori)
                if (rotated !== bmp) bmp.recycle()
                rotated
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 检查 HEIC/HEIF 容器 `ipco` 中是否存在有效旋转(`irot`)或镜像(`imir`)盒。 */
    internal fun hasHeifTransformBox(file: File): Boolean {
        return try {
            val maxProbe = min(file.length(), 256L * 1024L).toInt()
            val head = ByteArray(maxProbe)
            RandomAccessFile(file, "r").use { it.readFully(head) }
            hasHeifTransformInBytes(head)
        } catch (_: Throwable) {
            false
        }
    }

    internal fun hasHeifTransformInBytes(bytes: ByteArray): Boolean {
        val irot = JpegUtil.utf8("irot")
        val imir = JpegUtil.utf8("imir")
        // irot box: 4-byte size (9) + "irot" + 1-byte angle (lower 2 bits: 0..3)
        var pos = 0
        while (true) {
            val idx = JpegUtil.indexOf(bytes, irot, pos)
            if (idx < 0) break
            if (idx >= 4 && idx + 5 <= bytes.size) {
                val boxSize = JpegUtil.readU32BE(bytes, idx - 4)
                if (boxSize == 9L) {
                    val angle = bytes[idx + 4].toInt() and 0x03
                    if (angle != 0) return true
                }
            }
            pos = idx + 4
        }
        pos = 0
        while (true) {
            val idx = JpegUtil.indexOf(bytes, imir, pos)
            if (idx < 0) break
            if (idx >= 4 && idx + 5 <= bytes.size) {
                val boxSize = JpegUtil.readU32BE(bytes, idx - 4)
                if (boxSize == 9L) return true
            }
            pos = idx + 4
        }
        return false
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun computeSafeSampleSize(width: Int, height: Int, totalPixels: Long): Int {
        if (width <= 0 || height <= 0) return 1
        // 常规 12MP/24MP 保持 1:1 原始像素；对超高像素 (48MP+) 按可用堆内存安全采样防 OOM
        val maxFreeMem = Runtime.getRuntime().maxMemory() -
                (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
        val neededBytes = totalPixels * 4L
        var sample = 1
        while (totalPixels / (sample * sample) > 30_000_000L || (neededBytes / (sample * sample)) > maxFreeMem / 3) {
            sample *= 2
            if (sample >= 8) break
        }
        return sample
    }

    private fun readJpegBounds(jpeg: ByteArray): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
        return opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
    }
}
