package com.sbbey.motionphoto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 全面的 JVM 单元测试：
 * 覆盖 Google/OPPO/三星/小米/GainMap/MPF/流式转换，以及 iPhone 大端/小端 EXIF Orientation & Display P3 ICC 保留验证。
 */
class ConverterTest {

    private fun seg(marker: Int, body: ByteArray): ByteArray =
        JpegUtil.concat(byteArrayOf(0xFF.toByte(), marker.toByte()), JpegUtil.u16be(body.size + 2), body)

    /** 构造最小可扫描 JPEG：SOI + APP0 + APP1(伪EXIF) + APP2(伪MPF) + SOS + 熵编码字节 + EOI。 */
    private fun fakeJpeg(): ByteArray {
        val app0 = seg(0xE0, JpegUtil.utf8("JFIF\u0000\u0001\u0001\u0000\u0000\u0001\u0000\u0001\u0000\u0000"))
        val fakeExif = seg(0xE1, JpegUtil.utf8("Exif\u0000\u0000" + "FAKEEXIFDATA"))
        val fakeMpf = seg(0xE2, JpegUtil.utf8("MPF\u0000" + "FAKEMPF"))
        val sos = seg(0xDA, byteArrayOf(1, 1, 0, 0, 0x3F, 0x00))
        val scan = byteArrayOf(0x12, 0x34, 0x56, 0x78.toByte(), 0x9A.toByte())
        val eoi = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        return JpegUtil.concat(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), app0, fakeExif, fakeMpf, sos, scan, eoi)
    }

    /**
     * 构造包含真实 TIFF 结构的 EXIF APP1 段（支持 iPhone 大端 MM 与小端 II），
     * 可选携带 Orientation、Make、ExifIFD、DateTimeOriginal、MakerNote、UserComment。
     */
    private fun buildRealExifSegment(
        bigEndian: Boolean,
        orientation: Int,
        includeExifIfd: Boolean = true,
        existingComment: String? = null,
        makerNoteSize: Int = 32
    ): ByteArray {
        fun u16(v: Int): ByteArray = if (bigEndian) JpegUtil.u16be(v) else byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
        fun u32(v: Int): ByteArray = if (bigEndian) JpegUtil.u32be(v.toLong()) else JpegUtil.u32le(v)
        fun shortInline(v: Int): ByteArray = if (bigEndian) byteArrayOf(((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte(), 0, 0)
        else byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(), 0, 0)

        val tiff = ByteArrayOutputStream()
        tiff.write(if (bigEndian) byteArrayOf(0x4D, 0x4D, 0x00, 0x2A) else byteArrayOf(0x49, 0x49, 0x2A, 0x00))
        tiff.write(u32(8))

        val makeBytes = JpegUtil.utf8("Apple\u0000")
        val dtBytes = JpegUtil.utf8("2026:12:29 10:20:30\u0000")
        val makerNote = ByteArray(makerNoteSize) { (0x41 + (it % 26)).toByte() }
        val commentBytes = existingComment?.let { JpegUtil.concat(JpegUtil.utf8("ASCII\u0000\u0000\u0000"), JpegUtil.utf8(it)) }

        val ifd0Count = if (includeExifIfd) 3 else 2
        val ifd0Size = 2 + ifd0Count * 12 + 4
        var cursor = 8 + ifd0Size

        val makeOff = cursor; cursor += makeBytes.size

        var exifIfdOff = 0
        var dtOff = 0
        var makerOff = 0
        var commentOff = 0
        if (includeExifIfd) {
            exifIfdOff = cursor
            val exifCount = 2 + (if (commentBytes != null) 1 else 0)
            cursor += 2 + exifCount * 12 + 4
            dtOff = cursor; cursor += dtBytes.size
            makerOff = cursor; cursor += makerNote.size
            if (commentBytes != null) {
                commentOff = cursor; cursor += commentBytes.size
            }
        }

        // 写 IFD0 (按 tag 升序: 0x010F Make, 0x0112 Orientation, 0x8769 ExifOffset)
        tiff.write(u16(ifd0Count))
        tiff.write(u16(0x010F)); tiff.write(u16(2)); tiff.write(u32(makeBytes.size)); tiff.write(u32(makeOff))
        tiff.write(u16(0x0112)); tiff.write(u16(3)); tiff.write(u32(1)); tiff.write(shortInline(orientation))
        if (includeExifIfd) {
            tiff.write(u16(0x8769)); tiff.write(u16(4)); tiff.write(u32(1)); tiff.write(u32(exifIfdOff))
        }
        tiff.write(u32(0)) // next IFD
        tiff.write(makeBytes)

        if (includeExifIfd) {
            val exifCount = 2 + (if (commentBytes != null) 1 else 0)
            tiff.write(u16(exifCount))
            // 0x9003 DateTimeOriginal
            tiff.write(u16(0x9003)); tiff.write(u16(2)); tiff.write(u32(dtBytes.size)); tiff.write(u32(dtOff))
            // 0x927C MakerNote
            tiff.write(u16(0x927C)); tiff.write(u16(7)); tiff.write(u32(makerNote.size)); tiff.write(u32(makerOff))
            if (commentBytes != null) {
                tiff.write(u16(0x9286)); tiff.write(u16(7)); tiff.write(u32(commentBytes.size)); tiff.write(u32(commentOff))
            }
            tiff.write(u32(0))
            tiff.write(dtBytes)
            tiff.write(makerNote)
            if (commentBytes != null) tiff.write(commentBytes)
        }

        return seg(0xE1, JpegUtil.concat(JpegUtil.utf8("Exif\u0000\u0000"), tiff.toByteArray()))
    }

    /** 构造带 iPhone Display P3 ICC + 大端 EXIF Orientation 的完整 JPEG。 */
    private fun fakeIphoneJpeg(
        bigEndian: Boolean = true,
        orientation: Int = 6,
        includeExifIfd: Boolean = true,
        existingComment: String? = null,
        makerNoteSize: Int = 32
    ): ByteArray {
        val app0 = seg(0xE0, JpegUtil.utf8("JFIF\u0000\u0001\u0001\u0000\u0000\u0001\u0000\u0001\u0000\u0000"))
        val exif = buildRealExifSegment(bigEndian, orientation, includeExifIfd, existingComment, makerNoteSize)
        val icc = seg(0xE2, JpegUtil.utf8("ICC_PROFILE\u0000\u0001\u0001Display P3"))
        val sos = seg(0xDA, byteArrayOf(1, 1, 0, 0, 0x3F, 0x00))
        val scan = byteArrayOf(0x12, 0x34, 0xFF.toByte(), 0x00, 0x78.toByte())
        val eoi = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        return JpegUtil.concat(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), app0, exif, icc, sos, scan, eoi)
    }

    /** 构造伪 MP4：ftyp + moov + mdat（可选择把 moov 放在 mdat 之后，模拟 iPhone MOV）。 */
    private fun fakeMp4(size: Int = 4096, codecFourcc: String = "avc1", moovAtEnd: Boolean = false): ByteArray {
        val ftyp = JpegUtil.concat(
            JpegUtil.u32be(24), JpegUtil.utf8("ftyp"), JpegUtil.utf8("mp42"),
            JpegUtil.u32be(0), JpegUtil.utf8("mp42isom")
        )
        val moovBody = JpegUtil.concat(JpegUtil.utf8("moov"), JpegUtil.utf8(codecFourcc))
        val moov = JpegUtil.concat(JpegUtil.u32be(4 + moovBody.size.toLong()), moovBody)
        val mdatBody = ByteArray((size - ftyp.size - moov.size).coerceAtLeast(64)) { (it % 251).toByte() }
        val mdat = JpegUtil.concat(JpegUtil.u32be(8 + mdatBody.size.toLong()), JpegUtil.utf8("mdat"), mdatBody)
        return if (moovAtEnd) JpegUtil.concat(ftyp, mdat, moov) else JpegUtil.concat(ftyp, moov, mdat)
    }

    private fun fakeGoogleMotionPhoto(): ByteArray {
        val jpeg = fakeJpeg()
        val video = fakeMp4()
        val xmp = XmpUtil.buildXmpApp1(XmpUtil.buildGoogleXmpPacket(video.size.toLong(), tsUs = 1234567L))
        val ins = JpegUtil.findInsertionPoint(jpeg)
        val withXmp = JpegUtil.concat(jpeg.copyOfRange(0, ins), xmp, jpeg.copyOfRange(ins, jpeg.size))
        return JpegUtil.concat(withXmp, video)
    }

    private fun String.utf8Bytes(): ByteArray = JpegUtil.utf8(this)

    @Test
    fun detectGoogleMotionPhoto() {
        val bytes = fakeGoogleMotionPhoto()
        val r = MotionPhotoParser(bytes).parse()
        assertEquals(MotionPhotoParser.Format.GOOGLE, r.format)
        assertNotNull(r.videoBytes)
        assertTrue(r.videoBytes!!.isNotEmpty())
        assertEquals("H.264", r.videoCodecHint)
        assertEquals(1234567L, r.presentationTimestampUs)
    }

    @Test
    fun googleToOppoLayout() {
        val src = fakeGoogleMotionPhoto()
        val parsed = MotionPhotoParser(src).parse()
        val out = MotionPhotoConverter.toOppoLive2(parsed.coverJpeg, parsed.videoBytes!!, parsed.presentationTimestampUs)

        assertEquals(0xFF, out[0].toInt() and 0xFF)
        assertEquals(0xD8, out[1].toInt() and 0xFF)
        assertTrue(JpegUtil.indexOf(out, "Oplus_8388608".utf8Bytes(), 0) > 0)

        val apps = JpegUtil.scanAppSegments(out)
        val xmpBodies = apps.filter { it.first == 0xE1 && JpegUtil.startsWith(it.second, JpegUtil.utf8(XmpUtil.XMP_NS)) }
        assertTrue(xmpBodies.isNotEmpty())
        val xmpStr = String(xmpBodies[0].second, Charsets.UTF_8)
        assertTrue(xmpStr.contains("OLivePhotoVersion=\"2\""))
        assertTrue(xmpStr.contains("OpCamera:MotionPhotoOwner=\"oplus\""))
        assertTrue(xmpStr.contains("MotionPhoto=\"1\""))
        assertTrue(xmpStr.contains("MotionPhotoPresentationTimestampUs=\"1234567\""))
        assertTrue(apps.any { it.first == 0xE2 && JpegUtil.startsWith(it.second, JpegUtil.utf8("MPF\u0000")) })

        val tail = out.copyOfRange(out.size - parsed.videoBytes!!.size, out.size)
        assertArrayEquals(parsed.videoBytes, tail)
    }

    @Test
    fun iphoneBigEndianOrientationAndIccPreservedToOppoAndGoogle() {
        val cover = fakeIphoneJpeg(bigEndian = true, orientation = 6, includeExifIfd = true)
        val video = fakeMp4(codecFourcc = "hvc1", moovAtEnd = true)

        val oppo = MotionPhotoConverter.toOppoLive2(cover, video, tsUs = 500000L)
        assertEquals("必须保留 iPhone 大端 EXIF Orientation=6", 6, ExifUtil.readOrientation(oppo))
        assertTrue(JpegUtil.indexOf(oppo, "Oplus_8388608".utf8Bytes(), 0) > 0)
        assertTrue("必须保留原拍摄时间", JpegUtil.indexOf(oppo, "2026:12:29 10:20:30".utf8Bytes(), 0) > 0)
        assertTrue("必须保留 Apple 机型信息", JpegUtil.indexOf(oppo, "Apple".utf8Bytes(), 0) > 0)
        assertTrue("必须保留 Display P3 ICC", JpegUtil.indexOf(oppo, "ICC_PROFILE".utf8Bytes(), 0) > 0)

        val parsedOppo = MotionPhotoParser(oppo).parse()
        assertEquals(MotionPhotoParser.Format.OPPO, parsedOppo.format)
        assertEquals("HEVC", parsedOppo.videoCodecHint)
        assertEquals(6, parsedOppo.exifOrientation)
        assertEquals(500000L, parsedOppo.presentationTimestampUs)
        assertArrayEquals(video, parsedOppo.videoBytes)

        // 反向转回 Google 也应保留 Orientation=6 与 ICC，并清除 Oplus UserComment
        val google = MotionPhotoConverter.toGoogleMotionPhoto(parsedOppo.coverJpeg, parsedOppo.videoBytes!!, parsedOppo.presentationTimestampUs)
        assertEquals(6, ExifUtil.readOrientation(google))
        assertTrue(JpegUtil.indexOf(google, "ICC_PROFILE".utf8Bytes(), 0) > 0)
        assertEquals(-1, JpegUtil.indexOf(google, "Oplus_8388608".utf8Bytes(), 0))
    }

    @Test
    fun exifPatchingCoversAllEndianAndEdgeCases() {
        // 1) 小端 II 且无 ExifIFD，Orientation=3
        val noExifIfd = fakeIphoneJpeg(bigEndian = false, orientation = 3, includeExifIfd = false)
        val out1 = MotionPhotoConverter.toOppoLive2(noExifIfd, fakeMp4())
        assertEquals(3, ExifUtil.readOrientation(out1))
        assertTrue(JpegUtil.indexOf(out1, "Oplus_8388608".utf8Bytes(), 0) > 0)

        // 2) 大端 MM 且已有旧 UserComment，Orientation=8
        val withOldComment = fakeIphoneJpeg(bigEndian = true, orientation = 8, includeExifIfd = true, existingComment = "OldComment")
        val out2 = MotionPhotoConverter.toOppoLive2(withOldComment, fakeMp4())
        assertEquals(8, ExifUtil.readOrientation(out2))
        assertTrue(JpegUtil.indexOf(out2, "Oplus_8388608".utf8Bytes(), 0) > 0)

        // 3) 超大 EXIF (>65KB MakerNote) 触发紧凑重建降级，仍需保留 Orientation=6
        val hugeExif = fakeIphoneJpeg(bigEndian = true, orientation = 6, includeExifIfd = true, makerNoteSize = 65400)
        val out3 = MotionPhotoConverter.toOppoLive2(hugeExif, fakeMp4())
        assertEquals(6, ExifUtil.readOrientation(out3))
        assertTrue(JpegUtil.indexOf(out3, "Oplus_8388608".utf8Bytes(), 0) > 0)
    }

    @Test
    fun oppoDetectedAfterConvert() {
        val src = fakeGoogleMotionPhoto()
        val parsed = MotionPhotoParser(src).parse()
        val oppo = MotionPhotoConverter.toOppoLive2(parsed.coverJpeg, parsed.videoBytes!!)
        val r = MotionPhotoParser(oppo).parse()
        assertEquals(MotionPhotoParser.Format.OPPO, r.format)
        assertArrayEquals(parsed.videoBytes, r.videoBytes)
    }

    @Test
    fun oppoToGoogleRoundTrip() {
        val src = fakeGoogleMotionPhoto()
        val parsed = MotionPhotoParser(src).parse()
        val video = parsed.videoBytes!!
        val oppo = MotionPhotoConverter.toOppoLive2(parsed.coverJpeg, video)
        val oppoParsed = MotionPhotoParser(oppo).parse()
        val video2 = oppoParsed.videoBytes!!

        val google = MotionPhotoConverter.toGoogleMotionPhoto(oppoParsed.coverJpeg, video2)
        val apps = JpegUtil.scanAppSegments(google)
        val xmpBodies = apps.filter { it.first == 0xE1 && JpegUtil.startsWith(it.second, JpegUtil.utf8(XmpUtil.XMP_NS)) }
        assertTrue(xmpBodies.isNotEmpty())
        val xmpStr = String(xmpBodies[0].second, Charsets.UTF_8)
        assertTrue(xmpStr.contains("GCamera:MicroVideo=\"1\""))
        assertTrue(xmpStr.contains("GCamera:MicroVideoOffset=\"${video.size}\""))
        val tail = google.copyOfRange(google.size - video.size, google.size)
        assertArrayEquals(video, tail)

        val r = MotionPhotoParser(google).parse()
        assertEquals(MotionPhotoParser.Format.GOOGLE, r.format)
    }

    @Test
    fun plainJpegRejected() {
        val jpeg = fakeJpeg()
        val r = MotionPhotoParser(jpeg).parse()
        assertEquals(MotionPhotoParser.Format.PLAIN_JPEG, r.format)
        assertTrue(r.videoBytes == null)
    }

    @Test
    fun detectSamsungMotionPhoto() {
        val jpeg = fakeJpeg()
        val video = fakeMp4()
        val xmpPacket = "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
                "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n" +
                " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n" +
                "  <rdf:Description rdf:about=\"\"\n" +
                "    xmlns:SamsungCamera=\"http://ns.samsung.com/photos/1.0/camera/\"\n" +
                "    xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\"\n" +
                "    SamsungCamera:MotionPhoto=\"1\"\n" +
                "    SamsungCamera:MotionPhotoVersion=\"1\"\n" +
                "    SamsungCamera:MotionPhotoOffset=\"${video.size}\"\n" +
                "    GCamera:MotionPhoto=\"1\"/>\n" +
                " </rdf:RDF>\n" +
                "</x:xmpmeta>\n" +
                "<?xpacket end=\"w\"?>"
        val xmp = XmpUtil.buildXmpApp1(xmpPacket)
        val ins = JpegUtil.findInsertionPoint(jpeg)
        val withXmp = JpegUtil.concat(jpeg.copyOfRange(0, ins), xmp, jpeg.copyOfRange(ins, jpeg.size))
        val bytes = JpegUtil.concat(withXmp, video)

        val r = MotionPhotoParser(bytes).parse()
        assertEquals(MotionPhotoParser.Format.SAMSUNG, r.format)
        assertNotNull(r.videoBytes)
        assertArrayEquals(video, r.videoBytes)
    }

    @Test
    fun detectSamsungSefMotionPhotoDataMarker() {
        val jpeg = fakeIphoneJpeg(bigEndian = true, orientation = 6)
        val video = fakeMp4(codecFourcc = "avc1")
        val sefPrefix = JpegUtil.utf8("SEFH\u0001\u0000SEFT\u0000MotionPhoto_Data")
        val bytes = JpegUtil.concat(jpeg, sefPrefix, video)

        val r = MotionPhotoParser(bytes).parse()
        assertEquals(MotionPhotoParser.Format.SAMSUNG, r.format)
        assertArrayEquals(video, r.videoBytes)

        val oppo = MotionPhotoConverter.toOppoLive2(r.coverJpeg, r.videoBytes!!)
        assertEquals(6, ExifUtil.readOrientation(oppo))
        assertEquals(-1, JpegUtil.indexOf(oppo, "MotionPhoto_Data".utf8Bytes(), 0))
    }

    @Test
    fun detectUltraHdrContainerWithAttributesAndGainMap() {
        val jpeg = fakeJpeg()
        val gainMap = ByteArray(512) { 0x55 }
        val video = fakeMp4()
        val xmpPacket = """<?xpacket begin="﻿" id="W5M0MpCehiHzreSzNTczkc9d"?>
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
             <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
                xmlns:Container="http://ns.google.com/photos/1.0/container/"
                xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
                GCamera:MotionPhoto="1"
                GCamera:MotionPhotoVersion="1">
               <Container:Directory>
                <rdf:Seq>
                 <rdf:li rdf:parseType="Resource">
                  <Container:Item Item:Semantic="Primary" Item:Mime="image/jpeg"/>
                 </rdf:li>
                 <rdf:li rdf:parseType="Resource">
                  <Container:Item Item:Length="${video.size}" Item:Semantic="MotionPhoto" Item:Mime="video/mp4"/>
                 </rdf:li>
                 <rdf:li rdf:parseType="Resource">
                  <Container:Item Item:Mime="image/jpeg" Item:Semantic="GainMap" Item:Length="${gainMap.size}"/>
                 </rdf:li>
                </rdf:Seq>
               </Container:Directory>
              </rdf:Description>
             </rdf:RDF>
            </x:xmpmeta>
            <?xpacket end="w"?>"""
        val xmp = XmpUtil.buildXmpApp1(xmpPacket)
        val ins = JpegUtil.findInsertionPoint(jpeg)
        val withXmp = JpegUtil.concat(jpeg.copyOfRange(0, ins), xmp, jpeg.copyOfRange(ins, jpeg.size))
        val bytes = JpegUtil.concat(withXmp, video, gainMap)

        val r = MotionPhotoParser(bytes).parse()
        assertEquals(MotionPhotoParser.Format.GOOGLE, r.format)
        assertArrayEquals(video, r.videoBytes)
    }

    @Test
    fun parseMpfEntriesCorrectly() {
        val mpfSeg = MpfUtil.buildMpfSegment(123456L)
        val body = mpfSeg.copyOfRange(4, mpfSeg.size)
        val entries = MpfUtil.parseMpfSegments(listOf(body))
        assertEquals(1, entries.size)
        assertEquals(123456L, entries[0].size)
        assertEquals(0x00030000L, entries[0].attribute)
    }

    @Test
    fun detectHeifIrotAndHeicStillFormat() {
        val ftyp = JpegUtil.concat(JpegUtil.u32be(24), JpegUtil.utf8("ftyp"), JpegUtil.utf8("heic"), JpegUtil.u32be(0), JpegUtil.utf8("mif1heic"))
        val irot90 = JpegUtil.concat(JpegUtil.u32be(9), JpegUtil.utf8("irot"), byteArrayOf(3))
        val irot0 = JpegUtil.concat(JpegUtil.u32be(9), JpegUtil.utf8("irot"), byteArrayOf(0))

        assertTrue(CoverTranscoder.hasHeifTransformInBytes(JpegUtil.concat(ftyp, irot90)))
        assertFalse(CoverTranscoder.hasHeifTransformInBytes(JpegUtil.concat(ftyp, irot0)))

        val heicParsed = MotionPhotoParser(JpegUtil.concat(ftyp, irot90)).parse()
        assertEquals(MotionPhotoParser.Format.HEIC_STILL, heicParsed.format)
        assertTrue(heicParsed.videoBytes == null)
    }

    @Test
    fun realSampleEndToEndStreamingAndByteArray() {
        val res = File("src/test/resources/sample_google_motion.jpg")
        assertTrue("样本缺失：$res", res.exists())
        val bytes = res.readBytes()

        val r = MotionPhotoParser(bytes).parse()
        assertEquals(MotionPhotoParser.Format.GOOGLE, r.format)
        val video = r.videoBytes ?: throw AssertionError("未提取到视频")
        assertTrue(video.size > 300000)

        val oppo = MotionPhotoConverter.toOppoLive2(r.coverJpeg, video)
        val google = MotionPhotoConverter.toGoogleMotionPhoto(r.coverJpeg, video)

        val outDir = File("build/test-output").apply { mkdirs() }
        File(outDir, "oppo_live.jpg").writeBytes(oppo)
        File(outDir, "google_motion.jpg").writeBytes(google)

        // 流式解析与流式写入校验
        val fileParsed = MotionPhotoParser.parseFile(res)
        assertEquals(MotionPhotoParser.Format.GOOGLE, fileParsed.format)
        assertEquals(video.size.toLong(), fileParsed.videoLength)
        val streamedOut = File(outDir, "oppo_streamed.jpg")
        MotionPhotoConverter.writeOppoLive2(r.coverJpeg, res, fileParsed.videoStart, fileParsed.videoLength, streamedOut)
        assertArrayEquals(oppo, streamedOut.readBytes())

        assertEquals(MotionPhotoParser.Format.OPPO, MotionPhotoParser(oppo).parse().format)
        val g2 = MotionPhotoParser(google).parse()
        assertEquals(MotionPhotoParser.Format.GOOGLE, g2.format)
        assertArrayEquals(video, g2.videoBytes)
    }
}
