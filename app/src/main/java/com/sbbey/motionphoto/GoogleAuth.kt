package com.sbbey.motionphoto

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Google OAuth 2.0（PKCE 公共客户端）：
 * 浏览器中完成授权，自定义 scheme 回跳取 code，再换 access_token / refresh_token。
 * 客户端类型在 Google Cloud Console 选择「Web 应用」，回调地址填 sbbeylivephoto://oauth2callback。
 */
object GoogleAuth {

    const val SCOPE = "https://www.googleapis.com/auth/photospicker.mediaitems.readonly"
    const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val TOKEN_URL = "https://oauth2.googleapis.com/token"
    const val REDIRECT_URI = "sbbeylivephoto://oauth2callback"

    // ---------- PKCE ----------

    private const val VERIFIER_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    fun randomCodeVerifier(): String {
        val rnd = SecureRandom()
        val sb = StringBuilder(64)
        repeat(64) { sb.append(VERIFIER_CHARS[rnd.nextInt(VERIFIER_CHARS.length)]) }
        return sb.toString()
    }

    fun codeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun randomState(): String {
        val rnd = SecureRandom()
        val bytes = ByteArray(16)
        rnd.nextBytes(bytes)
        val hex = "0123456789abcdef"
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }

    // ---------- 认证 URL / 回调解析 ----------

    fun buildAuthUrl(clientId: String, codeVerifier: String, state: String): String {
        val pairs = arrayOf(
            "client_id", clientId,
            "redirect_uri", REDIRECT_URI,
            "response_type", "code",
            "scope", SCOPE,
            "code_challenge", codeChallenge(codeVerifier),
            "code_challenge_method", "S256",
            "access_type", "offline",
            "prompt", "consent",
            "state", state
        )
        val sb = StringBuilder(AUTH_URL).append('?')
        var i = 0
        while (i < pairs.size) {
            if (i > 0) sb.append('&')
            sb.append(enc(pairs[i])).append('=').append(enc(pairs[i + 1]))
            i += 2
        }
        return sb.toString()
    }

    /** 从回调 URI 解析 code 与 state；格式 sbbeylivephoto://oauth2callback?code=..&state=.. */
    fun parseCallback(uri: String): Pair<String?, String?> {
        val qi = uri.indexOf("?")
        val q = if (qi >= 0) uri.substring(qi + 1) else ""
        fun get(name: String): String? {
            val m = java.util.regex.Pattern.compile("""(?:^|&)$name=([^&]*)""").matcher(q)
            return if (m.find()) java.net.URLDecoder.decode(m.group(1) ?: "", "UTF-8") else null
        }
        return get("code") to get("state")
    }

    // ---------- Token 交换 / 刷新 ----------

    data class TokenResult(val accessToken: String, val refreshToken: String?, val expiresInSec: Long)

    /** 用授权码换 token（application/x-www-form-urlencoded）。clientSecret 可选（PKCE 公共客户端）。 */
    fun exchangeCode(
        clientId: String,
        clientSecret: String?,
        code: String,
        codeVerifier: String
    ): TokenResult {
        val sb = StringBuilder("grant_type=authorization_code")
            .append("&code=").append(enc(code))
            .append("&client_id=").append(enc(clientId))
            .append("&redirect_uri=").append(enc(REDIRECT_URI))
            .append("&code_verifier=").append(enc(codeVerifier))
        if (clientSecret != null && !JpegUtil.isBlankStr(clientSecret)) sb.append("&client_secret=").append(enc(clientSecret))
        return parseTokenResponse(postForm(TOKEN_URL, sb.toString()))
    }

    fun refreshToken(clientId: String, clientSecret: String?, refreshToken: String): TokenResult {
        val sb = StringBuilder("grant_type=refresh_token")
            .append("&refresh_token=").append(enc(refreshToken))
            .append("&client_id=").append(enc(clientId))
        if (clientSecret != null && !JpegUtil.isBlankStr(clientSecret)) sb.append("&client_secret=").append(enc(clientSecret))
        return parseTokenResponse(postForm(TOKEN_URL, sb.toString()))
    }

    // ---------- JSON ----------

    fun parseTokenResponse(json: String): TokenResult {
        val obj = org.json.JSONObject(json)
        val access = obj.optString("access_token", "")
        if (access.isEmpty()) {
            throw IllegalStateException("Google 授权失败：${obj.optString("error_description", obj.optString("error", "未知错误"))}")
        }
        return TokenResult(
            accessToken = access,
            refreshToken = obj.optString("refresh_token", "").let { if (it.isEmpty()) null else it },
            expiresInSec = obj.optLong("expires_in", 3600)
        )
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun postForm(url: String, body: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val ins = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = ins?.use { s ->
            val baos = java.io.ByteArrayOutputStream()
            JpegUtil.copyStream(s, baos)
            baos.toString("UTF-8")
        } ?: ""
        if (code !in 200..299) throw IllegalStateException("Token 请求失败 HTTP $code：${JpegUtil.clip(text, 300)}")
        return text
    }
}
