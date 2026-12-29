package com.sbbey.motionphoto

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText

class SettingsActivity : AppCompatActivity() {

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

        val switchLiquidGlass: MaterialSwitch = findViewById(R.id.switchLiquidGlass)
        val switchAutoSave: MaterialSwitch = findViewById(R.id.switchAutoSave)
        val switchHevcHint: MaterialSwitch = findViewById(R.id.switchHevcHint)
        val themeGroup: ChipGroup = findViewById(R.id.themeGroup)
        val importSourceGroup: ChipGroup = findViewById(R.id.importSourceGroup)
        cacheSizeText = findViewById(R.id.cacheSizeText)

        switchLiquidGlass.isChecked = prefs.getBoolean(KEY_LIQUID_GLASS, false)
        switchAutoSave.isChecked = prefs.getBoolean(KEY_AUTO_SAVE, false)
        switchHevcHint.isChecked = prefs.getBoolean(KEY_HEVC_HINT, true)

        val theme = prefs.getString(KEY_THEME, "system") ?: "system"
        val themeChipId = when (theme) {
            "blue" -> R.id.chipThemeBlue
            "purple" -> R.id.chipThemePurple
            "green" -> R.id.chipThemeGreen
            "pink" -> R.id.chipThemePink
            else -> R.id.chipThemeSystem
        }
        themeGroup.check(themeChipId)

        val importSource = prefs.getString(KEY_IMPORT_SOURCE, "auto") ?: "auto"
        val importChipId = when (importSource) {
            "picker" -> R.id.chipImportPicker
            "files" -> R.id.chipImportFiles
            else -> R.id.chipImportAuto
        }
        importSourceGroup.check(importChipId)

        val cards = listOf(
            findViewById<MaterialCardView>(R.id.cardAppearance),
            findViewById<MaterialCardView>(R.id.cardBehavior),
            findViewById<MaterialCardView>(R.id.cardGoogle)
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
        themeGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isNotEmpty()) {
                val id = checkedIds[0]
                val name = when (id) {
                    R.id.chipThemeBlue -> "blue"
                    R.id.chipThemePurple -> "purple"
                    R.id.chipThemeGreen -> "green"
                    R.id.chipThemePink -> "pink"
                    else -> "system"
                }
                if (name != prefs.getString(KEY_THEME, "system")) {
                    prefs.edit().putString(KEY_THEME, name).apply()
                    markChanged()
                    recreate()
                }
            }
        }
        importSourceGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isNotEmpty()) {
                val mode = when (checkedIds[0]) {
                    R.id.chipImportPicker -> "picker"
                    R.id.chipImportFiles -> "files"
                    else -> "auto"
                }
                prefs.edit().putString(KEY_IMPORT_SOURCE, mode).apply()
                markChanged()
            }
        }

        findViewById<MaterialButton>(R.id.btnClearCache).setOnClickListener {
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

        findViewById<MaterialButton>(R.id.btnBack).setOnClickListener { finish() }

        // Google 相册凭据（正确存入 GooglePhotosActivity.PREFS！）
        val inputClientId = findViewById<TextInputEditText>(R.id.inputClientId)
        val inputClientSecret = findViewById<TextInputEditText>(R.id.inputClientSecret)
        val inputApiKey = findViewById<TextInputEditText>(R.id.inputApiKey)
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

        fun saveGPhotos(edit: TextInputEditText, key: String) {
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
