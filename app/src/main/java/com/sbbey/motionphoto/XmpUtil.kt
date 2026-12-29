package com.sbbey.motionphoto

/**
 * XMP 包构造 + 解析：
 * - 兼容属性写法（Name="value" / Name='value'）与子元素写法（<Name>value</Name>）
 * - 兼容 Container:Item 属性式、元素式及任意字段顺序（覆盖 Google / 三星 / 小米 / OPPO / UltraHDR 多项容器）
 */
object XmpUtil {

    const val XMP_NS = "http://ns.adobe.com/xap/1.0/\u0000"

    data class ContainerItem(
        val mime: String,
        val semantic: String,
        val length: Long,
        val padding: Long = 0L
    )

    /** 构造 OPPO Live2 所需 XMP 包（GCamera + OpCamera + Container Directory）。 */
    fun buildOppoXmpPacket(videoLength: Long, tsUs: Long = 0L): String {
        val safeTs = tsUs.coerceAtLeast(0L)
        return "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
                "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"google-oppo-live-photo-converter\">\n" +
                " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n" +
                "  <rdf:Description rdf:about=\"\"\n" +
                "    xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\"\n" +
                "    xmlns:OpCamera=\"http://ns.oplus.com/photos/1.0/camera/\"\n" +
                "    xmlns:Container=\"http://ns.google.com/photos/1.0/container/\"\n" +
                "    xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"\n" +
                "    GCamera:MotionPhoto=\"1\"\n" +
                "    GCamera:MotionPhotoVersion=\"1\"\n" +
                "    GCamera:MotionPhotoPresentationTimestampUs=\"$safeTs\"\n" +
                "    OpCamera:MotionPhotoPrimaryPresentationTimestampUs=\"$safeTs\"\n" +
                "    OpCamera:MotionPhotoOwner=\"oplus\"\n" +
                "    OpCamera:OLivePhotoVersion=\"2\"\n" +
                "    OpCamera:VideoLength=\"$videoLength\"\n" +
                "    OpCamera:MotionPhotoFeatureFlag=\"1\">\n" +
                "   <Container:Directory>\n" +
                "    <rdf:Seq>\n" +
                "     <rdf:li rdf:parseType=\"Resource\">\n" +
                "      <Container:Item rdf:parseType=\"Resource\">\n" +
                "       <Item:Mime>image/jpeg</Item:Mime>\n" +
                "       <Item:Semantic>Primary</Item:Semantic>\n" +
                "       <Item:Length>0</Item:Length>\n" +
                "       <Item:Padding>0</Item:Padding>\n" +
                "      </Container:Item>\n" +
                "     </rdf:li>\n" +
                "     <rdf:li rdf:parseType=\"Resource\">\n" +
                "      <Container:Item rdf:parseType=\"Resource\">\n" +
                "       <Item:Mime>video/mp4</Item:Mime>\n" +
                "       <Item:Semantic>MotionPhoto</Item:Semantic>\n" +
                "       <Item:Length>$videoLength</Item:Length>\n" +
                "       <Item:Padding>0</Item:Padding>\n" +
                "      </Container:Item>\n" +
                "     </rdf:li>\n" +
                "    </rdf:Seq>\n" +
                "   </Container:Directory>\n" +
                "  </rdf:Description>\n" +
                " </rdf:RDF>\n" +
                "</x:xmpmeta>\n" +
                "<?xpacket end=\"w\"?>"
    }

    /** 构造 Google Motion Photo（MicroVideo + GCamera MotionPhoto 1.0 双兼容尾插式）XMP 包。 */
    fun buildGoogleXmpPacket(videoLength: Long, tsUs: Long = 0L): String {
        val safeTs = tsUs.coerceAtLeast(0L)
        return "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
                "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"google-oppo-live-photo-converter\">\n" +
                " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n" +
                "  <rdf:Description rdf:about=\"\"\n" +
                "    xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\"\n" +
                "    xmlns:Container=\"http://ns.google.com/photos/1.0/container/\"\n" +
                "    xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"\n" +
                "    GCamera:MotionPhoto=\"1\"\n" +
                "    GCamera:MotionPhotoVersion=\"1\"\n" +
                "    GCamera:MotionPhotoPresentationTimestampUs=\"$safeTs\"\n" +
                "    GCamera:MicroVideo=\"1\"\n" +
                "    GCamera:MicroVideoVersion=\"1\"\n" +
                "    GCamera:MicroVideoOffset=\"$videoLength\"\n" +
                "    GCamera:MicroVideoPresentationTimestampUs=\"$safeTs\">\n" +
                "   <Container:Directory>\n" +
                "    <rdf:Seq>\n" +
                "     <rdf:li rdf:parseType=\"Resource\">\n" +
                "      <Container:Item rdf:parseType=\"Resource\">\n" +
                "       <Item:Mime>image/jpeg</Item:Mime>\n" +
                "       <Item:Semantic>Primary</Item:Semantic>\n" +
                "       <Item:Length>0</Item:Length>\n" +
                "       <Item:Padding>0</Item:Padding>\n" +
                "      </Container:Item>\n" +
                "     </rdf:li>\n" +
                "     <rdf:li rdf:parseType=\"Resource\">\n" +
                "      <Container:Item rdf:parseType=\"Resource\">\n" +
                "       <Item:Mime>video/mp4</Item:Mime>\n" +
                "       <Item:Semantic>MotionPhoto</Item:Semantic>\n" +
                "       <Item:Length>$videoLength</Item:Length>\n" +
                "       <Item:Padding>0</Item:Padding>\n" +
                "      </Container:Item>\n" +
                "     </rdf:li>\n" +
                "    </rdf:Seq>\n" +
                "   </Container:Directory>\n" +
                "  </rdf:Description>\n" +
                " </rdf:RDF>\n" +
                "</x:xmpmeta>\n" +
                "<?xpacket end=\"w\"?>"
    }

    /** 构造 XMP 的 APP1 段（含 XMP 命名空间头）。 */
    fun buildXmpApp1(xmp: String): ByteArray {
        val body = JpegUtil.concat(JpegUtil.utf8(XMP_NS), JpegUtil.utf8(xmp))
        if (body.size > 65533) throw IllegalArgumentException("XMP 包超过 APP1 上限")
        val segLen = body.size + 2
        return JpegUtil.concat(byteArrayOf(0xFF.toByte(), 0xE1.toByte()), JpegUtil.u16be(segLen), body)
    }

    /** 从 XMP 文本提取属性或子元素的值（兼容 Name="val"、Name='val' 及 <Name>val</Name>）。 */
    fun attr(xmp: String, name: String): String? {
        val escaped = Regex.escape(name)
        val attrDouble = Regex("""(?:^|[\s<])$escaped\s*=\s*"([^"]*)"""")
        attrDouble.find(xmp)?.groupValues?.get(1)?.let { return it }
        val attrSingle = Regex("""(?:^|[\s<])$escaped\s*=\s*'([^']*)'""")
        attrSingle.find(xmp)?.groupValues?.get(1)?.let { return it }
        val elemRe = Regex("""<$escaped(?:\s[^>]*)?>([^<]*)</$escaped>""")
        return elemRe.find(xmp)?.groupValues?.get(1)?.trim()
    }

    /**
     * 解析 Container:Directory / GContainer:Directory 里的有序条目列表。
     * 兼容元素写法与属性写法，且不依赖字段顺序。
     */
    fun parseContainerDirectory(xmp: String): List<ContainerItem> {
        val out = mutableListOf<ContainerItem>()
        val blockRe = Regex(
            """<(?:Container|GContainer):Item\b([^>]*?)(?:/>|>(.*?)</(?:Container|GContainer):Item>)""",
            RegexOption.DOT_MATCHES_ALL
        )
        for (m in blockRe.findAll(xmp)) {
            val attrs = m.groupValues[1]
            val body = m.groupValues[2]
            val combined = "$attrs $body"
            val semantic = extractItemField(combined, "Semantic") ?: ""
            val mime = extractItemField(combined, "Mime") ?: ""
            val length = extractItemField(combined, "Length")?.toLongOrNull() ?: 0L
            val padding = extractItemField(combined, "Padding")?.toLongOrNull() ?: 0L
            if (semantic.isNotEmpty() || mime.isNotEmpty() || length > 0L) {
                out += ContainerItem(mime, semantic, length, padding)
            }
        }
        return out
    }

    private fun extractItemField(fragment: String, field: String): String? {
        val re = Regex(
            """(?:Item|GContainerItem):$field\s*=\s*["']([^"']*)["']|<(?:Item|GContainerItem):$field>([^<]*)</(?:Item|GContainerItem):$field>"""
        )
        val m = re.find(fragment) ?: return null
        return m.groupValues[1].ifEmpty { m.groupValues[2].trim() }
    }

    /** 兼容旧 API：返回 Semantic 与 Length 配对列表。 */
    fun containerItems(xmp: String): List<Pair<String, Long>> =
        parseContainerDirectory(xmp).map { it.semantic to it.length }

    /**
     * 根据 Container:Directory 计算 MotionPhoto 视频条目在总文件中的 (距离文件尾的字节偏移, 视频长度)。
     * 支持 GainMap 与 MotionPhoto 并存、Padding > 0 等规范布局。
     */
    fun findMotionPhotoTailSpan(xmp: String): Pair<Long, Long>? {
        val items = parseContainerDirectory(xmp)
        val idx = items.indexOfFirst {
            it.semantic.equals("MotionPhoto", ignoreCase = true) ||
                    (it.semantic.isEmpty() && it.mime.startsWith("video/", ignoreCase = true))
        }
        if (idx < 0) return null
        val target = items[idx]
        if (target.length <= 0) return null
        var trailingAfterVideo = target.padding
        for (k in idx + 1 until items.size) {
            trailingAfterVideo += items[k].length + items[k].padding
        }
        val offsetFromEnd = target.length + trailingAfterVideo
        return offsetFromEnd to target.length
    }
}
