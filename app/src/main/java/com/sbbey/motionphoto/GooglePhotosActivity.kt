package com.sbbey.motionphoto

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/**
 * Google 相册（云端）Picker API 导入流程：
 *   OAuth 授权（浏览器）→ sessions.create → pickerUri+/autoclose 选照片
 *   → 轮询 sessions.get → mediaItems.list → 流式下载到缓存 → 返回 URI 给主页。
 */
class GooglePhotosActivity : Activity() {

    companion object {
        const val PREFS = "gphotos"
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_CLIENT_SECRET = "client_secret"
        const val KEY_API_KEY = "api_key"
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
        const val KEY_EXPIRES_AT = "expires_at_ms"
        const val KEY_VERIFIER = "code_verifier"
        const val KEY_STATE = "state"
        const val KEY_SESSION = "session_id"
        const val RESULT_EXTRA_URI = "picked_uri"
        private const val MAX_WAIT_MS = 10 * 60 * 1000L
    }

    private lateinit var status: TextView
    private lateinit var retryBtn: Button
    private lateinit var cancelBtn: Button
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile
    private var running = false
    @Volatile
    private var destroyed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_google_photos)
        ThemeHelper.applyEdgeToEdge(this, findViewById(R.id.gpRoot))

        status = findViewById(R.id.gpStatus)
        retryBtn = findViewById(R.id.gpRetry)
        cancelBtn = findViewById(R.id.gpCancel)
        UiKit.stylePillButton(
            retryBtn,
            ThemeHelper.resolveThemeColor(this, R.attr.colorPrimary),
            ThemeHelper.resolveThemeColor(this, R.attr.colorOnPrimary),
            radiusDp = 28f
        )
        UiKit.stylePillButton(
            cancelBtn,
            ThemeHelper.resolveThemeColor(this, R.attr.colorSecondaryContainer),
            ThemeHelper.resolveThemeColor(this, R.attr.colorOnSecondaryContainer),
            radiusDp = 24f
        )
        cancelBtn.setOnClickListener {
            running = false
            finish()
        }
        retryBtn.setOnClickListener {
            retryBtn.visibility = View.GONE
            startPickerFlow()
        }

        if (handleOAuthCallback(intent)) return
        startPickerFlow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthCallback(intent)
    }

    override fun onDestroy() {
        destroyed = true
        running = false
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun handleOAuthCallback(intent: Intent): Boolean {
        val uri = intent.dataString ?: return false
        if (!uri.startsWith(GoogleAuth.REDIRECT_URI)) return false
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val (code, state) = GoogleAuth.parseCallback(uri)
        val savedState = prefs.getString(KEY_STATE, null)
        if (state == null || savedState == null || state != savedState) {
            showFailure("授权回调校验失败，请重试")
            return true
        }
        if (code == null) {
            showFailure("授权被取消")
            return true
        }
        setStatus("授权成功，正在连接 Google 相册…")
        val clientId = prefs.getString(KEY_CLIENT_ID, "") ?: ""
        val secret = prefs.getString(KEY_CLIENT_SECRET, "")
        val verifier = prefs.getString(KEY_VERIFIER, "") ?: ""
        runOnBackground {
            val result = GoogleAuth.exchangeCode(clientId, secret, code, verifier)
            prefs.edit()
                .putString(KEY_ACCESS, result.accessToken)
                .putString(KEY_REFRESH, result.refreshToken)
                .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + result.expiresInSec * 1000)
                .remove(KEY_VERIFIER)
                .remove(KEY_STATE)
                .apply()
            postUi { continuePickerFlow() }
        }
        return true
    }

    private fun startPickerFlow() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val clientId = prefs.getString(KEY_CLIENT_ID, "") ?: ""
        if (JpegUtil.isBlankStr(clientId)) {
            showFailure("还没配置 Google 客户端 ID\n请先到「设置 → Google 相册接入」填入 OAuth Client ID")
            return
        }
        ensureTokenThen(Runnable { continuePickerFlow() })
    }

    private fun ensureTokenThen(after: Runnable) {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val access = prefs.getString(KEY_ACCESS, "") ?: ""
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0)
        if (access.isNotEmpty() && expiresAt > System.currentTimeMillis() + 60_000) {
            after.run()
            return
        }
        val refresh = prefs.getString(KEY_REFRESH, "") ?: ""
        if (refresh.isNotEmpty()) {
            setStatus("正在刷新登录状态…")
            val clientId = prefs.getString(KEY_CLIENT_ID, "") ?: ""
            val secret = prefs.getString(KEY_CLIENT_SECRET, "")
            runOnBackground {
                try {
                    val result = GoogleAuth.refreshToken(clientId, secret, refresh)
                    prefs.edit()
                        .putString(KEY_ACCESS, result.accessToken)
                        .putString(KEY_REFRESH, result.refreshToken ?: refresh)
                        .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + result.expiresInSec * 1000)
                        .apply()
                    postUi(after)
                } catch (_: Exception) {
                    postUi {
                        setStatus("登录已过期，需要重新授权")
                        startBrowserOAuth()
                    }
                }
            }
            return
        }
        startBrowserOAuth()
    }

    private fun startBrowserOAuth() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val clientId = prefs.getString(KEY_CLIENT_ID, "") ?: return
        val verifier = GoogleAuth.randomCodeVerifier()
        val state = GoogleAuth.randomState()
        prefs.edit().putString(KEY_VERIFIER, verifier).putString(KEY_STATE, state).apply()
        val authUrl = GoogleAuth.buildAuthUrl(clientId, verifier, state)
        setStatus("正在打开浏览器登录 Google…\n登录并授权后会自动返回本应用")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)))
        } catch (e: Exception) {
            showFailure("无法打开浏览器：${e.message}")
        }
    }

    private fun continuePickerFlow() {
        if (running) return
        running = true
        retryBtn.visibility = View.GONE
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val token = prefs.getString(KEY_ACCESS, "") ?: ""
        val apiKey = prefs.getString(KEY_API_KEY, "") ?: ""
        if (token.isEmpty()) {
            running = false
            showFailure("没有有效的登录凭证，请重试")
            return
        }
        setStatus("正在创建选择会话…")
        runOnBackground {
            val session = GooglePhotosClient.createSession(token, apiKey)
            prefs.edit().putString(KEY_SESSION, session.id).apply()
            val pickerUri = session.pickerUri + "/autoclose"
            postUi {
                setStatus("已打开 Google 相册选择器\n选好照片后浏览器会自动关闭并返回")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pickerUri)))
                } catch (e: Exception) {
                    running = false
                    showFailure("无法打开浏览器：${e.message}")
                }
            }
            var waited = 0L
            val interval = (session.pollIntervalSec * 1000).coerceIn(2000L, 15000L)
            while (running && !destroyed && waited < MAX_WAIT_MS) {
                try {
                    Thread.sleep(interval)
                } catch (_: InterruptedException) {
                    return@runOnBackground
                }
                if (!running || destroyed) return@runOnBackground
                waited += interval
                val s = GooglePhotosClient.getSession(token, apiKey, session.id)
                if (s.mediaItemsSet) {
                    val items = GooglePhotosClient.listMediaItems(token, apiKey, session.id)
                    postUi { downloadFirst(items, token) }
                    return@runOnBackground
                }
            }
            if (running && !destroyed) {
                running = false
                postUi {
                    showFailure("等待超时，未检测到选择结果\n如果已在浏览器选好，请点击下方「重试」")
                }
            }
        }
    }

    private fun downloadFirst(items: List<GooglePhotosClient.MediaItem>, token: String) {
        val item = items.firstOrNull()
        if (item == null) {
            running = false
            showFailure("没有选到素材，请重试")
            return
        }
        setStatus("正在下载：${item.filename ?: item.id}")
        runOnBackground {
            val isVideo = (item.mimeType ?: "").startsWith("video")
            val url = GooglePhotosClient.downloadUrl(item.baseUrl, isVideo)
            WorkspaceStorage.cleanGoogleCache(applicationContext)
            val dir = WorkspaceStorage.googleCacheDir(applicationContext)
            val name = sanitize(item.filename ?: (if (isVideo) "picked.mp4" else "picked.jpg"))
            val file = File(dir, name)
            GooglePhotosClient.downloadToFile(url, token, file)
            val uri = LocalFileProvider.getUriForFile(this, file)
            postUi {
                running = false
                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_EXTRA_URI, uri.toString()))
                setStatus("完成，返回主页…")
                finish()
            }
        }
    }

    private fun sanitize(name: String): String {
        val sb = StringBuilder(name.length.coerceAtMost(80))
        for (i in 0 until name.length.coerceAtMost(80)) {
            val c = name[i]
            val ok = (c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '.' || c == '_' || c == '-'
            sb.append(if (ok) c else '_')
        }
        val n = sb.toString()
        return if (JpegUtil.isBlankStr(n)) "picked.jpg" else n
    }

    private fun setStatus(text: String) {
        if (::status.isInitialized) status.text = text
    }

    private fun showFailure(text: String) {
        setStatus(text)
        if (::retryBtn.isInitialized) retryBtn.visibility = View.VISIBLE
    }

    private fun postUi(task: Runnable) {
        runOnUiThread {
            if (!destroyed && !isFinishing) task.run()
        }
    }

    private fun runOnBackground(task: Runnable) {
        executor.execute {
            try {
                task.run()
            } catch (e: Throwable) {
                running = false
                postUi { showFailure("出错：${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }
}
