package com.sbbey.motionphoto

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * 字节工具 + JPEG 段扫描 / 剥离 / 组装器。
 */
object JpegUtil {

    private val EXIF_HEADER = utf8("Exif\u0000\u0000")
    private val XMP_NS = utf8("http://ns.adobe.com/xap/1.0/\u0000")
    private val EXT_XMP_NS = utf8("http://ns.adobe.com/xmp/extension/\u0000")
    private val MPF_HEADER = utf8("MPF\u0000")
    private val FPXR_HEADER = utf8("FPXR\u0000")

    fun u16be(n: Int): ByteArray =
        byteArrayOf(((n shr 8) and 0xFF).toByte(), (n and 0xFF).toByte())

    fun u32be(n: Long): ByteArray =
        byteArrayOf(
            ((n shr 24) and 0xFF).toByte(), ((n shr 16) and 0xFF).toByte(),
            ((n shr 8) and 0xFF).toByte(), (n and 0xFF).toByte()
        )

    fun u32le(n: Int): ByteArray =
        byteArrayOf(
            (n and 0xFF).toByte(), ((n shr 8) and 0xFF).toByte(),
            ((n shr 16) and 0xFF).toByte(), ((n shr 24) and 0xFF).toByte()
        )

    fun utf8(s: String): ByteArray = s.toByteArray(StandardCharsets.UTF_8)

    fun concat(vararg parts: ByteArray): ByteArray {
        var total = 0
        for (p in parts) total += p.size
        val out = ByteArray(total)
        var i = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, i, p.size)
            i += p.size
        }
        return out
    }

    /** 在 haystack 中从 from 开始查找 needle，找不到返回 -1。 */
    fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int = 0): Int {
        if (needle.isEmpty()) return from.coerceIn(0, haystack.size)
        val first = needle[0]
        val max = haystack.size - needle.size
        var i = from.coerceAtLeast(0)
        while (i <= max) {
            if (haystack[i] != first) {
                while (++i <= max && haystack[i] != first) { /* fast scan */ }
                if (i > max) break
            }
            var j = 1
            while (j < needle.size && haystack[i + j] == needle[j]) j++
            if (j == needle.size) return i
            i++
        }
        return -1
    }

    fun readU16BE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    fun readU32BE(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
                ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    fun readU16LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    fun readU32LE(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or
                ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)

    fun startsWith(b: ByteArray, prefix: ByteArray): Boolean = startsWithAt(b, 0, b.size, prefix)

    fun startsWithAt(b: ByteArray, offset: Int, len: Int, prefix: ByteArray): Boolean {
        if (len < prefix.size || offset < 0 || offset + prefix.size > b.size) return false
        for (i in prefix.indices) {
            if (b[offset + i] != prefix[i]) return false
        }
        return true
    }

    fun isJpeg(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

    fun isHeif(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        if (bytes[4] != 'f'.code.toByte() || bytes[5] != 't'.code.toByte() ||
            bytes[6] != 'y'.code.toByte() || bytes[7] != 'p'.code.toByte()
        ) return false
        val brand = String(bytes, 8, 4, Charsets.US_ASCII)
        return brand == "heic" || brand == "heix" || brand == "hevc" || brand == "hevx" ||
            brand == "mif1" || brand == "msf1" || brand == "avif" || brand == "avis"
    }

    /**
     * 查找安全插入 APPn 段的位置：紧跟 SOI 后所有已有 APPn/COM 之后、第一个 DQT/DHT/SOF/SOS 之前。
     */
    fun findInsertionPoint(jpeg: ByteArray): Int {
        if (!isJpeg(jpeg)) throw IllegalArgumentException("不是 JPEG：缺少 SOI 标记")
        var i = 2
        var lastAppEnd = 2
        val n = jpeg.size
        while (i < n - 1) {
            while (i < n - 1 && jpeg[i] == 0xFF.toByte() && jpeg[i + 1] == 0xFF.toByte()) i++
            if (i >= n - 1 || jpeg[i] != 0xFF.toByte()) return lastAppEnd
            val marker = jpeg[i + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) return lastAppEnd
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) return lastAppEnd
            if (marker == 0xDB || marker == 0xC4) return lastAppEnd
            if (marker == 0x01 || marker in 0xD0..0xD7) {
                i += 2; continue
            }
            if (i + 4 > n) return lastAppEnd
            val segLen = readU16BE(jpeg, i + 2)
            if (segLen < 2 || i + 2 + segLen > n) return lastAppEnd
            i += 2 + segLen
            lastAppEnd = i
        }
        return lastAppEnd
    }

    /**
     * 查找主 JPEG 图像真正的 EOI (0xFF 0xD9) 结束字节位置（含 2 字节 EOI）。
     * 正确处理递进式 JPEG（多 SOS 段）、熵编码字节填充 (0xFF 0x00) 和 RSTn 标记，
     * 并忽略 APP 段内部的缩略图以及 EOI 之后的三星 SEF / GainMap / 追加视频数据。
     */
    fun findJpegEnd(jpeg: ByteArray, limit: Int = jpeg.size): Int {
        val n = limit.coerceAtMost(jpeg.size)
        if (n < 2 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return -1
        var i = 2
        while (i < n - 1) {
            while (i < n - 1 && jpeg[i] == 0xFF.toByte() && jpeg[i + 1] == 0xFF.toByte()) i++
            if (i >= n - 1 || jpeg[i] != 0xFF.toByte()) return n
            val marker = jpeg[i + 1].toInt() and 0xFF
            when {
                marker == 0xD9 -> return i + 2
                marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD7 -> i += 2
                marker == 0xDA -> {
                    if (i + 4 > n) return n
                    val segLen = readU16BE(jpeg, i + 2)
                    if (segLen < 2 || i + 2 + segLen > n) return n
                    i += 2 + segLen
                    // 扫描熵编码流，直到遇到 EOI 或下一个非 RST 段标记（递进式 JPEG）
                    while (i < n - 1) {
                        if (jpeg[i] != 0xFF.toByte()) {
                            i++
                            continue
                        }
                        val next = jpeg[i + 1].toInt() and 0xFF
                        when {
                            next == 0x00 -> i += 2
                            next == 0xFF -> i += 1
                            next in 0xD0..0xD7 -> i += 2
                            next == 0xD9 -> return i + 2
                            else -> break
                        }
                    }
                }
                else -> {
                    if (i + 4 > n) return n
                    val segLen = readU16BE(jpeg, i + 2)
                    if (segLen < 2 || i + 2 + segLen > n) return n
                    i += 2 + segLen
                }
            }
        }
        return n
    }

    /**
     * 剥离不需要的元数据段，同时保留原始 EXIF（方向、时间、GPS、相机参数）和 Display P3 ICC 色彩配置文件。
     *
     * @param stripExif 是否连 EXIF 一并剥离（默认 false，保留）
     * @param stripXmp 是否剥离 XMP 与 ExtendedXMP（默认 true）
     * @param stripMpf 是否剥离 MPF / FlashPix APP2（默认 true，不影响 ICC_PROFILE）
     * @param exifTransformer 如果保留 EXIF 且检测到 EXIF 段，则对其做原位/追加式转换（仅作用于首个 EXIF 段）
     * @param fallbackExifIfMissing 如果输入完全没有 EXIF 且提供了兜底 EXIF 段，则插入该 EXIF 段
     */
    fun interface ExifTransformer {
        fun transform(seg: ByteArray): ByteArray
    }

    fun interface ExifFallback {
        fun build(): ByteArray
    }

    fun rewriteMetadata(
        jpeg: ByteArray,
        stripExif: Boolean = false,
        stripXmp: Boolean = true,
        stripMpf: Boolean = true,
        exifTransformer: ExifTransformer? = null,
        fallbackExifIfMissing: ExifFallback? = null
    ): ByteArray {
        if (!isJpeg(jpeg)) throw IllegalArgumentException("不是 JPEG：缺少 SOI 标记")
        val jpegEnd = findJpegEnd(jpeg).let { if (it > 0) it else jpeg.size }
        val out = ByteArrayOutputStream(jpegEnd + 2048)
        out.write(0xFF); out.write(0xD8)

        var i = 2
        var seenExif = false
        var scanReached = false
        while (i < jpegEnd - 1) {
            while (i < jpegEnd - 1 && jpeg[i] == 0xFF.toByte() && jpeg[i + 1] == 0xFF.toByte()) i++
            if (i >= jpegEnd - 1 || jpeg[i] != 0xFF.toByte()) break
            val marker = jpeg[i + 1].toInt() and 0xFF

            val isSofOrTable = (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) ||
                    marker == 0xDB || marker == 0xC4
            if (marker == 0xDA || marker == 0xD9 || isSofOrTable) {
                if (!seenExif && !stripExif && fallbackExifIfMissing != null) {
                    out.write(fallbackExifIfMissing.build())
                    seenExif = true
                }
                if (marker == 0xDA || marker == 0xD9) {
                    out.write(jpeg, i, jpegEnd - i)
                    scanReached = true
                    break
                }
            }

            if (marker == 0x01 || marker in 0xD0..0xD7) {
                out.write(0xFF); out.write(marker)
                i += 2
                continue
            }
            if (i + 4 > jpegEnd) break
            val segLen = readU16BE(jpeg, i + 2)
            if (segLen < 2 || i + 2 + segLen > jpegEnd) break
            val bodyOff = i + 4
            val bodyLen = segLen - 2

            when (marker) {
                0xE1 -> {
                    when {
                        startsWithAt(jpeg, bodyOff, bodyLen, EXIF_HEADER) -> {
                            if (!stripExif && !seenExif) {
                                val rawSeg = jpeg.copyOfRange(i, i + 2 + segLen)
                                val patched = exifTransformer?.transform(rawSeg) ?: rawSeg
                                out.write(patched)
                                seenExif = true
                            }
                        }
                        startsWithAt(jpeg, bodyOff, bodyLen, XMP_NS) ||
                                startsWithAt(jpeg, bodyOff, bodyLen, EXT_XMP_NS) -> {
                            if (!stripXmp) out.write(jpeg, i, 2 + segLen)
                        }
                        else -> out.write(jpeg, i, 2 + segLen)
                    }
                }
                0xE2 -> {
                    val isMpfOrFpxr = startsWithAt(jpeg, bodyOff, bodyLen, MPF_HEADER) ||
                            startsWithAt(jpeg, bodyOff, bodyLen, FPXR_HEADER)
                    if (!stripMpf || !isMpfOrFpxr) {
                        out.write(jpeg, i, 2 + segLen)
                    }
                }
                else -> out.write(jpeg, i, 2 + segLen)
            }
            i += 2 + segLen
        }

        if (!scanReached && !seenExif && !stripExif && fallbackExifIfMissing != null) {
            out.write(fallbackExifIfMissing.build())
        }
        return out.toByteArray()
    }

    /**
     * 剥掉现有 APP1（EXIF/XMP）与 APP2（MPF/FlashPix）段（保留 ICC_PROFILE），并截断到主 EOI。
     */
    fun stripApp1App2(jpeg: ByteArray): ByteArray =
        rewriteMetadata(jpeg, stripExif = true, stripXmp = true, stripMpf = true)

    /**
     * 只剥 APP2(MPF) 和 XMP 的 APP1，保留 EXIF APP1、ICC_PROFILE APP2 与其他段。
     */
    fun stripXmpAndMpf(jpeg: ByteArray): ByteArray =
        rewriteMetadata(jpeg, stripExif = false, stripXmp = true, stripMpf = true)

    /** 扫描所有 APP1 / APP2 段，返回 (marker, segmentBody) 列表。 */
    fun scanAppSegments(jpeg: ByteArray, limit: Int = jpeg.size): List<Pair<Int, ByteArray>> {
        val result = mutableListOf<Pair<Int, ByteArray>>()
        val n = limit.coerceAtMost(jpeg.size)
        if (n < 2 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return result
        var i = 2
        while (i < n - 1) {
            while (i < n - 1 && jpeg[i] == 0xFF.toByte() && jpeg[i + 1] == 0xFF.toByte()) i++
            if (i >= n - 1 || jpeg[i] != 0xFF.toByte()) break
            val marker = jpeg[i + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) break
            if (marker == 0x01 || marker in 0xD0..0xD7) {
                i += 2; continue
            }
            if (i + 4 > n) break
            val segLen = readU16BE(jpeg, i + 2)
            if (segLen < 2 || i + 2 + segLen > n) break
            if (marker == 0xE1 || marker == 0xE2) {
                result.add(marker to jpeg.copyOfRange(i + 4, i + 2 + segLen))
            }
            i += 2 + segLen
        }
        return result
    }

    /**
     * 从流中只读取 JPEG 头部到第一个 SOS/EOI 为止的所有字节，避免为了读 XMP/EXIF 而把整张 50MB 动态图读入内存。
     */
    fun readJpegHeaderBytes(input: InputStream, maxHeaderBytes: Int = 512 * 1024): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        val b0 = input.read()
        val b1 = input.read()
        if (b0 < 0 || b1 < 0) return ByteArray(0)
        out.write(b0); out.write(b1)
        if (b0 != 0xFF || b1 != 0xD8) {
            // 非 JPEG，多读一点头字节用于识别格式（如 HEIC ftyp）
            val buf = ByteArray(4096)
            val r = input.read(buf)
            if (r > 0) out.write(buf, 0, r)
            return out.toByteArray()
        }
        while (out.size() < maxHeaderBytes) {
            var m0 = input.read()
            if (m0 < 0) break
            while (m0 == 0xFF) {
                val m1 = input.read()
                if (m1 < 0) return out.toByteArray()
                if (m1 == 0xFF) continue
                out.write(0xFF); out.write(m1)
                if (m1 == 0xDA || m1 == 0xD9) return out.toByteArray()
                if (m1 == 0x01 || m1 in 0xD0..0xD7) break
                val lenHi = input.read()
                val lenLo = input.read()
                if (lenHi < 0 || lenLo < 0) return out.toByteArray()
                out.write(lenHi); out.write(lenLo)
                val segLen = (lenHi shl 8) or lenLo
                if (segLen < 2) return out.toByteArray()
                val bodyLen = segLen - 2
                if (out.size() + bodyLen > maxHeaderBytes) return out.toByteArray()
                val segBuf = ByteArray(bodyLen)
                var readTotal = 0
                while (readTotal < bodyLen) {
                    val r = input.read(segBuf, readTotal, bodyLen - readTotal)
                    if (r < 0) break
                    readTotal += r
                }
                out.write(segBuf, 0, readTotal)
                if (readTotal < bodyLen) return out.toByteArray()
                break
            }
        }
        return out.toByteArray()
    }

    fun copyStream(input: InputStream, output: OutputStream, bufferSize: Int = 64 * 1024): Long {
        val buf = ByteArray(bufferSize)
        var total = 0L
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            output.write(buf, 0, r)
            total += r
        }
        return total
    }

    fun parseLongOrNull(s: String?): Long? {
        if (s.isNullOrEmpty()) return null
        return try {
            java.lang.Long.parseLong(s)
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun isBlankStr(s: String?): Boolean {
        if (s == null) return true
        for (i in 0 until s.length) {
            if (!Character.isWhitespace(s[i])) return false
        }
        return true
    }

    fun trimStr(s: String?): String {
        if (s == null) return ""
        var start = 0
        var end = s.length
        while (start < end && Character.isWhitespace(s[start])) start++
        while (end > start && Character.isWhitespace(s[end - 1])) end--
        return if (start == 0 && end == s.length) s else s.substring(start, end)
    }

    fun clip(s: String, max: Int): String = if (s.length <= max) s else s.substring(0, max)

    fun stem(name: String, fallback: String = name): String {
        val dot = name.lastIndexOf(".")
        val base = if (dot >= 0) name.substring(0, dot) else name
        return if (isBlankStr(base)) fallback else base
    }
}
