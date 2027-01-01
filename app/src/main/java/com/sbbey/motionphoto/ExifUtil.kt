package com.sbbey.motionphoto

import java.io.ByteArrayOutputStream

/**
 * EXIF APP1 工具：
 * 1. 构造最小 EXIF APP1 段（仅含 UserComment = "Oplus_8388608"，当封面没有 EXIF 时兜底使用）。
 * 2. 原位追加式修改现有 EXIF APP1（支持 iPhone 大端 MM 与安卓小端 II），
 *    在完整保留 Orientation（方向）、DateTimeOriginal（拍摄时间）、GPS、Make/Model、MakerNote、缩略图的前提下，
 *    注入或更新 ExifIFD 中的 UserComment = "Oplus_8388608"。
 * 3. 当源 EXIF 接近 64KB 上限时自动回退到紧凑重建模式（仍完整保留所有核心拍摄/方向/GPS 标签）。
 */
object ExifUtil {

    private const val TAG_ORIENTATION = 0x0112
    private const val TAG_EXIF_IFD = 0x8769
    private const val TAG_GPS_IFD = 0x8825
    private const val TAG_MAKER_NOTE = 0x927C
    private const val TAG_USER_COMMENT = 0x9286

    private const val TYPE_ASCII = 2
    private const val TYPE_SHORT = 3
    private const val TYPE_LONG = 4
    private const val TYPE_UNDEFINED = 7

    private const val MAX_APP1_BODY_SIZE = 65533

    private val EXIF_HEADER = JpegUtil.utf8("Exif\u0000\u0000")
    private val OPLUS_COMMENT_ASCII = JpegUtil.concat(
        JpegUtil.utf8("ASCII\u0000\u0000\u0000"),
        JpegUtil.utf8("Oplus_8388608")
    )
    private val OPLUS_MARKER = JpegUtil.utf8("Oplus_8388608")

    private class IfdEntry(val tag: Int, val type: Int, val count: Int, val valueBytes: ByteArray)

    private data class ParsedIfdEntry(
        val tag: Int,
        val type: Int,
        val count: Int,
        val rawValue4: ByteArray,
        val valueU32: Long,
        val entryOffset: Int
    )

    private data class ParsedIfd(
        val offset: Int,
        val entries: List<ParsedIfdEntry>,
        val nextIfdOffset: Long
    )

    /** 构造最小 EXIF APP1 段（仅含 UserComment = "Oplus_8388608"）。 */
    fun buildExifApp1(orientation: Int? = null): ByteArray {
        val tiff = byteArrayOf(0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00)
        val ifd0Entries = mutableListOf<IfdEntry>()
        if (orientation != null && orientation in 1..8) {
            ifd0Entries += IfdEntry(TAG_ORIENTATION, TYPE_SHORT, 1, byteArrayOf((orientation and 0xFF).toByte(), 0, 0, 0))
        }
        val ifd0Size = 2 + (ifd0Entries.size + 1) * 12 + 4
        val exifIfdOffset = 8 + ifd0Size
        val userCommentDataOffset = exifIfdOffset + 2 + 12 + 4
        ifd0Entries += IfdEntry(TAG_EXIF_IFD, TYPE_LONG, 1, JpegUtil.u32le(exifIfdOffset))

        val ifd0 = serializeIfd(ifd0Entries, nextIfd = 0L, bigEndian = false)
        val exifIfd = serializeIfd(
            java.util.Collections.singletonList(IfdEntry(TAG_USER_COMMENT, TYPE_UNDEFINED, OPLUS_COMMENT_ASCII.size, JpegUtil.u32le(userCommentDataOffset))),
            nextIfd = 0L,
            bigEndian = false
        )

        val tiffBlock = JpegUtil.concat(tiff, ifd0, exifIfd, OPLUS_COMMENT_ASCII)
        return wrapExifApp1(tiffBlock)
    }

    /**
     * 读取 JPEG 字节流中的 EXIF Orientation 值（1..8），未找到返回 null。
     * 同时支持小端（II）和大端（MM，如 iPhone）。
     */
    fun readOrientation(jpeg: ByteArray): Int? {
        if (!JpegUtil.isJpeg(jpeg)) return null
        for ((marker, body) in JpegUtil.scanAppSegments(jpeg)) {
            if (marker == 0xE1 && JpegUtil.startsWith(body, EXIF_HEADER)) {
                return readOrientationFromTiff(body, EXIF_HEADER.size)
            }
        }
        return null
    }

    fun readOrientationFromExifSegment(exifApp1Segment: ByteArray): Int? {
        if (exifApp1Segment.size < 18) return null
        return readOrientationFromTiff(exifApp1Segment, 10)
    }

    private fun readOrientationFromTiff(buf: ByteArray, tiffStart: Int): Int? {
        if (tiffStart + 8 > buf.size) return null
        val tiff = buf.copyOfRange(tiffStart, buf.size)
        val bigEndian = detectEndianness(tiff) ?: return null
        val ifd0Off = readU32(tiff, 4, bigEndian).toInt()
        val ifd0 = parseIfd(tiff, ifd0Off, bigEndian) ?: return null
        val oriEntry = ifd0.entries.firstOrNull { it.tag == TAG_ORIENTATION } ?: return null
        return if (bigEndian) JpegUtil.readU16BE(oriEntry.rawValue4, 0)
        else JpegUtil.readU16LE(oriEntry.rawValue4, 0)
    }

    /**
     * 在保留原图所有 EXIF 标签（Orientation / DateTime / GPS / Make / Model / MakerNote 等）的前提下，
     * 向现有 EXIF APP1 段注入或更新 `UserComment = "Oplus_8388608"`。
     * 若输入非合法 EXIF APP1，则回退生成最小 EXIF 段。
     */
    fun ensureOplusUserComment(exifApp1Segment: ByteArray): ByteArray {
        if (exifApp1Segment.size < 18 ||
            exifApp1Segment[0] != 0xFF.toByte() || exifApp1Segment[1] != 0xE1.toByte() ||
            !JpegUtil.startsWithAt(exifApp1Segment, 4, exifApp1Segment.size - 4, EXIF_HEADER)
        ) {
            return buildExifApp1()
        }

        val tiff = exifApp1Segment.copyOfRange(10, exifApp1Segment.size)
        val bigEndian = detectEndianness(tiff) ?: return buildExifApp1()
        val ifd0OffsetLong = readU32(tiff, 4, bigEndian)
        if (ifd0OffsetLong < 8 || ifd0OffsetLong > tiff.size - 6) return buildExifApp1()
        val ifd0Offset = ifd0OffsetLong.toInt()
        val ifd0 = parseIfd(tiff, ifd0Offset, bigEndian) ?: return buildExifApp1()

        val exifPtrEntry = ifd0.entries.firstOrNull { it.tag == TAG_EXIF_IFD }
        val exifIfdOffset = exifPtrEntry?.valueU32?.toInt() ?: -1
        val exifIfd = if (exifPtrEntry != null && exifIfdOffset >= 8 && exifIfdOffset < tiff.size - 6) {
            parseIfd(tiff, exifIfdOffset, bigEndian)
        } else null

        // 快速路径：已经包含 Oplus_8388608 时直接原样返回
        if (exifIfd != null) {
            val uc = exifIfd.entries.firstOrNull { it.tag == TAG_USER_COMMENT }
            if (uc != null && containsOplusComment(tiff, uc)) {
                return exifApp1Segment
            }
        }

        val patchedTiff: ByteArray? = when {
            exifIfd != null -> patchWithExistingExifIfd(tiff, exifPtrEntry!!, exifIfd, bigEndian)
            else -> patchWithoutExifIfd(tiff, ifd0, bigEndian)
        }

        if (patchedTiff != null && EXIF_HEADER.size + patchedTiff.size <= MAX_APP1_BODY_SIZE) {
            return wrapExifApp1(patchedTiff)
        }

        // 若原 EXIF（含大缩略图/MakerNote）接近 64KB 导致无法追加，则紧凑重建以保留所有核心标签 + Orientation
        val compactTiff = rebuildCompactTiff(tiff, ifd0, exifIfd, bigEndian, includeOplusComment = true)
        if (EXIF_HEADER.size + compactTiff.size <= MAX_APP1_BODY_SIZE) {
            return wrapExifApp1(compactTiff)
        }

        val preservedOrientation = ifd0.entries.firstOrNull { it.tag == TAG_ORIENTATION }?.let {
            if (bigEndian) JpegUtil.readU16BE(it.rawValue4, 0) else JpegUtil.readU16LE(it.rawValue4, 0)
        }
        return buildExifApp1(preservedOrientation)
    }

    /**
     * 当 OPPO Live2 反向转为 Google 动态图时，清除 `Oplus_8388608` 标记（若存在），同时保留其余全部 EXIF 标签。
     */
    fun clearOplusUserComment(exifApp1Segment: ByteArray): ByteArray {
        if (exifApp1Segment.size < 18 ||
            exifApp1Segment[0] != 0xFF.toByte() || exifApp1Segment[1] != 0xE1.toByte() ||
            !JpegUtil.startsWithAt(exifApp1Segment, 4, exifApp1Segment.size - 4, EXIF_HEADER)
        ) {
            return exifApp1Segment
        }
        val tiff = exifApp1Segment.copyOfRange(10, exifApp1Segment.size)
        val bigEndian = detectEndianness(tiff) ?: return exifApp1Segment
        val ifd0Offset = readU32(tiff, 4, bigEndian).toInt()
        val ifd0 = parseIfd(tiff, ifd0Offset, bigEndian) ?: return exifApp1Segment
        val exifPtrEntry = ifd0.entries.firstOrNull { it.tag == TAG_EXIF_IFD } ?: return exifApp1Segment
        val exifIfd = parseIfd(tiff, exifPtrEntry.valueU32.toInt(), bigEndian) ?: return exifApp1Segment
        val uc = exifIfd.entries.firstOrNull { it.tag == TAG_USER_COMMENT } ?: return exifApp1Segment
        if (!containsOplusComment(tiff, uc)) return exifApp1Segment

        // 原位覆盖旧 UserComment 数据，既不移动其他偏移，也不膨胀体积或残留 Oplus_8388608 字节
        val out = tiff.copyOf()
        val emptyComment = JpegUtil.utf8("ASCII\u0000\u0000\u0000")
        val unit = tiffTypeSize(uc.type).coerceAtLeast(1)
        val total = uc.count * unit
        val oldOff = uc.valueU32.toInt()
        if (total > 4 && oldOff >= 8 && oldOff + total <= out.size) {
            for (k in oldOff until oldOff + total) out[k] = 0
            if (total >= emptyComment.size) {
                System.arraycopy(emptyComment, 0, out, oldOff, emptyComment.size)
                writeU16(out, uc.entryOffset + 2, TYPE_UNDEFINED, bigEndian)
                writeU32(out, uc.entryOffset + 4, emptyComment.size.toLong(), bigEndian)
                return wrapExifApp1(out)
            }
        }
        val dataOff = out.size
        val result = ByteArrayOutputStream(out.size + emptyComment.size)
        writeU16(out, uc.entryOffset + 2, TYPE_UNDEFINED, bigEndian)
        writeU32(out, uc.entryOffset + 4, emptyComment.size.toLong(), bigEndian)
        writeU32(out, uc.entryOffset + 8, dataOff.toLong(), bigEndian)
        result.write(out)
        result.write(emptyComment)
        val newTiff = result.toByteArray()
        return if (EXIF_HEADER.size + newTiff.size <= MAX_APP1_BODY_SIZE) wrapExifApp1(newTiff) else exifApp1Segment
    }

    private fun patchWithExistingExifIfd(
        tiff: ByteArray,
        exifPtrEntry: ParsedIfdEntry,
        exifIfd: ParsedIfd,
        bigEndian: Boolean
    ): ByteArray? {
        val existingUc = exifIfd.entries.firstOrNull { it.tag == TAG_USER_COMMENT }
        if (existingUc != null) {
            val out = tiff.copyOf()
            val dataOffset = out.size
            writeU16(out, existingUc.entryOffset + 2, TYPE_UNDEFINED, bigEndian)
            writeU32(out, existingUc.entryOffset + 4, OPLUS_COMMENT_ASCII.size.toLong(), bigEndian)
            writeU32(out, existingUc.entryOffset + 8, dataOffset.toLong(), bigEndian)
            val total = JpegUtil.concat(out, OPLUS_COMMENT_ASCII)
            return if (EXIF_HEADER.size + total.size <= MAX_APP1_BODY_SIZE) total else null
        }

        // 在末尾追加新的 ExifIFD + UserComment 数据，仅修改 IFD0 中 0x8769 的指针值，绝不移动现有数据偏移
        val out = tiff.copyOf()
        val newExifIfdOffset = out.size
        val newEntryCount = exifIfd.entries.size + 1
        val newExifIfdSize = 2 + newEntryCount * 12 + 4
        val commentDataOffset = newExifIfdOffset + newExifIfdSize
        if (EXIF_HEADER.size + commentDataOffset + OPLUS_COMMENT_ASCII.size > MAX_APP1_BODY_SIZE) return null

        val mergedEntries = ArrayList<IfdEntry>(exifIfd.entries.size + 1)
        for (it in exifIfd.entries) {
            mergedEntries.add(IfdEntry(it.tag, it.type, it.count, it.rawValue4))
        }
        mergedEntries.add(
            IfdEntry(
                TAG_USER_COMMENT,
                TYPE_UNDEFINED,
                OPLUS_COMMENT_ASCII.size,
                u32(commentDataOffset.toLong(), bigEndian)
            )
        )
        mergedEntries.sortWith { a, b -> a.tag.compareTo(b.tag) }

        val newExifIfdBytes = serializeIfd(mergedEntries, exifIfd.nextIfdOffset, bigEndian)
        writeU16(out, exifPtrEntry.entryOffset + 2, TYPE_LONG, bigEndian)
        writeU32(out, exifPtrEntry.entryOffset + 4, 1L, bigEndian)
        writeU32(out, exifPtrEntry.entryOffset + 8, newExifIfdOffset.toLong(), bigEndian)
        return JpegUtil.concat(out, newExifIfdBytes, OPLUS_COMMENT_ASCII)
    }

    private fun patchWithoutExifIfd(
        tiff: ByteArray,
        ifd0: ParsedIfd,
        bigEndian: Boolean
    ): ByteArray? {
        val out = tiff.copyOf()
        val newIfd0Offset = out.size
        val newIfd0Entries = ArrayList<IfdEntry>(ifd0.entries.size + 1)
        for (it in ifd0.entries) {
            if (it.tag != TAG_EXIF_IFD) {
                newIfd0Entries.add(IfdEntry(it.tag, it.type, it.count, it.rawValue4))
            }
        }
        val newIfd0Size = 2 + (newIfd0Entries.size + 1) * 12 + 4
        val newExifIfdOffset = newIfd0Offset + newIfd0Size
        val newExifIfdSize = 2 + 12 + 4
        val commentDataOffset = newExifIfdOffset + newExifIfdSize
        if (EXIF_HEADER.size + commentDataOffset + OPLUS_COMMENT_ASCII.size > MAX_APP1_BODY_SIZE) return null

        newIfd0Entries.add(
            IfdEntry(
                TAG_EXIF_IFD,
                TYPE_LONG,
                1,
                u32(newExifIfdOffset.toLong(), bigEndian)
            )
        )
        newIfd0Entries.sortWith { a, b -> a.tag.compareTo(b.tag) }

        val newIfd0Bytes = serializeIfd(newIfd0Entries, ifd0.nextIfdOffset, bigEndian)
        val newExifIfdBytes = serializeIfd(
            java.util.Collections.singletonList(IfdEntry(TAG_USER_COMMENT, TYPE_UNDEFINED, OPLUS_COMMENT_ASCII.size, u32(commentDataOffset.toLong(), bigEndian))),
            nextIfd = 0L,
            bigEndian = bigEndian
        )
        writeU32(out, 4, newIfd0Offset.toLong(), bigEndian)
        return JpegUtil.concat(out, newIfd0Bytes, newExifIfdBytes, OPLUS_COMMENT_ASCII)
    }

    /**
     * 紧凑重建 TIFF：丢弃超大 MakerNote 与 IFD1 缩略图，保留 IFD0、ExifIFD、GPSInfo 所有标准标签。
     */
    private fun rebuildCompactTiff(
        srcTiff: ByteArray,
        ifd0: ParsedIfd,
        exifIfd: ParsedIfd?,
        bigEndian: Boolean,
        includeOplusComment: Boolean
    ): ByteArray {
        val dataArea = ByteArrayOutputStream()
        // 预留 8 字节 TIFF 头，先布局紧凑 IFD
        dataArea.write(if (bigEndian) byteArrayOf(0x4D, 0x4D, 0x00, 0x2A) else byteArrayOf(0x49, 0x49, 0x2A, 0x00))
        dataArea.write(u32(8L, bigEndian))

        val gpsPtrEntry = ifd0.entries.firstOrNull { it.tag == TAG_GPS_IFD }
        val gpsIfd = gpsPtrEntry?.valueU32?.toInt()?.let { off ->
            if (off >= 8 && off < srcTiff.size - 6) parseIfd(srcTiff, off, bigEndian) else null
        }

        // 先收集各个 IFD 需复制的值块（先写结构再回填偏移）
        data class PendingEntry(val tag: Int, val type: Int, val count: Int, val inlineOrPayload: ByteArray, val external: Boolean)

        fun collectEntries(entries: List<ParsedIfdEntry>, skipTags: Set<Int>): List<PendingEntry> {
            val out = mutableListOf<PendingEntry>()
            for (e in entries) {
                if (e.tag in skipTags) continue
                val unitSize = tiffTypeSize(e.type)
                if (unitSize <= 0) continue
                val totalLong = e.count.toLong() * unitSize
                if (totalLong <= 0 || totalLong > 16384) continue
                val total = totalLong.toInt()
                if (total <= 4) {
                    out += PendingEntry(e.tag, e.type, e.count, e.rawValue4, external = false)
                } else {
                    val off = e.valueU32.toInt()
                    if (off >= 8 && off + total <= srcTiff.size) {
                        out += PendingEntry(e.tag, e.type, e.count, srcTiff.copyOfRange(off, off + total), external = true)
                    }
                }
            }
            return out
        }

        val ifd0Raw = collectEntries(ifd0.entries, java.util.HashSet(java.util.Arrays.asList(TAG_EXIF_IFD, TAG_GPS_IFD)))
        val exifRaw = if (exifIfd != null) {
            val skip = if (includeOplusComment) java.util.HashSet(java.util.Arrays.asList(TAG_MAKER_NOTE, TAG_USER_COMMENT)) else java.util.Collections.singleton(TAG_MAKER_NOTE)
            collectEntries(exifIfd.entries, skip).toMutableList()
        } else {
            mutableListOf()
        }
        if (includeOplusComment) {
            exifRaw += PendingEntry(TAG_USER_COMMENT, TYPE_UNDEFINED, OPLUS_COMMENT_ASCII.size, OPLUS_COMMENT_ASCII, external = true)
        }
        val gpsRaw = if (gpsIfd != null) collectEntries(gpsIfd.entries, java.util.Collections.emptySet()) else java.util.Collections.emptyList()

        // 计算 IFD 区块位置
        val hasExif = exifRaw.isNotEmpty()
        val hasGps = gpsRaw.isNotEmpty()
        val ifd0Count = ifd0Raw.size + (if (hasExif) 1 else 0) + (if (hasGps) 1 else 0)
        val ifd0Offset = 8
        val ifd0Size = 2 + ifd0Count * 12 + 4
        val exifOffset = ifd0Offset + ifd0Size
        val exifSize = if (hasExif) 2 + exifRaw.size * 12 + 4 else 0
        val gpsOffset = exifOffset + exifSize
        val gpsSize = if (hasGps) 2 + gpsRaw.size * 12 + 4 else 0
        var nextDataOffset = gpsOffset + gpsSize

        val externalBlobs = ByteArrayOutputStream()
        fun materialize(list: List<PendingEntry>): List<IfdEntry> {
            val sorted = ArrayList(list)
            sorted.sortWith { a, b -> a.tag.compareTo(b.tag) }
            val out = ArrayList<IfdEntry>(sorted.size)
            for (p in sorted) {
                if (!p.external) {
                    out.add(IfdEntry(p.tag, p.type, p.count, p.inlineOrPayload))
                } else {
                    val off = nextDataOffset
                    externalBlobs.write(p.inlineOrPayload)
                    nextDataOffset += p.inlineOrPayload.size
                    if (p.inlineOrPayload.size % 2 == 1) {
                        externalBlobs.write(0)
                        nextDataOffset++
                    }
                    out.add(IfdEntry(p.tag, p.type, p.count, u32(off.toLong(), bigEndian)))
                }
            }
            return out
        }

        val ifd0Final = ArrayList<IfdEntry>()
        ifd0Final.addAll(materialize(ifd0Raw))
        if (hasExif) ifd0Final.add(IfdEntry(TAG_EXIF_IFD, TYPE_LONG, 1, u32(exifOffset.toLong(), bigEndian)))
        if (hasGps) ifd0Final.add(IfdEntry(TAG_GPS_IFD, TYPE_LONG, 1, u32(gpsOffset.toLong(), bigEndian)))
        ifd0Final.sortWith { a, b -> a.tag.compareTo(b.tag) }

        val exifFinal = if (hasExif) materialize(exifRaw) else java.util.Collections.emptyList()
        val gpsFinal = if (hasGps) materialize(gpsRaw) else java.util.Collections.emptyList()

        dataArea.write(serializeIfd(ifd0Final, nextIfd = 0L, bigEndian = bigEndian))
        if (hasExif) dataArea.write(serializeIfd(exifFinal, nextIfd = 0L, bigEndian = bigEndian))
        if (hasGps) dataArea.write(serializeIfd(gpsFinal, nextIfd = 0L, bigEndian = bigEndian))
        dataArea.write(externalBlobs.toByteArray())
        return dataArea.toByteArray()
    }

    private fun containsOplusComment(tiff: ByteArray, entry: ParsedIfdEntry): Boolean {
        val unit = tiffTypeSize(entry.type).coerceAtLeast(1)
        val total = entry.count * unit
        if (total <= 0) return false
        return if (total <= 4) {
            JpegUtil.indexOf(entry.rawValue4, OPLUS_MARKER, 0) >= 0
        } else {
            val off = entry.valueU32.toInt()
            if (off < 8 || off + total > tiff.size) return false
            val slice = tiff.copyOfRange(off, off + total)
            JpegUtil.indexOf(slice, OPLUS_MARKER, 0) >= 0
        }
    }

    private fun detectEndianness(tiff: ByteArray): Boolean? {
        if (tiff.size < 8) return null
        val b0 = tiff[0].toInt() and 0xFF
        val b1 = tiff[1].toInt() and 0xFF
        return when {
            b0 == 0x49 && b1 == 0x49 && JpegUtil.readU16LE(tiff, 2) == 0x002A -> false
            b0 == 0x4D && b1 == 0x4D && JpegUtil.readU16BE(tiff, 2) == 0x002A -> true
            else -> null
        }
    }

    private fun parseIfd(tiff: ByteArray, offset: Int, bigEndian: Boolean): ParsedIfd? {
        if (offset < 8 || offset + 2 > tiff.size) return null
        val count = readU16(tiff, offset, bigEndian)
        if (count < 0 || count > 512) return null
        if (offset + 2 + count * 12 + 4 > tiff.size) return null
        val entries = ArrayList<ParsedIfdEntry>(count)
        var p = offset + 2
        repeat(count) {
            val tag = readU16(tiff, p, bigEndian)
            val type = readU16(tiff, p + 2, bigEndian)
            val valCount = readU32(tiff, p + 4, bigEndian).toInt()
            val raw4 = tiff.copyOfRange(p + 8, p + 12)
            val valU32 = readU32(tiff, p + 8, bigEndian)
            entries.add(ParsedIfdEntry(tag, type, valCount, raw4, valU32, p))
            p += 12
        }
        val nextIfd = readU32(tiff, p, bigEndian)
        return ParsedIfd(offset, entries, nextIfd)
    }

    private fun serializeIfd(entries: List<IfdEntry>, nextIfd: Long, bigEndian: Boolean): ByteArray {
        val out = ByteArrayOutputStream(2 + entries.size * 12 + 4)
        writeStreamU16(out, entries.size, bigEndian)
        for (e in entries) {
            writeStreamU16(out, e.tag, bigEndian)
            writeStreamU16(out, e.type, bigEndian)
            writeStreamU32(out, e.count.toLong(), bigEndian)
            for (k in 0 until 4) {
                out.write(if (k < e.valueBytes.size) e.valueBytes[k].toInt() and 0xFF else 0)
            }
        }
        writeStreamU32(out, nextIfd, bigEndian)
        return out.toByteArray()
    }

    private fun wrapExifApp1(tiffBlock: ByteArray): ByteArray {
        val segBody = JpegUtil.concat(EXIF_HEADER, tiffBlock)
        val segLen = segBody.size + 2
        return JpegUtil.concat(byteArrayOf(0xFF.toByte(), 0xE1.toByte()), JpegUtil.u16be(segLen), segBody)
    }

    private fun tiffTypeSize(type: Int): Int = when (type) {
        1, 2, 6, 7 -> 1
        3, 8 -> 2
        4, 9, 11 -> 4
        5, 10, 12 -> 8
        else -> 0
    }

    private fun readU16(b: ByteArray, off: Int, bigEndian: Boolean): Int =
        if (bigEndian) JpegUtil.readU16BE(b, off) else JpegUtil.readU16LE(b, off)

    private fun readU32(b: ByteArray, off: Int, bigEndian: Boolean): Long =
        if (bigEndian) JpegUtil.readU32BE(b, off) else JpegUtil.readU32LE(b, off)

    private fun u32(v: Long, bigEndian: Boolean): ByteArray =
        if (bigEndian) JpegUtil.u32be(v) else JpegUtil.u32le(v.toInt())

    private fun writeU16(b: ByteArray, off: Int, v: Int, bigEndian: Boolean) {
        if (bigEndian) {
            b[off] = ((v shr 8) and 0xFF).toByte()
            b[off + 1] = (v and 0xFF).toByte()
        } else {
            b[off] = (v and 0xFF).toByte()
            b[off + 1] = ((v shr 8) and 0xFF).toByte()
        }
    }

    private fun writeU32(b: ByteArray, off: Int, v: Long, bigEndian: Boolean) {
        if (bigEndian) {
            b[off] = ((v shr 24) and 0xFF).toByte()
            b[off + 1] = ((v shr 16) and 0xFF).toByte()
            b[off + 2] = ((v shr 8) and 0xFF).toByte()
            b[off + 3] = (v and 0xFF).toByte()
        } else {
            b[off] = (v and 0xFF).toByte()
            b[off + 1] = ((v shr 8) and 0xFF).toByte()
            b[off + 2] = ((v shr 16) and 0xFF).toByte()
            b[off + 3] = ((v shr 24) and 0xFF).toByte()
        }
    }

    private fun writeStreamU16(out: ByteArrayOutputStream, v: Int, bigEndian: Boolean) {
        if (bigEndian) {
            out.write((v shr 8) and 0xFF); out.write(v and 0xFF)
        } else {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
        }
    }

    private fun writeStreamU32(out: ByteArrayOutputStream, v: Long, bigEndian: Boolean) {
        if (bigEndian) {
            out.write(((v shr 24) and 0xFF).toInt())
            out.write(((v shr 16) and 0xFF).toInt())
            out.write(((v shr 8) and 0xFF).toInt())
            out.write((v and 0xFF).toInt())
        } else {
            out.write((v and 0xFF).toInt())
            out.write(((v shr 8) and 0xFF).toInt())
            out.write(((v shr 16) and 0xFF).toInt())
            out.write(((v shr 24) and 0xFF).toInt())
        }
    }
}
