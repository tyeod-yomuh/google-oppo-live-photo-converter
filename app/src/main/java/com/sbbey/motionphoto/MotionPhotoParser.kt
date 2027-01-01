package com.sbbey.motionphoto

import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * 动态图片解析器：
 * - 支持内存字节数组与大文件流式解析（避免将几十 MB 视频全量读入堆内存）
 * - 支持 OPPO Live2 / Google Motion Photo (MicroVideo + GContainer + UltraHDR GainMap) /
 *   Samsung (MotionPhoto_Data SEF + SamsungCamera XMP) / 小米 (MiCamera) / 通用尾插 MP4
 * - 正确穿透 JPEG EOI 与走查 MP4 盒子树，解决 `moov` 在文件末尾导致编码检测失效与误判 HEIC 的问题
 */
class MotionPhotoParser(private val fileBytes: ByteArray) {

    enum class Format {
        OPPO,
        GOOGLE,
        SAMSUNG,
        XIAOMI,
        GENERIC_MOTION,
        PLAIN_JPEG,
        HEIC_STILL,
        OTHER_IMAGE,
        UNKNOWN
    }

    data class ParseResult(
        val format: Format,
        val coverJpeg: ByteArray,
        val videoBytes: ByteArray?,
        val videoStart: Int,
        val videoCodecHint: String?, // "H.264" / "HEVC" / null
        val presentationTimestampUs: Long = 0L,
        val exifOrientation: Int? = null
    )

    data class FileParseResult(
        val format: Format,
        val coverLength: Long,
        val videoStart: Long,
        val videoLength: Long,
        val videoCodecHint: String?,
        val presentationTimestampUs: Long,
        val exifOrientation: Int?
    )

    fun parse(): ParseResult {
        val source = ByteArraySource(fileBytes)
        val info = parseInternal(source)
        val n = fileBytes.size
        if (info.videoStart <= 0L || info.videoLength <= 0L || info.videoStart >= n) {
            return ParseResult(
                format = info.format,
                coverJpeg = fileBytes,
                videoBytes = null,
                videoStart = 0,
                videoCodecHint = null,
                presentationTimestampUs = info.presentationTimestampUs,
                exifOrientation = info.exifOrientation
            )
        }
        val vStart = info.videoStart.toInt()
        val vEnd = (info.videoStart + info.videoLength).coerceAtMost(n.toLong()).toInt()
        val cEnd = info.coverLength.coerceIn(0L, vStart.toLong()).toInt()
        return ParseResult(
            format = info.format,
            coverJpeg = fileBytes.copyOfRange(0, cEnd),
            videoBytes = fileBytes.copyOfRange(vStart, vEnd),
            videoStart = vStart,
            videoCodecHint = info.videoCodecHint,
            presentationTimestampUs = info.presentationTimestampUs,
            exifOrientation = info.exifOrientation
        )
    }

    companion object {
        private val XMP_NS_BYTES = JpegUtil.utf8(XmpUtil.XMP_NS)
        private val SAMSUNG_MARKER = JpegUtil.utf8("MotionPhoto_Data")
        private val FTYP_BYTES = JpegUtil.utf8("ftyp")
        private fun isValidFollowingBox(t: String): Boolean =
            t == "moov" || t == "mdat" || t == "free" || t == "wide" ||
                t == "skip" || t == "uuid" || t == "meta" || t == "pnot"

        fun parseFile(file: File): FileParseResult {
            RandomAccessFile(file, "r").use { raf ->
                return parseInternal(RafSource(raf))
            }
        }

        private interface RandomByteSource {
            val length: Long
            fun readAt(pos: Long, len: Int): ByteArray
            fun readFully(pos: Long, buf: ByteArray, off: Int, len: Int): Int
        }

        private class ByteArraySource(private val data: ByteArray) : RandomByteSource {
            override val length: Long get() = data.size.toLong()
            override fun readAt(pos: Long, len: Int): ByteArray {
                val p = pos.coerceIn(0L, length).toInt()
                val actual = min(len, data.size - p).coerceAtLeast(0)
                return data.copyOfRange(p, p + actual)
            }

            override fun readFully(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
                val p = pos.coerceIn(0L, length).toInt()
                val actual = min(len, data.size - p).coerceAtLeast(0)
                System.arraycopy(data, p, buf, off, actual)
                return actual
            }
        }

        private class RafSource(private val raf: RandomAccessFile) : RandomByteSource {
            override val length: Long = raf.length()
            override fun readAt(pos: Long, len: Int): ByteArray {
                val p = pos.coerceIn(0L, length)
                val actual = min(len.toLong(), length - p).toInt().coerceAtLeast(0)
                val out = ByteArray(actual)
                if (actual > 0) {
                    raf.seek(p)
                    raf.readFully(out)
                }
                return out
            }

            override fun readFully(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
                val p = pos.coerceIn(0L, length)
                val actual = min(len.toLong(), length - p).toInt().coerceAtLeast(0)
                if (actual > 0) {
                    raf.seek(p)
                    raf.readFully(buf, off, actual)
                }
                return actual
            }
        }

        private fun parseInternal(src: RandomByteSource): FileParseResult {
            val totalLen = src.length
            if (totalLen < 4L) {
                return FileParseResult(Format.UNKNOWN, totalLen, 0L, 0L, null, 0L, null)
            }

            val headProbe = src.readAt(0L, min(512 * 1024L, totalLen).toInt())
            val isJpeg = JpegUtil.isJpeg(headProbe)

            if (!isJpeg) {
                val fmt = when {
                    JpegUtil.isHeif(headProbe) -> Format.HEIC_STILL
                    isPngOrWebp(headProbe) -> Format.OTHER_IMAGE
                    else -> Format.UNKNOWN
                }
                return FileParseResult(fmt, totalLen, 0L, 0L, null, 0L, null)
            }

            // 如果 JPEG 头部大于 512KB（例如超大 APP 段），再按流式头读取完整 APP 段区域
            val headerBytes = if (JpegUtil.scanAppSegments(headProbe).isEmpty() && headProbe.size >= 512 * 1024) {
                headProbe
            } else {
                ByteArrayInputStream(headProbe).use { JpegUtil.readJpegHeaderBytes(it, headProbe.size) }
            }
            val appSegs = JpegUtil.scanAppSegments(headerBytes)
            var exifSegBody: ByteArray? = null
            val xmpStrings = ArrayList<String>(2)
            val app2Bodies = ArrayList<ByteArray>(2)
            for (seg in appSegs) {
                when (seg.first) {
                    0xE1 -> {
                        val body = seg.second
                        if (exifSegBody == null && JpegUtil.startsWith(body, JpegUtil.utf8("Exif\u0000\u0000"))) {
                            exifSegBody = body
                        } else if (JpegUtil.startsWith(body, XMP_NS_BYTES)) {
                            xmpStrings.add(String(body, XMP_NS_BYTES.size, body.size - XMP_NS_BYTES.size, Charsets.UTF_8))
                        }
                    }
                    0xE2 -> app2Bodies.add(seg.second)
                }
            }
            val orientation = exifSegBody?.let {
                ExifUtil.readOrientationFromExifSegment(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 0) + it)
            }

            var motionXmp: String? = null
            for (s in xmpStrings) {
                if (s.contains("MotionPhoto") || s.contains("MicroVideo") ||
                    s.contains("OpCamera:") || s.contains("SamsungCamera:") || s.contains("MiCamera:")
                ) {
                    motionXmp = s
                    break
                }
            }
            if (motionXmp == null && xmpStrings.isNotEmpty()) motionXmp = xmpStrings[0]

            val mpfEntries = MpfUtil.parseMpfSegments(app2Bodies)

            val isOppo = motionXmp?.let {
                XmpUtil.attr(it, "OpCamera:OLivePhotoVersion") != null ||
                        XmpUtil.attr(it, "OpCamera:MotionPhotoOwner") != null
            } == true
            val isXiaomi = motionXmp?.contains("MiCamera:") == true
            val isSamsungXmp = motionXmp?.let {
                XmpUtil.attr(it, "SamsungCamera:MotionPhoto") == "1" ||
                        XmpUtil.attr(it, "SamsungCamera:MotionPhotoOffset") != null
            } == true
            val isGoogle = motionXmp?.let {
                XmpUtil.attr(it, "GCamera:MicroVideo") == "1" ||
                        (XmpUtil.attr(it, "GCamera:MotionPhoto") == "1" &&
                                (XmpUtil.attr(it, "GCamera:MicroVideoOffset") != null ||
                                        XmpUtil.findMotionPhotoTailSpan(it) != null))
            } == true

            val tsUs = motionXmp?.let { extractTimestampUs(it) } ?: 0L

            var videoStart = -1L
            var videoLen = 0L
            var foundSamsungTrailer = false

            // 1) GCamera:MicroVideoOffset
            if (motionXmp != null) {
                JpegUtil.parseLongOrNull(XmpUtil.attr(motionXmp, "GCamera:MicroVideoOffset"))?.let { off ->
                    val candidate = totalLen - off
                    if (off > 8L && candidate > 0L && isValidMp4Start(src, candidate, totalLen)) {
                        videoStart = candidate
                        videoLen = off
                    }
                }
            }

            // 2) SamsungCamera:MotionPhotoOffset
            if (videoStart < 0L && motionXmp != null) {
                JpegUtil.parseLongOrNull(XmpUtil.attr(motionXmp, "SamsungCamera:MotionPhotoOffset"))?.let { off ->
                    val candidate = totalLen - off
                    if (off > 8L && candidate > 0L && isValidMp4Start(src, candidate, totalLen)) {
                        videoStart = candidate
                        videoLen = off
                    }
                }
            }

            // 3) Container:Directory（支持 GainMap 与 Padding 偏移）
            if (videoStart < 0L && motionXmp != null) {
                XmpUtil.findMotionPhotoTailSpan(motionXmp)?.let { (offsetFromEnd, itemLen) ->
                    val candidate = totalLen - offsetFromEnd
                    if (candidate > 0L && itemLen > 8L && isValidMp4Start(src, candidate, totalLen)) {
                        videoStart = candidate
                        videoLen = itemLen.coerceAtMost(totalLen - candidate)
                    }
                }
            }

            // 4) OpCamera:VideoLength
            if (videoStart < 0L && motionXmp != null) {
                JpegUtil.parseLongOrNull(XmpUtil.attr(motionXmp, "OpCamera:VideoLength"))?.let { len ->
                    val candidate = totalLen - len
                    if (len > 8L && candidate > 0L && isValidMp4Start(src, candidate, totalLen)) {
                        videoStart = candidate
                        videoLen = len
                    }
                }
            }

            // 5) MPF APP2 条目
            if (videoStart < 0L && mpfEntries.size >= 2) {
                var videoEntry = mpfEntries[1]
                for (k in 1 until mpfEntries.size) {
                    if ((mpfEntries[k].attribute and 0x00020000L) != 0L) {
                        videoEntry = mpfEntries[k]
                        break
                    }
                }
                if (videoEntry.offset >= 1L && videoEntry.offset < totalLen && videoEntry.size > 8L &&
                    isValidMp4Start(src, videoEntry.offset, totalLen)
                ) {
                    videoStart = videoEntry.offset
                    videoLen = videoEntry.size.coerceAtMost(totalLen - videoEntry.offset)
                }
            }

            // 先定位主 JPEG EOI，用于限制三星 SEF 与 ftyp 扫描，避免误扫 EXIF/正文中的巧合字节
            val eoiEnd = if (videoStart < 0L) findJpegEndStream(src, totalLen) else videoStart

            // 6) 三星 SEF 标记 "MotionPhoto_Data"
            if (videoStart < 0L) {
                val markerIdx = scanPattern(src, SAMSUNG_MARKER, eoiEnd.coerceAtLeast(2L), totalLen)
                if (markerIdx >= 0L) {
                    val candidate = markerIdx + SAMSUNG_MARKER.size
                    if (candidate < totalLen - 8L && isValidMp4Start(src, candidate, totalLen)) {
                        foundSamsungTrailer = true
                        videoStart = candidate
                        videoLen = computeMp4Extent(src, candidate, totalLen)
                    }
                }
            }

            // 7) 兜底：在 JPEG EOI 之后扫描合法的 MP4 ftyp 盒子
            if (videoStart < 0L) {
                val scanFrom = (eoiEnd - 4L).coerceAtLeast(2L)
                var pos = scanFrom
                while (pos < totalLen - 12L) {
                    val idx = scanPattern(src, FTYP_BYTES, pos, totalLen)
                    if (idx < 0L) break
                    val boxStart = idx - 4L
                    if (boxStart >= 2L && isValidMp4Start(src, boxStart, totalLen)) {
                        videoStart = boxStart
                        videoLen = computeMp4Extent(src, boxStart, totalLen)
                        break
                    }
                    pos = idx + 4L
                }
            }

            val format = when {
                isOppo -> Format.OPPO
                isSamsungXmp || foundSamsungTrailer -> Format.SAMSUNG
                isXiaomi -> Format.XIAOMI
                isGoogle -> Format.GOOGLE
                videoStart > 0L -> Format.GENERIC_MOTION
                else -> Format.PLAIN_JPEG
            }

            if (videoStart <= 0L || videoLen <= 8L || videoStart >= totalLen) {
                return FileParseResult(format, totalLen, 0L, 0L, null, tsUs, orientation)
            }

            val coverLen = if (eoiEnd in 2L..videoStart) eoiEnd else videoStart
            val codecHint = detectCodecHint(src, videoStart, videoLen)
            return FileParseResult(format, coverLen, videoStart, videoLen, codecHint, tsUs, orientation)
        }

        private fun extractTimestampUs(xmp: String): Long {
            val candidates = arrayOf(
                "GCamera:MotionPhotoPresentationTimestampUs",
                "GCamera:MicroVideoPresentationTimestampUs",
                "OpCamera:MotionPhotoPrimaryPresentationTimestampUs"
            )
            for (k in candidates) {
                val v = JpegUtil.parseLongOrNull(XmpUtil.attr(xmp, k))
                if (v != null && v >= 0L) return v
            }
            return 0L
        }

        private fun isPngOrWebp(head: ByteArray): Boolean {
            if (head.size >= 8 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() &&
                head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte()
            ) return true
            if (head.size >= 12 && head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
                head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte() &&
                head[8] == 'W'.code.toByte() && head[9] == 'E'.code.toByte() &&
                head[10] == 'B'.code.toByte() && head[11] == 'P'.code.toByte()
            ) return true
            return false
        }

        private fun isValidMp4Start(src: RandomByteSource, pos: Long, totalLen: Long): Boolean {
            if (pos < 2L || pos + 16L > totalLen) return false
            val head = src.readAt(pos, 12)
            if (head.size < 12) return false
            val boxSize = JpegUtil.readU32BE(head, 0)
            val boxType = String(head, 4, 4, Charsets.US_ASCII)
            if (boxType == "ftyp") {
                if (boxSize < 12L || boxSize > 1024L || pos + boxSize > totalLen) return false
                for (i in 8..11) {
                    val c = head[i].toInt() and 0xFF
                    if (c !in 0x20..0x7E) return false
                }
                // 若后方紧跟第二个盒子，核验其是否为合法 MP4 顶级盒子，彻底消除误匹配
                if (pos + boxSize + 8L <= totalLen) {
                    val nextHead = src.readAt(pos + boxSize, 8)
                    if (nextHead.size == 8) {
                        val nextType = String(nextHead, 4, 4, Charsets.US_ASCII)
                        if (!isValidFollowingBox(nextType)) return false
                    }
                }
                return true
            }
            val isSkipBox = boxType == "wide" || boxType == "free" || boxType == "skip"
            if (isSkipBox && boxSize in 8L..1024L && pos + boxSize + 8L <= totalLen) {
                val nextHead = src.readAt(pos + boxSize, 8)
                if (nextHead.size == 8) {
                    val nextType = String(nextHead, 4, 4, Charsets.US_ASCII)
                    return isValidFollowingBox(nextType) || nextType == "ftyp"
                }
            }
            return false
        }

        /** 沿 MP4 顶级盒子链累加长度，获得精确的 MP4 字节范围（防止末尾尾部垃圾污染）。 */
        private fun computeMp4Extent(src: RandomByteSource, start: Long, totalLen: Long): Long {
            var pos = start
            var boxCount = 0
            while (pos + 8L <= totalLen && boxCount < 256) {
                val hdr = src.readAt(pos, 16)
                if (hdr.size < 8) break
                val size32 = JpegUtil.readU32BE(hdr, 0)
                val type = String(hdr, 4, 4, Charsets.US_ASCII)
                val isKnown = type == "ftyp" || isValidFollowingBox(type)
                if (!isKnown) break
                val actualSize = when {
                    size32 == 0L -> totalLen - pos
                    size32 == 1L && hdr.size >= 16 -> {
                        val hi = JpegUtil.readU32BE(hdr, 8)
                        val lo = JpegUtil.readU32BE(hdr, 12)
                        (hi shl 32) or lo
                    }
                    else -> size32
                }
                if (actualSize < 8L || pos + actualSize > totalLen) break
                pos += actualSize
                boxCount++
            }
            val extent = pos - start
            return if (extent >= 16L) extent else (totalLen - start)
        }

        /** 通过遍历顶级盒子跳转至 moov 盒子并检查视频采样入口 fourcc（零大内存分配，兼容 moov 在文件尾）。 */
        private fun detectCodecHint(src: RandomByteSource, videoStart: Long, videoLen: Long): String? {
            val end = (videoStart + videoLen).coerceAtMost(src.length)
            var pos = videoStart
            var count = 0
            while (pos + 8L <= end && count < 256) {
                val hdr = src.readAt(pos, 16)
                if (hdr.size < 8) break
                val size32 = JpegUtil.readU32BE(hdr, 0)
                val type = String(hdr, 4, 4, Charsets.US_ASCII)
                val boxSize = when {
                    size32 == 0L -> end - pos
                    size32 == 1L && hdr.size >= 16 -> {
                        val hi = JpegUtil.readU32BE(hdr, 8)
                        val lo = JpegUtil.readU32BE(hdr, 12)
                        (hi shl 32) or lo
                    }
                    else -> size32
                }
                if (boxSize < 8L) break
                if (type == "moov") {
                    val readLen = boxSize.coerceAtMost(end - pos).coerceAtMost(4L * 1024 * 1024).toInt()
                    val moovBytes = src.readAt(pos, readLen)
                    val s = String(moovBytes, Charsets.ISO_8859_1)
                    return when {
                        s.contains("hvc1") || s.contains("hev1") || s.contains("dvh1") -> "HEVC"
                        s.contains("avc1") || s.contains("avc3") -> "H.264"
                        else -> null
                    }
                }
                if (pos + boxSize > end) break
                pos += boxSize
                count++
            }
            return null
        }

        /** 流式查找 JPEG 真实 EOI (FF D9)，不把视频字节加载进内存。 */
        private fun findJpegEndStream(src: RandomByteSource, totalLen: Long): Long {
            val buf = ByteArray(64 * 1024)
            // 先用头 512KB 解析结构化段直到第一个 SOS 位置
            val firstChunkLen = min(512 * 1024L, totalLen).toInt()
            val firstChunk = src.readAt(0L, firstChunkLen)
            if (firstChunkLen == totalLen.toInt()) {
                val eoi = JpegUtil.findJpegEnd(firstChunk)
                return if (eoi > 0) eoi.toLong() else totalLen
            }
            // 大文件：结构化段一般远小于 512KB；快速找到首个 SOS 后再逐块扫描熵数据
            var pos = findFirstSosBodyOffset(firstChunk)
            if (pos < 0L) pos = 2L

            var carryFf = false
            while (pos < totalLen) {
                val n = src.readFully(pos, buf, 0, min(buf.size.toLong(), totalLen - pos).toInt())
                if (n <= 0) break
                var i = 0
                if (carryFf) {
                    carryFf = false
                    val next = buf[0].toInt() and 0xFF
                    when {
                        next == 0x00 || next in 0xD0..0xD7 -> i = 1
                        next == 0xFF -> { /* let loop inspect */ }
                        next == 0xD9 -> return pos + 1L
                        next == 0xDA -> i = 1 // progressive extra SOS
                    }
                }
                while (i < n) {
                    if (buf[i] != 0xFF.toByte()) {
                        i++
                        continue
                    }
                    if (i + 1 >= n) {
                        carryFf = true
                        break
                    }
                    val next = buf[i + 1].toInt() and 0xFF
                    when {
                        next == 0x00 -> i += 2
                        next == 0xFF -> i += 1
                        next in 0xD0..0xD7 -> i += 2
                        next == 0xD9 -> return pos + i + 2L
                        next == 0xDA -> {
                            // 递进式后续 SOS：跳过段长度
                            if (i + 4 <= n) {
                                val segLen = JpegUtil.readU16BE(buf, i + 2)
                                i += (2 + segLen).coerceAtLeast(2)
                            } else {
                                i += 2
                            }
                        }
                        else -> i += 2
                    }
                }
                pos += n
            }
            return totalLen
        }

        private fun findFirstSosBodyOffset(head: ByteArray): Long {
            if (!JpegUtil.isJpeg(head)) return -1L
            var i = 2
            val n = head.size
            while (i < n - 1) {
                while (i < n - 1 && head[i] == 0xFF.toByte() && head[i + 1] == 0xFF.toByte()) i++
                if (i >= n - 1 || head[i] != 0xFF.toByte()) break
                val marker = head[i + 1].toInt() and 0xFF
                if (marker == 0xD9) return i.toLong() + 2L
                if (marker == 0x01 || marker in 0xD0..0xD7) {
                    i += 2; continue
                }
                if (i + 4 > n) break
                val segLen = JpegUtil.readU16BE(head, i + 2)
                if (segLen < 2 || i + 2 + segLen > n) break
                if (marker == 0xDA) return (i + 2 + segLen).toLong()
                i += 2 + segLen
            }
            return -1L
        }

        /** 分块流式查找字节模式。 */
        private fun scanPattern(src: RandomByteSource, needle: ByteArray, from: Long, endLimit: Long): Long {
            val end = endLimit.coerceAtMost(src.length)
            if (from + needle.size > end) return -1L
            val chunkSize = 64 * 1024
            val buf = ByteArray(chunkSize + needle.size)
            var pos = from
            while (pos < end) {
                val readLen = min(buf.size.toLong(), end - pos).toInt()
                val n = src.readFully(pos, buf, 0, readLen)
                if (n < needle.size) break
                val hit = JpegUtil.indexOf(buf, needle, 0)
                if (hit in 0..(n - needle.size)) {
                    return pos + hit
                }
                pos += chunkSize
            }
            return -1L
        }
    }
}
