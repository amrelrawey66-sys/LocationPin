package com.example.mockgps

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {

    private lateinit var storage: LocationStorage
    private lateinit var settingsRootScroll: View
    private lateinit var rgTheme: RadioGroup
    private lateinit var layoutGlassSlider: LinearLayout
    private lateinit var tvGlassOpacityLabel: TextView
    private lateinit var seekGlassTransparency: SeekBar
    private lateinit var rgLanguage: RadioGroup
    private lateinit var rgAccent: RadioGroup
    private lateinit var rgInterval: RadioGroup
    private lateinit var switchNaturalDrift: SwitchMaterial
    private lateinit var switchAutoBoot: SwitchMaterial
    private lateinit var btnBatteryExempt: MaterialButton
    private lateinit var btnDeveloperOptions: MaterialButton
    private lateinit var btnExportBackup: MaterialButton
    private lateinit var btnImportBackup: MaterialButton
    private lateinit var tvUpdateStatus: TextView
    private lateinit var pbUpdateDownload: ProgressBar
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
        storage.applySavedLanguage()
        storage.applySavedTheme()
        storage.applyAccentTheme(this, noActionBar = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        settingsRootScroll = findViewById(R.id.settingsRootScroll)
        rgTheme = findViewById(R.id.rgTheme)
        layoutGlassSlider = findViewById(R.id.layoutGlassSlider)
        tvGlassOpacityLabel = findViewById(R.id.tvGlassOpacityLabel)
        seekGlassTransparency = findViewById(R.id.seekGlassTransparency)
        rgLanguage = findViewById(R.id.rgLanguage)
        rgAccent = findViewById(R.id.rgAccent)
        rgInterval = findViewById(R.id.rgInterval)
        switchNaturalDrift = findViewById(R.id.switchNaturalDrift)
        switchAutoBoot = findViewById(R.id.switchAutoBoot)
        btnBatteryExempt = findViewById(R.id.btnBatteryExempt)
        btnDeveloperOptions = findViewById(R.id.btnDeveloperOptions)
        btnExportBackup = findViewById(R.id.btnExportBackup)
        btnImportBackup = findViewById(R.id.btnImportBackup)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)
        pbUpdateDownload = findViewById(R.id.pbUpdateDownload)
        btnCheckUpdates = findViewById(R.id.btnCheckUpdates)
        tvAppVersionInfo = findViewById(R.id.tvAppVersionInfo)
        btnOpenGithubProfile = findViewById(R.id.btnOpenGithubProfile)
        btnOpenProjectRepo = findViewById(R.id.btnOpenProjectRepo)

        val currentVersion = getCurrentVersionName()
        tvUpdateStatus.text = "الإصدار المثبّت حالياً: v$currentVersion"
        tvAppVersionInfo.text = "الإصدار: v$currentVersion • حزمة: $packageName"

        // Light / Dark / System / Dark Glass theme
        when (storage.getThemeMode()) {
            LocationStorage.THEME_LIGHT -> rgTheme.check(R.id.rbThemeLight)
            LocationStorage.THEME_DARK -> rgTheme.check(R.id.rbThemeDark)
            LocationStorage.THEME_DARK_GLASS -> rgTheme.check(R.id.rbThemeDarkGlass)
            else -> rgTheme.check(R.id.rbThemeSystem)
        }
        rgTheme.setOnCheckedChangeListener { _, checkedId ->
            val newMode = when (checkedId) {
                R.id.rbThemeLight -> LocationStorage.THEME_LIGHT
                R.id.rbThemeDark -> LocationStorage.THEME_DARK
                R.id.rbThemeDarkGlass -> LocationStorage.THEME_DARK_GLASS
                else -> LocationStorage.THEME_SYSTEM
            }
            if (newMode != storage.getThemeMode()) {
                storage.setThemeMode(newMode)
                recreate()
            }
        }

        // Glass transparency slider (15%..90%)
        val currentGlassPct = storage.getGlassTransparency()
        layoutGlassSlider.visibility = if (storage.isDarkGlassMode()) View.VISIBLE else View.GONE
        tvGlassOpacityLabel.text = getString(R.string.glass_opacity_label_format, currentGlassPct)
        seekGlassTransparency.progress = (currentGlassPct - 15).coerceIn(0, 75)
        seekGlassTransparency.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (progress + 15).coerceIn(15, 90)
                tvGlassOpacityLabel.text = getString(R.string.glass_opacity_label_format, pct)
                if (fromUser) {
                    storage.setGlassTransparency(pct)
                    ThemeManager.applyFullScreenTheme(this@SettingsActivity, storage, settingsRootScroll)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Language selection
        if (storage.getAppLanguage() == LocationStorage.LANG_EN) {
            rgLanguage.check(R.id.rbLangEnglish)
        } else {
            rgLanguage.check(R.id.rbLangArabic)
        }
        rgLanguage.setOnCheckedChangeListener { _, checkedId ->
            val newLang = if (checkedId == R.id.rbLangEnglish) {
                LocationStorage.LANG_EN
            } else {
                LocationStorage.LANG_AR
            }
            if (newLang != storage.getAppLanguage()) {
                storage.setAppLanguage(newLang)
            }
        }

        // Accent color theme
        when (storage.getAccentTheme()) {
            LocationStorage.ACCENT_EMERALD -> rgAccent.check(R.id.rbAccentEmerald)
            LocationStorage.ACCENT_PURPLE -> rgAccent.check(R.id.rbAccentPurple)
            LocationStorage.ACCENT_AMBER -> rgAccent.check(R.id.rbAccentAmber)
            else -> rgAccent.check(R.id.rbAccentBlue)
        }
        rgAccent.setOnCheckedChangeListener { _, checkedId ->
            val newAccent = when (checkedId) {
                R.id.rbAccentEmerald -> LocationStorage.ACCENT_EMERALD
                R.id.rbAccentPurple -> LocationStorage.ACCENT_PURPLE
                R.id.rbAccentAmber -> LocationStorage.ACCENT_AMBER
                else -> LocationStorage.ACCENT_BLUE
            }
            if (newAccent != storage.getAccentTheme()) {
                storage.setAccentTheme(newAccent)
                recreate()
            }
        }

        ThemeManager.applyFullScreenTheme(this, storage, settingsRootScroll)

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
            packageManager.getPackageInfo(packageName, 0).versionName ?: "4.0"
        } catch (_: Exception) {
            "4.0"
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
                var apkDownloadUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkDownloadUrl = asset.optString("browser_download_url", "")
                            break
                        }
                    }
                }

                val currentVer = getCurrentVersionName()
                val isNewer = CoordinateParser.compareVersions(latestTag, currentVer) > 0

                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    btnCheckUpdates.isEnabled = true
                    if (isNewer) {
                        tvUpdateStatus.text = "يتوفر تحديث جديد: $latestTag (الحالي v$currentVer)"
                        AlertDialog.Builder(this)
                            .setTitle("${getString(R.string.update_available_title)} ($latestTag)")
                            .setMessage(releaseNotes.ifBlank { "يتوفر إصدار أحدث جاهز للتحميل والتثبيت من داخل التطبيق." })
                            .setPositiveButton(R.string.btn_download_update) { _, _ ->
                                if (!apkDownloadUrl.isNullOrBlank()) {
                                    downloadAndInstallApk(apkDownloadUrl, htmlUrl)
                                } else {
                                    openUrl(htmlUrl)
                                }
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

    private fun downloadAndInstallApk(apkUrl: String, fallbackPageUrl: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                this,
                "يرجى تفعيل خيار 'السماح من هذا المصدر' لتثبيت التحديث من داخل التطبيق",
                Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            } catch (_: Exception) {
                openUrl(apkUrl)
            }
            return
        }

        btnCheckUpdates.isEnabled = false
        pbUpdateDownload.visibility = View.VISIBLE
        pbUpdateDownload.progress = 0
        tvUpdateStatus.text = getString(R.string.downloading_update_format, 0)

        networkExecutor.execute {
            var conn: HttpURLConnection? = null
            try {
                val targetDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: cacheDir
                val outFile = File(targetDir, "LocationPin-update.apk")

                conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "LocationPin-Android")
                }

                val totalBytes = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(16384)
                        var downloaded = 0L
                        var lastPct = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    mainHandler.post {
                                        pbUpdateDownload.progress = pct
                                        tvUpdateStatus.text =
                                            getString(R.string.downloading_update_format, pct)
                                    }
                                }
                            }
                        }
                    }
                }

                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    btnCheckUpdates.isEnabled = true
                    pbUpdateDownload.visibility = View.GONE
                    tvUpdateStatus.text = "اكتمل التحميل — جارٍ فتح المثبّت…"
                    launchApkInstaller(outFile)
                }
            } catch (_: Exception) {
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    btnCheckUpdates.isEnabled = true
                    pbUpdateDownload.visibility = View.GONE
                    tvUpdateStatus.text = getString(R.string.download_update_failed)
                    Toast.makeText(this, getString(R.string.download_update_failed), Toast.LENGTH_LONG).show()
                    openUrl(fallbackPageUrl)
                }
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        try {
            val contentUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(installIntent)
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.download_update_failed), Toast.LENGTH_LONG).show()
        }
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
