package com.example.mockgps

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {

    private lateinit var storage: LocationStorage
    private lateinit var rgTheme: RadioGroup
    private lateinit var rgInterval: RadioGroup
    private lateinit var switchNaturalDrift: SwitchMaterial
    private lateinit var switchAutoBoot: SwitchMaterial
    private lateinit var btnBatteryExempt: MaterialButton
    private lateinit var btnDeveloperOptions: MaterialButton
    private lateinit var btnExportBackup: MaterialButton
    private lateinit var btnImportBackup: MaterialButton
    private lateinit var tvUpdateStatus: TextView
    private lateinit var btnCheckUpdates: MaterialButton
    private lateinit var tvAppVersionInfo: TextView
    private lateinit var btnOpenGithubProfile: MaterialButton
    private lateinit var btnOpenProjectRepo: MaterialButton

    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(storage.exportLocationsJson().toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, getString(R.string.toast_backup_exported), Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.toast_backup_failed), Toast.LENGTH_LONG).show()
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val count = storage.importLocationsJson(json)
            Toast.makeText(
                this,
                getString(R.string.toast_backup_imported_format, count),
                Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.toast_backup_failed), Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        storage = LocationStorage(this)
        storage.applySavedTheme()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        rgTheme = findViewById(R.id.rgTheme)
        rgInterval = findViewById(R.id.rgInterval)
        switchNaturalDrift = findViewById(R.id.switchNaturalDrift)
        switchAutoBoot = findViewById(R.id.switchAutoBoot)
        btnBatteryExempt = findViewById(R.id.btnBatteryExempt)
        btnDeveloperOptions = findViewById(R.id.btnDeveloperOptions)
        btnExportBackup = findViewById(R.id.btnExportBackup)
        btnImportBackup = findViewById(R.id.btnImportBackup)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)
        btnCheckUpdates = findViewById(R.id.btnCheckUpdates)
        tvAppVersionInfo = findViewById(R.id.tvAppVersionInfo)
        btnOpenGithubProfile = findViewById(R.id.btnOpenGithubProfile)
        btnOpenProjectRepo = findViewById(R.id.btnOpenProjectRepo)

        val currentVersion = getCurrentVersionName()
        tvUpdateStatus.text = "الإصدار المثبّت حالياً: v$currentVersion"
        tvAppVersionInfo.text = "الإصدار: v$currentVersion • حزمة: $packageName"

        // Theme selection
        when (storage.getThemeMode()) {
            LocationStorage.THEME_LIGHT -> rgTheme.check(R.id.rbThemeLight)
            LocationStorage.THEME_DARK -> rgTheme.check(R.id.rbThemeDark)
            else -> rgTheme.check(R.id.rbThemeSystem)
        }
        rgTheme.setOnCheckedChangeListener { _, checkedId ->
            val newMode = when (checkedId) {
                R.id.rbThemeLight -> LocationStorage.THEME_LIGHT
                R.id.rbThemeDark -> LocationStorage.THEME_DARK
                else -> LocationStorage.THEME_SYSTEM
            }
            if (newMode != storage.getThemeMode()) {
                storage.setThemeMode(newMode)
            }
        }

        // Interval selection
        when (storage.getUpdateIntervalMs()) {
            300L -> rgInterval.check(R.id.rbInterval300)
            1000L -> rgInterval.check(R.id.rbInterval1000)
            else -> rgInterval.check(R.id.rbInterval500)
        }
        rgInterval.setOnCheckedChangeListener { _, checkedId ->
            val interval = when (checkedId) {
                R.id.rbInterval300 -> 300L
                R.id.rbInterval1000 -> 1000L
                else -> 500L
            }
            storage.setUpdateIntervalMs(interval)
        }

        switchNaturalDrift.isChecked = storage.isNaturalDriftEnabled()
        switchNaturalDrift.setOnCheckedChangeListener { _, isChecked ->
            storage.setNaturalDriftEnabled(isChecked)
        }

        switchAutoBoot.isChecked = storage.isAutoStartOnBootEnabled()
        switchAutoBoot.setOnCheckedChangeListener { _, isChecked ->
            storage.setAutoStartOnBootEnabled(isChecked)
        }

        btnBatteryExempt.setOnClickListener { requestBatteryOptimizationExemption() }
        btnDeveloperOptions.setOnClickListener { openDeveloperOptions() }
        btnExportBackup.setOnClickListener { exportBackupLauncher.launch("LocationPin-backup.json") }
        btnImportBackup.setOnClickListener { importBackupLauncher.launch(arrayOf("application/json", "*/*")) }
        btnCheckUpdates.setOnClickListener { checkForUpdates() }
        btnOpenGithubProfile.setOnClickListener { openUrl(DEVELOPER_GITHUB_URL) }
        btnOpenProjectRepo.setOnClickListener { openUrl(PROJECT_RELEASES_URL) }

        updateBatteryButtonState()
    }

    override fun onResume() {
        super.onResume()
        updateBatteryButtonState()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        networkExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun getCurrentVersionName(): String {
        return try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "3.0"
        } catch (_: Exception) {
            "3.0"
        }
    }

    private fun checkForUpdates() {
        btnCheckUpdates.isEnabled = false
        tvUpdateStatus.text = getString(R.string.checking_updates)

        networkExecutor.execute {
            var conn: HttpURLConnection? = null
            try {
                val url = URL(GITHUB_LATEST_RELEASE_API)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "LocationPin-Android")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val latestTag = json.optString("tag_name", "").trim()
                val releaseNotes = json.optString("body", "").trim()
                val htmlUrl = json.optString("html_url", PROJECT_RELEASES_URL)
                var apkDownloadUrl = htmlUrl
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkDownloadUrl = asset.optString("browser_download_url", htmlUrl)
                            break
                        }
                    }
                }

                val currentVer = getCurrentVersionName()
                val isNewer = compareVersions(latestTag, currentVer) > 0

                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    btnCheckUpdates.isEnabled = true
                    if (isNewer) {
                        tvUpdateStatus.text = "يتوفر تحديث جديد: $latestTag (الحالي v$currentVer)"
                        AlertDialog.Builder(this)
                            .setTitle("${getString(R.string.update_available_title)} ($latestTag)")
                            .setMessage(releaseNotes.ifBlank { "يتوفر إصدار أحدث جاهز للتحميل والتثبيت." })
                            .setPositiveButton(R.string.btn_download_update) { _, _ ->
                                openUrl(apkDownloadUrl)
                            }
                            .setNegativeButton(R.string.btn_cancel, null)
                            .show()
                    } else {
                        tvUpdateStatus.text = getString(R.string.update_latest_format, "v$currentVer")
                        Toast.makeText(
                            this,
                            getString(R.string.update_latest_format, "v$currentVer"),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (_: Exception) {
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    btnCheckUpdates.isEnabled = true
                    tvUpdateStatus.text = getString(R.string.update_check_failed)
                    Toast.makeText(this, getString(R.string.update_check_failed), Toast.LENGTH_LONG).show()
                }
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun compareVersions(remoteTag: String, localVersion: String): Int {
        val remoteParts = remoteTag.removePrefix("v").removePrefix("V").split(".")
            .map { it.toIntOrNull() ?: 0 }
        val localParts = localVersion.removePrefix("v").removePrefix("V").split(".")
            .map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, getString(R.string.btn_battery_exempt_done), Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                // Ignore.
            }
        }
    }

    private fun updateBatteryButtonState() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        btnBatteryExempt.text = if (pm.isIgnoringBatteryOptimizations(packageName)) {
            getString(R.string.btn_battery_exempt_done)
        } else {
            getString(R.string.btn_battery_exempt)
        }
    }

    private fun openDeveloperOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.toast_dev_options_fallback), Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                // Ignore.
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            // Ignore.
        }
    }

    companion object {
        private const val GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/amrelrawey66-sys/LocationPin/releases/latest"
        private const val DEVELOPER_GITHUB_URL = "https://github.com/amrelrawey66-sys"
        private const val PROJECT_RELEASES_URL =
            "https://github.com/amrelrawey66-sys/LocationPin/releases"
    }
}
