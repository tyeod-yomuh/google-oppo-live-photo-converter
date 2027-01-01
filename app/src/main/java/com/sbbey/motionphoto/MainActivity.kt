package com.sbbey.motionphoto

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private lateinit var vm: MainViewModel

    private lateinit var scrollView: ScrollView
    private lateinit var rootContainer: View
    private lateinit var logView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var formatChip: TextView
    private lateinit var fileInfo: TextView
    private lateinit var fileDetail: TextView
    private lateinit var previewThumbCard: View
    private lateinit var previewThumb: ImageView
    private lateinit var pairHelperRow: View
    private lateinit var btnPickPairVideo: Button
    private lateinit var btnGrantVideoPerm: Button

    private lateinit var btnModeConvert: Button
    private lateinit var btnModeMerge: Button
    private lateinit var btnPick: Button
    private lateinit var btnPickFiles: Button
    private lateinit var btnPickGoogleApi: Button
    private lateinit var btnToOppo: Button
    private lateinit var btnToGoogle: Button
    private lateinit var btnShare: Button
    private lateinit var btnSave: Button
    private lateinit var convertSection: View
    private lateinit var mergeSection: View
    private lateinit var btnMerge: Button
    private lateinit var btnPickPhoto: Button
    private lateinit var btnPickVideo: Button
    private lateinit var photoInfo: TextView
    private lateinit var videoInfo: TextView
    private lateinit var mergeThumbCard: View
    private lateinit var mergeThumb: ImageView

    private var pendingLegacySaveFile: File? = null

    companion object {
        const val GOOGLE_PHOTOS_PACKAGE = "com.google.android.apps.photos"
        private const val REQ_SETTINGS = 101
        private const val REQ_GOOGLE_APP = 102
        private const val REQ_GOOGLE_API = 103
        private const val REQ_PICK_MOTION = 104
        private const val REQ_PICK_FILES = 105
        private const val REQ_PICK_PAIR_VIDEO = 106
        private const val REQ_PICK_MERGE_PHOTO = 107
        private const val REQ_PICK_MERGE_VIDEO = 108
        private const val PERM_READ_VIDEO = 201
        private const val PERM_WRITE_STORAGE = 202
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        @Suppress("DEPRECATION")
        vm = (lastNonConfigurationInstance as? MainViewModel) ?: MainViewModel()

        scrollView = findViewById(R.id.scrollView)
        rootContainer = findViewById(R.id.rootContainer)
        ThemeHelper.applyEdgeToEdge(this, rootContainer)

        logView = findViewById(R.id.logView)
        progress = findViewById(R.id.progress)
        formatChip = findViewById(R.id.formatChip)
        fileInfo = findViewById(R.id.fileInfo)
        fileDetail = findViewById(R.id.fileDetail)
        previewThumbCard = findViewById(R.id.previewThumbCard)
        previewThumb = findViewById(R.id.previewThumb)
        pairHelperRow = findViewById(R.id.pairHelperRow)
        btnPickPairVideo = findViewById(R.id.btnPickPairVideo)
        btnGrantVideoPerm = findViewById(R.id.btnGrantVideoPerm)

        btnModeConvert = findViewById(R.id.btnModeConvert)
        btnModeMerge = findViewById(R.id.btnModeMerge)
        btnPick = findViewById(R.id.btnPick)
        btnPickFiles = findViewById(R.id.btnPickFiles)
        btnPickGoogleApi = findViewById(R.id.btnPickGoogleApi)
        btnToOppo = findViewById(R.id.btnToOppo)
        btnToGoogle = findViewById(R.id.btnToGoogle)
        btnShare = findViewById(R.id.btnShare)
        btnSave = findViewById(R.id.btnSave)
        convertSection = findViewById(R.id.convertSection)
        mergeSection = findViewById(R.id.mergeSection)
        btnMerge = findViewById(R.id.btnMerge)
        btnPickPhoto = findViewById(R.id.btnPickPhoto)
        btnPickVideo = findViewById(R.id.btnPickVideo)
        photoInfo = findViewById(R.id.photoInfo)
        videoInfo = findViewById(R.id.videoInfo)
        mergeThumbCard = findViewById(R.id.mergeThumbCard)
        mergeThumb = findViewById(R.id.mergeThumb)
        previewThumbCard.clipToOutline = true
        mergeThumbCard.clipToOutline = true

        applyStaticButtonStyles()

        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(this, SettingsActivity::class.java), REQ_SETTINGS)
        }

        ThemeHelper.applyLiquidGlass(
            this,
            listOf(
                findViewById(R.id.cardInput),
                findViewById(R.id.cardConvert),
                findViewById(R.id.cardResult)
            ),
            liquidGlassEnabled()
        )

        btnModeConvert.setOnClickListener {
            if (vm.mode != MainViewModel.Mode.CONVERT) {
                vm.mode = MainViewModel.Mode.CONVERT
                renderState()
            }
        }
        btnModeMerge.setOnClickListener {
            if (vm.mode != MainViewModel.Mode.MERGE) {
                vm.mode = MainViewModel.Mode.MERGE
                renderState()
            }
        }

        btnPick.setOnClickListener {
            if (!vm.busy) launchSmartImport()
        }
        btnPickFiles.setOnClickListener {
            if (!vm.busy) launchMultiFilePicker()
        }
        btnPickGoogleApi.setOnClickListener {
            if (!vm.busy) {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(this, GooglePhotosActivity::class.java), REQ_GOOGLE_API)
            }
        }
        btnPickPairVideo.setOnClickListener {
            if (!vm.busy) launchMediaPicker("video/*", REQ_PICK_PAIR_VIDEO)
        }
        btnGrantVideoPerm.setOnClickListener {
            if (!vm.busy) {
                val perm = if (Build.VERSION.SDK_INT >= 33) {
                    Manifest.permission.READ_MEDIA_VIDEO
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
                requestPermissions(arrayOf(perm), PERM_READ_VIDEO)
            }
        }

        btnPickPhoto.setOnClickListener {
            if (!vm.busy) launchMediaPicker("image/*", REQ_PICK_MERGE_PHOTO)
        }
        btnPickVideo.setOnClickListener {
            if (!vm.busy) launchMediaPicker("video/*", REQ_PICK_MERGE_VIDEO)
        }

        btnToOppo.setOnClickListener { if (!vm.busy) convert(toOppo = true) }
        btnToGoogle.setOnClickListener { if (!vm.busy) convert(toOppo = false) }
        btnMerge.setOnClickListener { if (!vm.busy) merge() }

        btnShare.setOnClickListener {
            val f = vm.lastOutputFile ?: return@setOnClickListener
            if (!f.exists()) {
                toast("临时输出文件已清理，请重新转换")
                return@setOnClickListener
            }
            val uri = LocalFileProvider.getUriForFile(this, f)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "分享实况图片"))
        }

        btnSave.setOnClickListener {
            val f = vm.lastOutputFile ?: return@setOnClickListener
            if (!f.exists()) {
                toast("临时输出文件已清理，请重新转换")
                return@setOnClickListener
            }
            if (vm.savedGalleryUri != null) {
                toast("当前结果已保存到相册")
                return@setOnClickListener
            }
            saveOutputWithPermissionCheck(f)
        }

        if (vm.logLines.isEmpty()) {
            log("欢迎使用实况转换器\n支持 iPhone / Google / 三星 / 小米等动态图 → OPPO Live2（完整保留 EXIF 方向与 P3 色彩）\n也可通过系统相册「分享」直接发送到本应用")
            vm.executor.execute { WorkspaceStorage.pruneStaleFiles(applicationContext) }
        }

        renderState()

        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
    }

    @Suppress("DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any = vm

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            vm.clear()
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updateGoogleApiVisibility()
        refreshButtons()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_SETTINGS -> {
                if (resultCode == RESULT_OK) recreate() else updateGoogleApiVisibility()
            }
            REQ_GOOGLE_APP -> {
                if (resultCode == RESULT_OK) {
                    data?.data?.let { uri ->
                        log("已从 Google 相册选择图片")
                        importConvertSingle(uri)
                    }
                }
            }
            REQ_GOOGLE_API -> {
                if (resultCode == RESULT_OK) {
                    val uriStr = data?.getStringExtra(GooglePhotosActivity.RESULT_EXTRA_URI) ?: return
                    importConvertSingle(Uri.parse(uriStr))
                }
            }
            REQ_PICK_MOTION -> {
                val uri = if (resultCode == RESULT_OK) data?.data else null
                if (uri != null) importConvertSingle(uri) else log("已取消选择")
            }
            REQ_PICK_FILES -> {
                if (resultCode != RESULT_OK || data == null) {
                    log("已取消选择")
                    return
                }
                val uris = extractUris(data)
                if (uris.isEmpty()) log("已取消选择") else importMultipleUris(uris)
            }
            REQ_PICK_PAIR_VIDEO -> {
                val uri = if (resultCode == RESULT_OK) data?.data else null
                if (uri != null) loadPairVideoUri(uri) else log("已取消选择配对视频")
            }
            REQ_PICK_MERGE_PHOTO -> {
                val uri = if (resultCode == RESULT_OK) data?.data else null
                if (uri != null) loadMergePhoto(uri) else log("已取消选择照片")
            }
            REQ_PICK_MERGE_VIDEO -> {
                val uri = if (resultCode == RESULT_OK) data?.data else null
                if (uri != null) loadMergeVideo(uri) else log("已取消选择视频")
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            PERM_READ_VIDEO -> {
                if (granted) {
                    log("已获得视频读取权限，正在重新查找同名 .MOV…")
                    retryAutoPairMov()
                } else {
                    log("未授予视频读取权限，可点击「补选配对视频」手动选择 .MOV")
                }
            }
            PERM_WRITE_STORAGE -> {
                val f = pendingLegacySaveFile ?: return
                pendingLegacySaveFile = null
                if (!granted) {
                    toast("未授权公共相册写入权限，将保存到应用相册目录")
                }
                performGallerySave(f, isAuto = false)
            }
        }
    }

    private fun extractUris(data: Intent): List<Uri> {
        val list = ArrayList<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { list.add(it) }
            }
        }
        if (list.isEmpty()) {
            data.data?.let { list.add(it) }
        }
        return list
    }

    private fun launchMediaPicker(mimeType: String, requestCode: Int) {
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = mimeType }.takeIf {
                it.resolveActivity(packageManager) != null
            } ?: Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mimeType
            }
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mimeType
            }
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, requestCode)
    }

    private fun launchMultiFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PICK_FILES)
    }

    private fun applyStaticButtonStyles() {
        val primary = ThemeHelper.resolveThemeColor(this, R.attr.colorPrimary)
        val onPrimary = ThemeHelper.resolveThemeColor(this, R.attr.colorOnPrimary)
        val secCont = ThemeHelper.resolveThemeColor(this, R.attr.colorSecondaryContainer)
        val onSecCont = ThemeHelper.resolveThemeColor(this, R.attr.colorOnSecondaryContainer)

        UiKit.stylePillButton(btnPick, primary, onPrimary, R.drawable.ic_pick, 20, 28f, "导入照片 / 动态图")
        UiKit.stylePillButton(btnPickFiles, secCont, onSecCont, radiusDp = 24f)
        UiKit.stylePillButton(btnPickGoogleApi, secCont, onSecCont, radiusDp = 24f)
        UiKit.stylePillButton(btnPickPairVideo, secCont, onSecCont, radiusDp = 24f)
        UiKit.stylePillButton(btnGrantVideoPerm, secCont, onSecCont, radiusDp = 24f)
        UiKit.stylePillButton(btnPickPhoto, secCont, onSecCont, R.drawable.ic_pick, 18, 24f, "选择照片封面")
        UiKit.stylePillButton(btnPickVideo, secCont, onSecCont, R.drawable.ic_video, 18, 24f, "选择视频")
        UiKit.stylePillButton(btnMerge, primary, onPrimary, R.drawable.ic_combine, 20, 28f, "合成 OPPO Live2 实况图")
        UiKit.stylePillButton(btnShare, secCont, onSecCont, R.drawable.ic_share, 16, 20f, "分享")
    }

    private fun handleIncomingIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    vm.mode = MainViewModel.Mode.CONVERT
                    log("已通过分享接收图片")
                    importConvertSingle(uri)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) {
                    vm.mode = MainViewModel.Mode.CONVERT
                    log("已通过分享接收 ${uris.size} 个文件")
                    importMultipleUris(uris)
                }
            }
        }
    }

    private fun updateGoogleApiVisibility() {
        val clientId = getSharedPreferences(GooglePhotosActivity.PREFS, Context.MODE_PRIVATE)
            .getString(GooglePhotosActivity.KEY_CLIENT_ID, "") ?: ""
        btnPickGoogleApi.visibility = if (clientId.isNotBlank()) View.VISIBLE else View.GONE
    }

    private fun liquidGlassEnabled(): Boolean =
        getSharedPreferences(SettingsActivity.PREFS, Context.MODE_PRIVATE)
            .getBoolean(SettingsActivity.KEY_LIQUID_GLASS, false)

    private fun autoSaveEnabled(): Boolean =
        getSharedPreferences(SettingsActivity.PREFS, Context.MODE_PRIVATE)
            .getBoolean(SettingsActivity.KEY_AUTO_SAVE, false)

    private fun hevcHintEnabled(): Boolean =
        getSharedPreferences(SettingsActivity.PREFS, Context.MODE_PRIVATE)
            .getBoolean(SettingsActivity.KEY_HEVC_HINT, true)

    private fun importSourcePref(): String =
        getSharedPreferences(SettingsActivity.PREFS, Context.MODE_PRIVATE)
            .getString(SettingsActivity.KEY_IMPORT_SOURCE, "auto") ?: "auto"

    private fun launchSmartImport() {
        when (importSourcePref()) {
            "files" -> {
                launchMultiFilePicker()
                return
            }
            "picker" -> {
                log("正在打开系统相册…")
                launchMediaPicker("image/*", REQ_PICK_MOTION)
                return
            }
        }
        val intent = Intent(Intent.ACTION_PICK).apply {
            type = "image/*"
            setPackage(GOOGLE_PHOTOS_PACKAGE)
        }
        if (intent.resolveActivity(packageManager) != null) {
            log("正在打开 Google 相册…")
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_GOOGLE_APP)
                return
            } catch (_: Exception) {
                // 回退系统照片选择器
            }
        }
        log("正在打开系统相册…")
        launchMediaPicker("image/*", REQ_PICK_MOTION)
    }

    private fun importConvertSingle(uri: Uri) {
        setBusy(true)
        vm.pairVideoFile = null
        vm.pairVideoName = ""
        vm.pairVideoSize = 0L
        vm.pairVideoCodec = null
        vm.pairVideoDurationMs = 0L
        log("正在读取并分析文件…")

        runOnBackground {
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            val dest = File(wsDir, "convert_source.bin")
            val size = WorkspaceStorage.copyUriToFile(applicationContext, uri, dest)
            val name = WorkspaceStorage.queryDisplayName(applicationContext, uri) ?: "motion_photo.jpg"
            val parsed = MotionPhotoParser.parseFile(dest)
            val preview = CoverTranscoder.decodePreviewBitmap(dest, maxDim = 640)

            var foundPairFile: File? = null
            var foundPairName = ""
            var foundPairSize = 0L
            var foundPairCodec: String? = null
            var foundPairDur = 0L

            if (parsed.videoStart <= 0L && WorkspaceStorage.hasMediaVideoPermission(applicationContext)) {
                val base = name.substringBeforeLast('.', name)
                val movUri = WorkspaceStorage.findPairingMovUri(applicationContext, base)
                if (movUri != null) {
                    val movDest = File(wsDir, "pair_video.mov")
                    foundPairSize = WorkspaceStorage.copyUriToFile(applicationContext, movUri, movDest)
                    foundPairName = WorkspaceStorage.queryDisplayName(applicationContext, movUri) ?: "$base.MOV"
                    val info = VideoRemuxer.probeVideoInfo(movDest)
                    foundPairCodec = info.first
                    foundPairDur = info.second
                    foundPairFile = movDest
                }
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.coverPreview?.let { if (it !== preview && !it.isRecycled) it.recycle() }
                vm.loadedFile = dest
                vm.loadedName = name
                vm.loadedSize = size
                vm.parseResult = parsed
                vm.coverPreview = preview

                if (foundPairFile != null) {
                    vm.pairVideoFile = foundPairFile
                    vm.pairVideoName = foundPairName
                    vm.pairVideoSize = foundPairSize
                    vm.pairVideoCodec = foundPairCodec
                    vm.pairVideoDurationMs = foundPairDur
                }

                setBusy(false)
                log("已加载：$name（${WorkspaceStorage.formatSize(size)}）")
                parsed.exifOrientation?.takeIf { it != 1 }?.let { ori ->
                    log("检测到 EXIF 方向标记：$ori（转换时将自动保持正确方向）")
                }
                if (parsed.videoStart > 0L) {
                    val hint = parsed.videoCodecHint?.let { " · $it" } ?: ""
                    log("内嵌视频：${WorkspaceStorage.formatSize(parsed.videoLength)}$hint")
                    if (parsed.videoCodecHint == "HEVC" && hevcHintEnabled()) {
                        log("提示：HEVC 视频在部分旧机型相册可能无法播放动画（ColorOS 14+ 正常）")
                    }
                } else if (foundPairFile != null) {
                    log("已自动配对 iPhone 视频：$foundPairName（${WorkspaceStorage.formatSize(foundPairSize)}）")
                } else {
                    val permHint = if (!WorkspaceStorage.hasMediaVideoPermission(this)) {
                        "未检测到内嵌视频；若是 iPhone 实况图，可点击「补选配对视频」或「自动匹配」"
                    } else {
                        "未检测到内嵌视频或同名 .MOV，可点击「补选配对视频」手动配对"
                    }
                    log(permHint)
                }
                renderState()
            }
        }
    }

    private fun importMultipleUris(uris: List<Uri>) {
        if (uris.size == 1) {
            importConvertSingle(uris[0])
            return
        }
        setBusy(true)
        log("正在识别多选文件（共 ${uris.size} 项）…")
        runOnBackground {
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            var imageUri: Uri? = null
            var videoUri: Uri? = null
            for (u in uris) {
                val mime = contentResolver.getType(u)?.lowercase() ?: ""
                val name = (WorkspaceStorage.queryDisplayName(applicationContext, u) ?: "").lowercase()
                when {
                    imageUri == null && (mime.startsWith("image/") ||
                            name.endsWith(".jpg") || name.endsWith(".jpeg") ||
                            name.endsWith(".heic") || name.endsWith(".heif") ||
                            name.endsWith(".png") || name.endsWith(".webp")) -> imageUri = u
                    videoUri == null && (mime.startsWith("video/") ||
                            name.endsWith(".mov") || name.endsWith(".mp4") || name.endsWith(".m4v")) -> videoUri = u
                }
            }
            if (imageUri == null) {
                throw IllegalStateException("所选文件中没有识别到封面图片")
            }

            val imgDest = File(wsDir, "convert_source.bin")
            val imgSize = WorkspaceStorage.copyUriToFile(applicationContext, imageUri, imgDest)
            val imgName = WorkspaceStorage.queryDisplayName(applicationContext, imageUri) ?: "photo.heic"
            val parsed = MotionPhotoParser.parseFile(imgDest)
            val preview = CoverTranscoder.decodePreviewBitmap(imgDest, maxDim = 640)

            var pairDest: File? = null
            var pairName = ""
            var pairSize = 0L
            var pairCodec: String? = null
            var pairDur = 0L
            if (videoUri != null) {
                pairDest = File(wsDir, "pair_video.bin")
                pairSize = WorkspaceStorage.copyUriToFile(applicationContext, videoUri, pairDest)
                pairName = WorkspaceStorage.queryDisplayName(applicationContext, videoUri) ?: "clip.mov"
                val info = VideoRemuxer.probeVideoInfo(pairDest)
                pairCodec = info.first
                pairDur = info.second
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.coverPreview?.let { if (it !== preview && !it.isRecycled) it.recycle() }
                vm.loadedFile = imgDest
                vm.loadedName = imgName
                vm.loadedSize = imgSize
                vm.parseResult = parsed
                vm.coverPreview = preview
                vm.pairVideoFile = pairDest
                vm.pairVideoName = pairName
                vm.pairVideoSize = pairSize
                vm.pairVideoCodec = pairCodec
                vm.pairVideoDurationMs = pairDur
                setBusy(false)
                log("已导入封面：$imgName（${WorkspaceStorage.formatSize(imgSize)}）")
                if (pairDest != null) {
                    log("已配对视频：$pairName（${WorkspaceStorage.formatSize(pairSize)}）")
                }
                renderState()
            }
        }
    }

    private fun loadPairVideoUri(uri: Uri) {
        setBusy(true)
        log("正在读取配对视频…")
        runOnBackground {
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            val dest = File(wsDir, "pair_video.bin")
            val size = WorkspaceStorage.copyUriToFile(applicationContext, uri, dest)
            val name = WorkspaceStorage.queryDisplayName(applicationContext, uri) ?: "pair_video.mov"
            val info = VideoRemuxer.probeVideoInfo(dest)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.pairVideoFile = dest
                vm.pairVideoName = name
                vm.pairVideoSize = size
                vm.pairVideoCodec = info.first
                vm.pairVideoDurationMs = info.second
                setBusy(false)
                log("已配对视频：$name（${WorkspaceStorage.formatSize(size)}）")
                if (info.first == "HEVC" && hevcHintEnabled()) {
                    log("提示：HEVC 视频在部分旧机型相册可能无法播放动画（ColorOS 14+ 正常）")
                }
                renderState()
            }
        }
    }

    private fun retryAutoPairMov() {
        val loadedName = vm.loadedName
        if (loadedName.isBlank()) return
        setBusy(true)
        runOnBackground {
            val base = loadedName.substringBeforeLast('.', loadedName)
            val movUri = WorkspaceStorage.findPairingMovUri(applicationContext, base)
            if (movUri == null) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    log("未在相册找到同名 ${base}.MOV，请点击「补选配对视频」手动选择")
                    renderState()
                }
                return@runOnBackground
            }
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            val dest = File(wsDir, "pair_video.mov")
            val size = WorkspaceStorage.copyUriToFile(applicationContext, movUri, dest)
            val name = WorkspaceStorage.queryDisplayName(applicationContext, movUri) ?: "$base.MOV"
            val info = VideoRemuxer.probeVideoInfo(dest)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.pairVideoFile = dest
                vm.pairVideoName = name
                vm.pairVideoSize = size
                vm.pairVideoCodec = info.first
                vm.pairVideoDurationMs = info.second
                setBusy(false)
                log("自动匹配到配对视频：$name（${WorkspaceStorage.formatSize(size)}）")
                renderState()
            }
        }
    }

    private fun loadMergePhoto(uri: Uri) {
        setBusy(true)
        runOnBackground {
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            val dest = File(wsDir, "merge_photo.bin")
            val size = WorkspaceStorage.copyUriToFile(applicationContext, uri, dest)
            val name = WorkspaceStorage.queryDisplayName(applicationContext, uri) ?: "photo.jpg"
            val preview = CoverTranscoder.decodePreviewBitmap(dest, maxDim = 480)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.mergePhotoPreview?.let { if (it !== preview && !it.isRecycled) it.recycle() }
                vm.mergePhotoFile = dest
                vm.mergePhotoName = name
                vm.mergePhotoSize = size
                vm.mergePhotoPreview = preview
                setBusy(false)
                log("照片封面：$name（${WorkspaceStorage.formatSize(size)}）")
                renderState()
            }
        }
    }

    private fun loadMergeVideo(uri: Uri) {
        setBusy(true)
        runOnBackground {
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            val dest = File(wsDir, "merge_video.bin")
            val size = WorkspaceStorage.copyUriToFile(applicationContext, uri, dest)
            val name = WorkspaceStorage.queryDisplayName(applicationContext, uri) ?: "video.mp4"
            val info = VideoRemuxer.probeVideoInfo(dest)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.mergeVideoFile = dest
                vm.mergeVideoName = name
                vm.mergeVideoSize = size
                vm.mergeVideoCodec = info.first
                vm.mergeVideoDurationMs = info.second
                setBusy(false)
                log("视频：$name（${WorkspaceStorage.formatSize(size)}）")
                if (info.second > 5000L) {
                    log("提示：视频时长 ${(info.second / 1000.0).let { "%.1f".format(it) }} 秒，建议 3 秒内 H.264 动画效果最佳")
                }
                if (info.first == "HEVC" && hevcHintEnabled()) {
                    log("提示：HEVC 视频在部分旧机型相册可能无法播放动画（ColorOS 14+ 正常）")
                }
                renderState()
            }
        }
    }

    private fun convert(toOppo: Boolean) {
        val srcFile = vm.loadedFile ?: return
        val parsed = vm.parseResult ?: return
        setBusy(true)
        log(if (toOppo) "正在转为 OPPO Live2…" else "正在转为 Google 动态图…")

        runOnBackground {
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            val coverResult = CoverTranscoder.ensureJpegCover(srcFile, parsed.coverLength, wsDir)

            val videoFile: File
            val videoOffset: Long
            val videoLength: Long
            var remuxed = false
            val pairFile = vm.pairVideoFile

            if (parsed.videoStart > 0L && parsed.videoLength > 0L) {
                videoFile = srcFile
                videoOffset = parsed.videoStart
                videoLength = parsed.videoLength
            } else if (pairFile != null && pairFile.exists()) {
                val prep = VideoRemuxer.prepareStandaloneVideo(pairFile, wsDir)
                videoFile = prep.file
                videoOffset = prep.offset
                videoLength = prep.length
                remuxed = prep.wasRemuxed
            } else {
                throw IllegalStateException("没有可用的动态视频")
            }

            WorkspaceStorage.cleanOutputDir(applicationContext)
            val base = vm.loadedName.substringBeforeLast('.').ifBlank { "motion_photo" }
            val suffix = if (toOppo) ".live" else ".google"
            val outFile = File(WorkspaceStorage.outputDir(applicationContext), "${base}_converted$suffix.jpg")

            if (toOppo) {
                MotionPhotoConverter.writeOppoLive2(
                    coverJpeg = coverResult.jpegBytes,
                    videoFile = videoFile,
                    videoOffset = videoOffset,
                    videoLength = videoLength,
                    outFile = outFile,
                    tsUs = parsed.presentationTimestampUs
                )
            } else {
                MotionPhotoConverter.writeGoogleMotionPhoto(
                    coverJpeg = coverResult.jpegBytes,
                    videoFile = videoFile,
                    videoOffset = videoOffset,
                    videoLength = videoLength,
                    outFile = outFile,
                    tsUs = parsed.presentationTimestampUs
                )
            }

            if (remuxed && videoFile !== pairFile) {
                videoFile.delete()
            }

            val outSize = outFile.length()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.lastOutputFile = outFile
                vm.lastOutputSize = outSize
                vm.lastOutputIsOppo = toOppo
                vm.savedGalleryUri = null
                setBusy(false)

                if (coverResult.wasTranscoded) {
                    log("封面已自动摆正并转为 sRGB JPEG（${coverResult.width}×${coverResult.height}，原方向 ${coverResult.originalOrientation}）")
                } else if (coverResult.originalOrientation != 1) {
                    log("已无损保留 JPEG 原始 EXIF 方向（${coverResult.originalOrientation}）与色彩配置")
                }
                if (remuxed) {
                    log("已将 iPhone .MOV 无损重封装为标准 MP4（保留旋转与音轨）")
                }
                log(if (toOppo) "转换完成 → OPPO Live2 实况图（${WorkspaceStorage.formatSize(outSize)}）"
                else "转换完成 → Google 动态图片（${WorkspaceStorage.formatSize(outSize)}）")

                renderState()
                if (autoSaveEnabled()) {
                    saveOutputWithPermissionCheck(outFile, isAuto = true)
                }
            }
        }
    }

    private fun merge() {
        val photoFile = vm.mergePhotoFile ?: run {
            toast("请先选择照片封面")
            return
        }
        val rawVideoFile = vm.mergeVideoFile ?: run {
            toast("请先选择视频")
            return
        }
        setBusy(true)
        log("正在合成 OPPO Live2…")

        runOnBackground {
            val wsDir = WorkspaceStorage.workspaceDir(applicationContext)
            val coverResult = CoverTranscoder.ensureJpegCover(photoFile, photoFile.length(), wsDir)
            val prepVideo = VideoRemuxer.prepareStandaloneVideo(rawVideoFile, wsDir)

            WorkspaceStorage.cleanOutputDir(applicationContext)
            val base = vm.mergePhotoName.substringBeforeLast('.').ifBlank { "merged" }
            val outFile = File(WorkspaceStorage.outputDir(applicationContext), "${base}_merged.live.jpg")

            MotionPhotoConverter.writeOppoLive2(
                coverJpeg = coverResult.jpegBytes,
                videoFile = prepVideo.file,
                videoOffset = prepVideo.offset,
                videoLength = prepVideo.length,
                outFile = outFile,
                tsUs = 0L
            )

            if (prepVideo.wasRemuxed && prepVideo.file !== rawVideoFile) {
                prepVideo.file.delete()
            }

            val outSize = outFile.length()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                vm.lastOutputFile = outFile
                vm.lastOutputSize = outSize
                vm.lastOutputIsOppo = true
                vm.savedGalleryUri = null
                setBusy(false)
                if (coverResult.wasTranscoded) {
                    log("封面已自动摆正并转为 sRGB JPEG（${coverResult.width}×${coverResult.height}）")
                }
                if (prepVideo.wasRemuxed) {
                    log("已将 .MOV 无损重封装为标准 MP4")
                }
                log("合成完成 → OPPO Live2 实况图（${WorkspaceStorage.formatSize(outSize)}）")
                renderState()
                if (autoSaveEnabled()) {
                    saveOutputWithPermissionCheck(outFile, isAuto = true)
                }
            }
        }
    }

    private fun saveOutputWithPermissionCheck(file: File, isAuto: Boolean = false) {
        if (Build.VERSION.SDK_INT < 29) {
            val hasWrite = checkSelfPermission(
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasWrite && !isAuto) {
                pendingLegacySaveFile = file
                requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), PERM_WRITE_STORAGE)
                return
            }
        }
        performGallerySave(file, isAuto)
    }

    private fun performGallerySave(file: File, isAuto: Boolean) {
        vm.executor.execute {
            try {
                val uri = WorkspaceStorage.saveToGallery(applicationContext, file)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    vm.savedGalleryUri = uri.toString()
                    log(if (isAuto) "已自动保存到相册（Pictures/LivePhotos）" else "已保存到相册（Pictures/LivePhotos）")
                    if (!isAuto) toast("已保存到相册")
                    renderState()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    log("${if (isAuto) "自动保存" else "保存"}失败：${e.message}")
                }
            }
        }
    }

    private fun renderState() {
        val mergeMode = vm.mode == MainViewModel.Mode.MERGE
        updateModeToggleUi(mergeMode)
        convertSection.visibility = if (mergeMode) View.GONE else View.VISIBLE
        mergeSection.visibility = if (mergeMode) View.VISIBLE else View.GONE
        btnToOppo.visibility = if (mergeMode) View.GONE else View.VISIBLE
        btnToGoogle.visibility = if (mergeMode) View.GONE else View.VISIBLE
        btnMerge.visibility = if (mergeMode) View.VISIBLE else View.GONE

        progress.visibility = if (vm.busy) View.VISIBLE else View.GONE
        updateGoogleApiVisibility()

        val p = vm.parseResult
        if (p == null) {
            previewThumbCard.visibility = View.GONE
            pairHelperRow.visibility = View.GONE
            fileInfo.text = "尚未选择文件"
            fileDetail.text = "点击上方按钮导入动态图，或直接从相册「分享」到本应用"
            styleChip("待导入", isError = false, isHighlight = false, isTertiary = false)
        } else {
            val thumb = vm.coverPreview
            if (thumb != null && !thumb.isRecycled) {
                previewThumb.setImageBitmap(thumb)
                previewThumbCard.visibility = View.VISIBLE
            } else {
                previewThumbCard.visibility = View.GONE
            }
            fileInfo.text = vm.loadedName

            val hasPair = vm.pairVideoFile != null
            when {
                hasPair -> styleChip("iPhone Live Photo", isError = false, isHighlight = true, isTertiary = false)
                p.format == MotionPhotoParser.Format.OPPO -> styleChip("OPPO Live2", isError = false, isHighlight = false, isTertiary = true)
                p.format == MotionPhotoParser.Format.GOOGLE -> styleChip("Google 动态图", isError = false, isHighlight = true, isTertiary = false)
                p.format == MotionPhotoParser.Format.SAMSUNG -> styleChip("三星动态图", isError = false, isHighlight = true, isTertiary = false)
                p.format == MotionPhotoParser.Format.XIAOMI -> styleChip("小米动态图", isError = false, isHighlight = true, isTertiary = false)
                p.format == MotionPhotoParser.Format.GENERIC_MOTION -> styleChip("动态图片", isError = false, isHighlight = false, isTertiary = false)
                p.format == MotionPhotoParser.Format.HEIC_STILL -> styleChip("HEIC 静态图", isError = true, isHighlight = false, isTertiary = false)
                p.format == MotionPhotoParser.Format.PLAIN_JPEG -> styleChip("普通 JPEG", isError = true, isHighlight = false, isTertiary = false)
                else -> styleChip("无动态视频", isError = true, isHighlight = false, isTertiary = false)
            }

            fileDetail.text = buildString {
                append(WorkspaceStorage.formatSize(vm.loadedSize))
                p.exifOrientation?.takeIf { it != 1 }?.let { append(" · 方向$it") }
                when {
                    p.videoStart > 0L -> {
                        append(" · 视频 ${WorkspaceStorage.formatSize(p.videoLength)}")
                        p.videoCodecHint?.let { append(" · $it") }
                    }
                    hasPair -> {
                        append(" · 配对 ${WorkspaceStorage.formatSize(vm.pairVideoSize)}")
                        vm.pairVideoCodec?.let { append(" · $it") }
                    }
                    else -> append(" · 未找到动态视频")
                }
            }

            val needVideo = !vm.hasConvertVideo()
            pairHelperRow.visibility = if (needVideo) View.VISIBLE else View.GONE
            btnGrantVideoPerm.visibility =
                if (needVideo && !WorkspaceStorage.hasMediaVideoPermission(this)) View.VISIBLE else View.GONE
        }

        val mp = vm.mergePhotoPreview
        if (mp != null && !mp.isRecycled) {
            mergeThumb.setImageBitmap(mp)
            mergeThumbCard.visibility = View.VISIBLE
        } else {
            mergeThumbCard.visibility = View.GONE
        }
        photoInfo.text = if (vm.mergePhotoFile != null) {
            "封面：${vm.mergePhotoName} · ${WorkspaceStorage.formatSize(vm.mergePhotoSize)}"
        } else {
            "尚未选择照片封面"
        }
        videoInfo.text = if (vm.mergeVideoFile != null) {
            buildString {
                append("视频：${vm.mergeVideoName} · ${WorkspaceStorage.formatSize(vm.mergeVideoSize)}")
                vm.mergeVideoCodec?.let { append(" · $it") }
                if (vm.mergeVideoDurationMs > 0L) {
                    append(" · %.1fs".format(vm.mergeVideoDurationMs / 1000.0))
                }
            }
        } else {
            "尚未选择视频"
        }

        val secCont = ThemeHelper.resolveThemeColor(this, R.attr.colorSecondaryContainer)
        val onSecCont = ThemeHelper.resolveThemeColor(this, R.attr.colorOnSecondaryContainer)
        val saveLabel = if (vm.savedGalleryUri != null) "已保存到相册 ✓" else "保存到相册"
        UiKit.stylePillButton(btnSave, secCont, onSecCont, R.drawable.ic_save, 16, 20f, saveLabel)

        logView.text = vm.logLines.toString()
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }

        val preferGoogle = p?.format == MotionPhotoParser.Format.OPPO && vm.pairVideoFile == null
        styleActionButton(btnToOppo, filled = !preferGoogle, R.drawable.ic_oppo, "转为 OPPO Live2 实况图")
        styleActionButton(btnToGoogle, filled = preferGoogle, R.drawable.ic_google, "反向转为 Google 动态图")

        refreshButtons()
    }

    private fun updateModeToggleUi(mergeMode: Boolean) {
        val activeBg = ThemeHelper.resolveThemeColor(this, R.attr.colorPrimaryContainer)
        val activeFg = ThemeHelper.resolveThemeColor(this, R.attr.colorOnPrimaryContainer)
        val inactiveFg = ThemeHelper.resolveThemeColor(this, R.attr.colorOnSurfaceVariant)
        UiKit.stylePillButton(
            btnModeConvert,
            if (!mergeMode) activeBg else Color.TRANSPARENT,
            if (!mergeMode) activeFg else inactiveFg,
            radiusDp = 20f,
            labelOverride = "动态图转换"
        )
        UiKit.stylePillButton(
            btnModeMerge,
            if (mergeMode) activeBg else Color.TRANSPARENT,
            if (mergeMode) activeFg else inactiveFg,
            radiusDp = 20f,
            labelOverride = "照片+视频合成"
        )
    }

    private fun styleActionButton(btn: Button, filled: Boolean, iconRes: Int, label: String) {
        val bg = ThemeHelper.resolveThemeColor(
            this,
            if (filled) R.attr.colorPrimary else R.attr.colorSecondaryContainer
        )
        val fg = ThemeHelper.resolveThemeColor(
            this,
            if (filled) R.attr.colorOnPrimary else R.attr.colorOnSecondaryContainer
        )
        UiKit.stylePillButton(btn, bg, fg, iconRes, if (filled) 20 else 18, if (filled) 28f else 24f, label)
    }

    private fun styleChip(label: String, isError: Boolean, isHighlight: Boolean, isTertiary: Boolean) {
        val (bgAttr, fgAttr) = when {
            isError -> R.attr.colorErrorContainer to R.attr.colorOnErrorContainer
            isTertiary -> R.attr.colorTertiaryContainer to R.attr.colorOnTertiaryContainer
            isHighlight -> R.attr.colorPrimaryContainer to R.attr.colorOnPrimaryContainer
            else -> R.attr.colorSecondaryContainer to R.attr.colorOnSecondaryContainer
        }
        UiKit.styleStatusChip(
            formatChip,
            label,
            ThemeHelper.resolveThemeColor(this, bgAttr),
            ThemeHelper.resolveThemeColor(this, fgAttr)
        )
    }

    private fun setBusy(b: Boolean) {
        vm.busy = b
        progress.visibility = if (b) View.VISIBLE else View.GONE
        refreshButtons()
    }

    private fun refreshButtons() {
        val mergeMode = vm.mode == MainViewModel.Mode.MERGE
        val busy = vm.busy
        btnPick.isEnabled = !busy
        btnPickFiles.isEnabled = !busy
        btnPickGoogleApi.isEnabled = !busy
        btnPickPairVideo.isEnabled = !busy
        btnGrantVideoPerm.isEnabled = !busy
        btnPickPhoto.isEnabled = !busy
        btnPickVideo.isEnabled = !busy

        if (mergeMode) {
            val canMerge = !busy && vm.mergePhotoFile != null && vm.mergeVideoFile != null
            btnMerge.isEnabled = canMerge
            btnMerge.alpha = if (canMerge) 1f else 0.45f
        } else {
            val canConvert = !busy && vm.loadedFile != null && vm.hasConvertVideo()
            btnToOppo.isEnabled = canConvert
            btnToGoogle.isEnabled = canConvert
            btnToOppo.alpha = if (canConvert) 1f else 0.45f
            btnToGoogle.alpha = if (canConvert) 1f else 0.45f
        }

        val hasOutput = !busy && vm.lastOutputFile?.exists() == true
        btnShare.isEnabled = hasOutput
        btnSave.isEnabled = hasOutput
        btnShare.alpha = if (hasOutput) 1f else 0.45f
        btnSave.alpha = if (hasOutput) 1f else 0.45f
    }

    private fun log(text: String) {
        vm.appendLogLine(text)
        if (::logView.isInitialized) {
            logView.text = vm.logLines.toString()
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun runOnBackground(block: () -> Unit) {
        vm.executor.execute {
            try {
                block()
            } catch (e: Throwable) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setBusy(false)
                    log("处理失败：${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }
}
