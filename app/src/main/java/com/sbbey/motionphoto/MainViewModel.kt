package com.sbbey.motionphoto

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 保存主页状态与单线程后台执行器：
 * 屏幕旋转或从设置页切换主题重建 Activity 时，已加载素材、缩略图、转换结果与日志不会丢失。
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    enum class Mode { CONVERT, MERGE }

    val executor: ExecutorService = Executors.newSingleThreadExecutor()

    var mode: Mode = Mode.CONVERT
    var busy: Boolean = false

    // 模式 1：动态图转换（全流式文件句柄，不把大视频塞进内存）
    var loadedFile: File? = null
    var loadedName: String = ""
    var loadedSize: Long = 0L
    var parseResult: MotionPhotoParser.FileParseResult? = null
    var coverPreview: Bitmap? = null

    // iPhone Live Photo 外挂配对视频
    var pairVideoFile: File? = null
    var pairVideoName: String = ""
    var pairVideoSize: Long = 0L
    var pairVideoCodec: String? = null
    var pairVideoDurationMs: Long = 0L

    // 模式 2：照片 + 视频合成
    var mergePhotoFile: File? = null
    var mergePhotoName: String = ""
    var mergePhotoSize: Long = 0L
    var mergePhotoOrientation: Int = 1
    var mergePhotoPreview: Bitmap? = null

    var mergeVideoFile: File? = null
    var mergeVideoName: String = ""
    var mergeVideoSize: Long = 0L
    var mergeVideoCodec: String? = null
    var mergeVideoDurationMs: Long = 0L

    // 转换结果
    var lastOutputFile: File? = null
    var lastOutputSize: Long = 0L
    var lastOutputIsOppo: Boolean = true
    var savedGalleryUri: String? = null

    val logLines = StringBuilder()

    fun hasConvertVideo(): Boolean {
        val p = parseResult
        return (p != null && p.videoStart > 0L && p.videoLength > 0L) ||
                (pairVideoFile != null && pairVideoSize > 0L)
    }

    fun appendLogLine(line: String) {
        if (logLines.isNotEmpty()) logLines.append('\n')
        logLines.append(line)
        // 限制日志长度防止无限增长
        if (logLines.length > 8000) {
            val cut = logLines.indexOf('\n', logLines.length - 6000)
            if (cut > 0) logLines.delete(0, cut + 1)
        }
    }

    override fun onCleared() {
        super.onCleared()
        executor.shutdownNow()
        coverPreview?.let { if (!it.isRecycled) it.recycle() }
        mergePhotoPreview?.let { if (!it.isRecycled) it.recycle() }
    }
}
