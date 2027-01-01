package com.sbbey.motionphoto

/**
 * MPF（Multi-Picture Format）APP2 段：构造（输出 OPPO 格式必需）+ 解析（同时支持 MM 大端与 II 小端）。
 */
object MpfUtil {

    /** 构造 MPF APP2 段：NumberOfImages=1，Baseline MP Primary。 */
    fun buildMpfSegment(imageSize: Long): ByteArray {
        val tiff = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08)
        val entries = java.io.ByteArrayOutputStream()
        // 0xB000 MPFVersion, UNDEFINED(7), count=4, value="0100"
        entries.write(0xB0); entries.write(0x00); entries.write(0x00); entries.write(0x07)
        entries.write(0); entries.write(0); entries.write(0); entries.write(4)
        entries.write(0x30); entries.write(0x31); entries.write(0x30); entries.write(0x30)
        // 0xB001 NumberOfImages, LONG(4), count=1, value=1
        entries.write(0xB0); entries.write(0x01); entries.write(0x00); entries.write(0x04)
        entries.write(0); entries.write(0); entries.write(0); entries.write(1)
        entries.write(0); entries.write(0); entries.write(0); entries.write(1)
        // 0xB002 MPEntry, UNDEFINED(7), count=16, value=偏移（相对 TIFF 头）
        val mpEntryOffset = 8 + 2 + 3 * 12 + 4
        entries.write(0xB0); entries.write(0x02); entries.write(0x00); entries.write(0x07)
        entries.write(0); entries.write(0); entries.write(0); entries.write(16)
        entries.write((mpEntryOffset shr 24) and 0xFF)
        entries.write((mpEntryOffset shr 16) and 0xFF)
        entries.write((mpEntryOffset shr 8) and 0xFF)
        entries.write(mpEntryOffset and 0xFF)

        val ifd = java.io.ByteArrayOutputStream()
        ifd.write(0); ifd.write(3)
        ifd.write(entries.toByteArray())
        ifd.write(0); ifd.write(0); ifd.write(0); ifd.write(0)

        val mpEntry = ByteArray(16)
        mpEntry[0] = 0x00; mpEntry[1] = 0x03; mpEntry[2] = 0x00; mpEntry[3] = 0x00
        var v = imageSize
        var k = 7
        while (k >= 4) {
            mpEntry[k] = (v and 0xFF).toByte(); v = v shr 8
            k--
        }

        val body = JpegUtil.concat(JpegUtil.utf8("MPF\u0000"), tiff, ifd.toByteArray(), mpEntry)
        val segLen = body.size + 2
        return JpegUtil.concat(byteArrayOf(0xFF.toByte(), 0xE2.toByte()), JpegUtil.u16be(segLen), body)
    }

    data class MpEntry(val attribute: Long, val size: Long, val offset: Long)

    /** 解析 MPF APP2 段（修正 "MPF\0" 4 字节头偏移并支持 MM/II），返回 MP 条目列表。 */
    fun parseMpfSegments(app2Bodies: List<ByteArray>): List<MpEntry> {
        val out = mutableListOf<MpEntry>()
        for (body in app2Bodies) {
            if (body.size < 14 || body[0] != 'M'.code.toByte() || body[1] != 'P'.code.toByte() ||
                body[2] != 'F'.code.toByte() || body[3] != 0x00.toByte()
            ) continue
            val tiffBase = 4
            val bigEndian = when {
                body[4] == 0x4D.toByte() && body[5] == 0x4D.toByte() -> true
                body[4] == 0x49.toByte() && body[5] == 0x49.toByte() -> false
                else -> continue
            }
            val ifdRelOffset = readU32(body, tiffBase + 4, bigEndian).toInt()
            val ifdPos = tiffBase + ifdRelOffset
            if (ifdPos < tiffBase + 8 || ifdPos + 2 > body.size) continue
            val ifdCount = readU16(body, ifdPos, bigEndian)
            if (ifdCount <= 0 || ifdCount > 64) continue

            var off = ifdPos + 2
            var mpEntryRelOffset = -1L
            var mpEntryCount = 0L
            for (e in 0 until ifdCount) {
                if (off + 12 > body.size) break
                val tag = readU16(body, off, bigEndian)
                val type = readU16(body, off + 2, bigEndian)
                val count = readU32(body, off + 4, bigEndian)
                val value = readU32(body, off + 8, bigEndian)
                if (tag == 0xB001) {
                    mpEntryCount = if (type == 4) value else count
                } else if (tag == 0xB002 && type == 7) {
                    mpEntryRelOffset = value
                }
                off += 12
            }
            if (mpEntryRelOffset <= 0 || mpEntryCount <= 0 || mpEntryCount > 64) continue
            val start = tiffBase + mpEntryRelOffset.toInt()
            if (start < tiffBase || start + 16L * mpEntryCount > body.size) continue
            for (k in 0 until mpEntryCount.toInt()) {
                val base = start + 16 * k
                val attr = readU32(body, base, bigEndian)
                val size = readU32(body, base + 4, bigEndian)
                val offset = readU32(body, base + 8, bigEndian)
                out.add(MpEntry(attr, size, offset))
            }
        }
        return out
    }

    private fun readU16(b: ByteArray, off: Int, bigEndian: Boolean): Int =
        if (bigEndian) JpegUtil.readU16BE(b, off) else JpegUtil.readU16LE(b, off)

    private fun readU32(b: ByteArray, off: Int, bigEndian: Boolean): Long =
        if (bigEndian) JpegUtil.readU32BE(b, off) else JpegUtil.readU32LE(b, off)
}
