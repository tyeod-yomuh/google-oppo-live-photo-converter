package com.sbbey.motionphoto

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * 视频容器检查与无损重封装工具：
 * - 对 iPhone Live Photo 配对的 QuickTime (.MOV, ftypqt  ) 或包含 Apple timed-metadata 轨的视频，
 *   使用系统 MediaExtractor + MediaMuxer 在不重编码的情况下无损重封装为标准 MP4，
 *   保留视频旋转角度 (KEY_ROTATION) 与 AAC 音频轨，剔除不兼容的元数据轨，提升 OPPO 相册兼容性并节省体积。
 * - 已是标准 MP4 且无异常轨道时直接零拷贝透传。
 */
object VideoRemuxer {

    data class VideoPrepResult(
        val file: File,
        val offset: Long,
        val length: Long,
        val wasRemuxed: Boolean,
        val codecHint: String?,
        val durationMs: Long
    )

    fun isQuickTimeContainer(file: File, offset: Long = 0L): Boolean {
        if (file.length() - offset < 12) return false
        val head = ByteArray(12)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(head)
        }
        return head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
                head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte() &&
                head[8] == 'q'.code.toByte() && head[9] == 't'.code.toByte()
    }

    /** 检查独立视频文件并在必要时无损重封装为标准 MP4（不触发任何转码）。 */
    fun prepareStandaloneVideo(sourceFile: File, workDir: File): VideoPrepResult {
        val (codec, durationMs) = probeVideoInfo(sourceFile)
        if (!isQuickTimeContainer(sourceFile)) {
            return VideoPrepResult(sourceFile, 0L, sourceFile.length(), false, codec, durationMs)
        }

        val remuxedFile = File(workDir, "video_remuxed.mp4")
        val ok = try { remuxToMp4(sourceFile, remuxedFile, includeAudio = true) } catch (_: Throwable) { false } ||
                try { remuxToMp4(sourceFile, remuxedFile, includeAudio = false) } catch (_: Throwable) { false }

        return if (ok && remuxedFile.exists() && remuxedFile.length() > 128L) {
            VideoPrepResult(remuxedFile, 0L, remuxedFile.length(), true, codec, durationMs)
        } else {
            remuxedFile.delete()
            VideoPrepResult(sourceFile, 0L, sourceFile.length(), false, codec, durationMs)
        }
    }

    fun probeVideoInfo(file: File): Pair<String?, Long> {
        var codec: String? = null
        var durationMs = 0L
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    val lower = mime.lowercase(java.util.Locale.ROOT)
                    codec = when {
                        lower.contains("hevc") || lower.contains("h265") -> "HEVC"
                        lower.contains("avc") || lower.contains("h264") -> "H.264"
                        else -> (if (mime.startsWith("video/")) mime.substring(6) else mime).uppercase(java.util.Locale.ROOT)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    break
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { extractor.release() } catch (_: Throwable) {}
        }
        if (durationMs <= 0L) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                durationMs = JpegUtil.parseLongOrNull(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) ?: 0L
            } catch (_: Throwable) {
            } finally {
                try { retriever.release() } catch (_: Throwable) {}
            }
        }
        return codec to durationMs
    }

    private fun remuxToMp4(src: File, dst: File, includeAudio: Boolean): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(src.absolutePath)
            muxer = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackMap = HashMap<Int, Int>()
            var maxBufferSize = 1024 * 1024
            var hasVideo = false
            var rotationHint = 0

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val keep = when {
                    mime.startsWith("video/") -> {
                        hasVideo = true
                        if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                            rotationHint = format.getInteger(MediaFormat.KEY_ROTATION)
                        }
                        true
                    }
                    includeAudio && (mime == MediaFormat.MIMETYPE_AUDIO_AAC || mime.startsWith("audio/mp4")) -> true
                    else -> false
                }
                if (keep) {
                    val dstIdx = muxer.addTrack(format)
                    trackMap[i] = dstIdx
                    extractor.selectTrack(i)
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        val s = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                        if (s > maxBufferSize) maxBufferSize = s
                    }
                }
            }
            if (!hasVideo || trackMap.isEmpty()) return false
            if (rotationHint != 0) muxer.setOrientationHint(rotationHint)

            muxer.start()
            started = true

            val buffer = ByteBuffer.allocateDirect(maxBufferSize)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = trackMap[srcTrack]
                if (dstTrack != null) {
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                    val sFlags = extractor.sampleFlags
                    var cFlags = 0
                    if ((sFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        cFlags = cFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    }
                    if ((sFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                        cFlags = cFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                    }
                    info.flags = cFlags
                    muxer.writeSampleData(dstTrack, buffer, info)
                }
                extractor.advance()
            }
            return true
        } finally {
            try {
                if (started) muxer?.stop()
                muxer?.release()
            } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }
}
