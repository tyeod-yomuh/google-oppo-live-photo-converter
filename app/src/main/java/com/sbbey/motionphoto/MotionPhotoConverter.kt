package com.sbbey.motionphoto

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * 转换器：把封面 JPEG + 视频重封装为 OPPO Live2 或 Google Motion Photo。
 *
 * 改进：
 * 1. 保留原图 EXIF（方向 Orientation、拍摄时间、GPS、相机信息等）与 Display P3 ICC 色彩配置，
 *    不再粗暴剥离 APP1/APP2 导致 iPhone 等旋转照片方向错误或偏色。
 * 2. OPPO Live2 路径对现有 EXIF 做无损注入 `UserComment = "Oplus_8388608"`（无 EXIF 时自动补全）。
 * 3. 支持全流式文件输出 (`writeOppoLive2` / `writeGoogleMotionPhoto`)，数十 MB 视频零堆内存拷贝。
 */
object MotionPhotoConverter {

    /** 构造 OPPO Live2 封面 JPEG 头部字节（不含尾插视频）。 */
    fun buildOppoCoverJpeg(coverJpeg: ByteArray, videoLength: Long, tsUs: Long = 0L): ByteArray {
        if (videoLength <= 0L) throw IllegalArgumentException("没有检测到内嵌视频，无法转换")
        val prepared = JpegUtil.rewriteMetadata(
            jpeg = coverJpeg,
            stripExif = false,
            stripXmp = true,
            stripMpf = true,
            exifTransformer = { ExifUtil.ensureOplusUserComment(it) },
            fallbackExifIfMissing = { ExifUtil.buildExifApp1() }
        )
        val xmp = XmpUtil.buildXmpApp1(XmpUtil.buildOppoXmpPacket(videoLength, tsUs))
        val ins = JpegUtil.findInsertionPoint(prepared)
        val dummyMpf = MpfUtil.buildMpfSegment(0L)
        val finalJpegSize = prepared.size.toLong() + xmp.size + dummyMpf.size
        val mpf = MpfUtil.buildMpfSegment(finalJpegSize)
        if (mpf.size != dummyMpf.size) throw IllegalStateException("MPF 段尺寸在构建时发生偏移")

        val out = ByteArrayOutputStream(finalJpegSize.toInt())
        out.write(prepared, 0, ins)
        out.write(xmp)
        out.write(mpf)
        out.write(prepared, ins, prepared.size - ins)
        return out.toByteArray()
    }

    /** 构造 Google Motion Photo 封面 JPEG 字节（不含尾插视频）。 */
    fun buildGoogleCoverJpeg(coverJpeg: ByteArray, videoLength: Long, tsUs: Long = 0L): ByteArray {
        if (videoLength <= 0L) throw IllegalArgumentException("没有检测到内嵌视频，无法转换")
        val prepared = JpegUtil.rewriteMetadata(
            jpeg = coverJpeg,
            stripExif = false,
            stripXmp = true,
            stripMpf = true,
            exifTransformer = { ExifUtil.clearOplusUserComment(it) }
        )
        val xmp = XmpUtil.buildXmpApp1(XmpUtil.buildGoogleXmpPacket(videoLength, tsUs))
        val ins = JpegUtil.findInsertionPoint(prepared)
        val out = ByteArrayOutputStream(prepared.size + xmp.size)
        out.write(prepared, 0, ins)
        out.write(xmp)
        out.write(prepared, ins, prepared.size - ins)
        return out.toByteArray()
    }

    /** 输出 OPPO Live2（实况图片）字节流。 */
    fun toOppoLive2(coverJpeg: ByteArray, videoBytes: ByteArray, tsUs: Long = 0L): ByteArray {
        val headerJpeg = buildOppoCoverJpeg(coverJpeg, videoBytes.size.toLong(), tsUs)
        return JpegUtil.concat(headerJpeg, videoBytes)
    }

    /** 输出 Google Motion Photo（MicroVideo + Container 兼容尾插式）字节流。 */
    fun toGoogleMotionPhoto(coverJpeg: ByteArray, videoBytes: ByteArray, tsUs: Long = 0L): ByteArray {
        val headerJpeg = buildGoogleCoverJpeg(coverJpeg, videoBytes.size.toLong(), tsUs)
        return JpegUtil.concat(headerJpeg, videoBytes)
    }

    /** 流式输出 OPPO Live2 到目标文件，避免大视频二次分配 ByteArray。 */
    fun writeOppoLive2(
        coverJpeg: ByteArray,
        videoFile: File,
        videoOffset: Long = 0L,
        videoLength: Long = videoFile.length() - videoOffset,
        outFile: File,
        tsUs: Long = 0L
    ) {
        val headerJpeg = buildOppoCoverJpeg(coverJpeg, videoLength, tsUs)
        streamAssemble(headerJpeg, videoFile, videoOffset, videoLength, outFile)
    }

    /** 流式输出 Google Motion Photo 到目标文件，避免大视频二次分配 ByteArray。 */
    fun writeGoogleMotionPhoto(
        coverJpeg: ByteArray,
        videoFile: File,
        videoOffset: Long = 0L,
        videoLength: Long = videoFile.length() - videoOffset,
        outFile: File,
        tsUs: Long = 0L
    ) {
        val headerJpeg = buildGoogleCoverJpeg(coverJpeg, videoLength, tsUs)
        streamAssemble(headerJpeg, videoFile, videoOffset, videoLength, outFile)
    }

    private fun streamAssemble(
        headerJpeg: ByteArray,
        videoFile: File,
        videoOffset: Long,
        videoLength: Long,
        outFile: File
    ) {
        outFile.parentFile?.mkdirs()
        BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { out ->
            out.write(headerJpeg)
            copyFileSlice(videoFile, videoOffset, videoLength, out)
            out.flush()
        }
    }

    private fun copyFileSlice(file: File, offset: Long, length: Long, out: OutputStream) {
        if (length <= 0L) return
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            val buf = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0L) {
                val n = raf.read(buf, 0, min(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
    }
}
