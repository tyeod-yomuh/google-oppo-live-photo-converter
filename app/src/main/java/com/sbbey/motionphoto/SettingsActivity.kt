package com.sbbey.motionphoto

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {

    companion object {
        const val PREFS = "settings"
        const val KEY_LIQUID_GLASS = "liquid_glass"
        const val KEY_THEME = "theme"
        const val KEY_AUTO_SAVE = "auto_save"
        const val KEY_HEVC_HINT = "hevc_hint"
        const val KEY_IMPORT_SOURCE = "import_source"
        private const val STATE_CHANGED = "state_changed"
    }

    private var changed = false
    private lateinit var cacheSizeText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        ThemeHelper.applyEdgeToEdge(this, findViewById(R.id.settingsRoot))

        changed = savedInstanceState?.getBoolean(STATE_CHANGED, false) ?: false
        if (changed) setResult(RESULT_OK)

        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val gPrefs = getSharedPreferences(GooglePhotosActivity.PREFS, Context.MODE_PRIVATE)

        val switchLiquidGlass: Switch = findViewById(R.id.switchLiquidGlass)
        val switchAutoSave: Switch = findViewById(R.id.switchAutoSave)
        val switchHevcHint: Switch = findViewById(R.id.switchHevcHint)
        cacheSizeText = findViewById(R.id.cacheSizeText)

        switchLiquidGlass.isChecked = prefs.getBoolean(KEY_LIQUID_GLASS, false)
        switchAutoSave.isChecked = prefs.getBoolean(KEY_AUTO_SAVE, false)
        switchHevcHint.isChecked = prefs.getBoolean(KEY_HEVC_HINT, true)

        val themeChips = listOf(
            Triple("system", findViewById<TextView>(R.id.chipThemeSystem), getString(R.string.theme_system)),
            Triple("blue", findViewById<TextView>(R.id.chipThemeBlue), getString(R.string.theme_blue)),
            Triple("purple", findViewById<TextView>(R.id.chipThemePurple), getString(R.string.theme_purple)),
            Triple("green", findViewById<TextView>(R.id.chipThemeGreen), getString(R.string.theme_green)),
            Triple("pink", findViewById<TextView>(R.id.chipThemePink), getString(R.string.theme_pink))
        )

        fun renderThemeChips(selectedKey: String) {
            for ((key, tv, label) in themeChips) {
                UiKit.styleFilterChip(tv, key == selectedKey, label)
            }
        }
        renderThemeChips(prefs.getString(KEY_THEME, "system") ?: "system")

        for ((key, tv, _) in themeChips) {
            tv.setOnClickListener {
                if (key != (prefs.getString(KEY_THEME, "system") ?: "system")) {
                    prefs.edit().putString(KEY_THEME, key).apply()
                    markChanged()
                    recreate()
                }
            }
        }

        val importChips = listOf(
            Triple("auto", findViewById<TextView>(R.id.chipImportAuto), getString(R.string.import_auto)),
            Triple("picker", findViewById<TextView>(R.id.chipImportPicker), getString(R.string.import_picker)),
            Triple("files", findViewById<TextView>(R.id.chipImportFiles), getString(R.string.import_files))
        )

        fun renderImportChips(selectedMode: String) {
            for ((mode, tv, label) in importChips) {
                UiKit.styleFilterChip(tv, mode == selectedMode, label)
            }
        }
        renderImportChips(prefs.getString(KEY_IMPORT_SOURCE, "auto") ?: "auto")

        for ((mode, tv, _) in importChips) {
            tv.setOnClickListener {
                if (mode != (prefs.getString(KEY_IMPORT_SOURCE, "auto") ?: "auto")) {
                    prefs.edit().putString(KEY_IMPORT_SOURCE, mode).apply()
                    markChanged()
                    renderImportChips(mode)
                }
            }
        }

        val cards = listOf<View>(
            findViewById(R.id.cardAppearance),
            findViewById(R.id.cardBehavior),
            findViewById(R.id.cardGoogle)
        )
        ThemeHelper.applyLiquidGlass(this, cards, switchLiquidGlass.isChecked)

        switchLiquidGlass.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_LIQUID_GLASS, checked).apply()
            markChanged()
            ThemeHelper.applyLiquidGlass(this, cards, checked)
        }
        switchAutoSave.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_AUTO_SAVE, checked).apply()
            markChanged()
        }
        switchHevcHint.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_HEVC_HINT, checked).apply()
            markChanged()
        }

        val btnClearCache: Button = findViewById(R.id.btnClearCache)
        UiKit.stylePillButton(
            btnClearCache,
            ThemeHelper.resolveThemeColor(this, R.attr.colorSecondaryContainer),
            ThemeHelper.resolveThemeColor(this, R.attr.colorOnSecondaryContainer),
            radiusDp = 20f
        )
        btnClearCache.setOnClickListener {
            Thread {
                val freed = WorkspaceStorage.clearAllCaches(applicationContext)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        refreshCacheSize()
                        Toast.makeText(
                            this,
                            "已清理 ${WorkspaceStorage.formatSize(freed)} 缓存",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }.start()
        }
        refreshCacheSize()

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }

        val inputClientId = findViewById<EditText>(R.id.inputClientId)
        val inputClientSecret = findViewById<EditText>(R.id.inputClientSecret)
        val inputApiKey = findViewById<EditText>(R.id.inputApiKey)

        // 兼容旧版误写入 settings prefs 的迁移
        val existingId = gPrefs.getString(GooglePhotosActivity.KEY_CLIENT_ID, "")
            ?.ifBlank { prefs.getString(GooglePhotosActivity.KEY_CLIENT_ID, "") ?: "" } ?: ""
        val existingSecret = gPrefs.getString(GooglePhotosActivity.KEY_CLIENT_SECRET, "")
            ?.ifBlank { prefs.getString(GooglePhotosActivity.KEY_CLIENT_SECRET, "") ?: "" } ?: ""
        val existingApiKey = gPrefs.getString(GooglePhotosActivity.KEY_API_KEY, "")
            ?.ifBlank { prefs.getString(GooglePhotosActivity.KEY_API_KEY, "") ?: "" } ?: ""
        if (existingId.isNotBlank() && gPrefs.getString(GooglePhotosActivity.KEY_CLIENT_ID, "").isNullOrBlank()) {
            gPrefs.edit()
                .putString(GooglePhotosActivity.KEY_CLIENT_ID, existingId)
                .putString(GooglePhotosActivity.KEY_CLIENT_SECRET, existingSecret)
                .putString(GooglePhotosActivity.KEY_API_KEY, existingApiKey)
                .apply()
        }

        inputClientId.setText(existingId)
        inputClientSecret.setText(existingSecret)
        inputApiKey.setText(existingApiKey)

        fun saveGPhotos(edit: EditText, key: String) {
            edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    gPrefs.edit().putString(key, s?.toString()?.trim() ?: "").apply()
                }
            })
        }
        saveGPhotos(inputClientId, GooglePhotosActivity.KEY_CLIENT_ID)
        saveGPhotos(inputClientSecret, GooglePhotosActivity.KEY_CLIENT_SECRET)
        saveGPhotos(inputApiKey, GooglePhotosActivity.KEY_API_KEY)
    }

    private fun refreshCacheSize() {
        Thread {
            val bytes = WorkspaceStorage.calculateCacheBytes(applicationContext)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    cacheSizeText.text = "当前临时文件与缓存占用：${WorkspaceStorage.formatSize(bytes)}"
                }
            }
        }.start()
    }

    private fun markChanged() {
        changed = true
        setResult(RESULT_OK)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CHANGED, changed)
    }

    override fun finish() {
        setResult(if (changed) RESULT_OK else RESULT_CANCELED)
        super.finish()
    }
}
