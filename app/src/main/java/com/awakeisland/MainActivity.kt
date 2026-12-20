package com.awakeisland

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var prefsStore: PrefsStore

    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var btnEnableAccessibility: TextView
    private lateinit var btnPauseAccessibility: TextView
    private lateinit var tvBatteryStatus: TextView
    private lateinit var btnIgnoreBattery: TextView
    private lateinit var seekOffsetX: SeekBar
    private lateinit var tvOffsetXValue: TextView
    private lateinit var seekOffsetY: SeekBar
    private lateinit var tvOffsetYValue: TextView
    private lateinit var switchShowInApps: SwitchCompat
    private lateinit var switchLockOnClose: SwitchCompat
    private lateinit var tvCloseBehaviorSubtitle: TextView
    private lateinit var tvHeaderVersion: TextView
    private lateinit var tvCurrentVersion: TextView
    private lateinit var etOtaRepo: EditText
    private lateinit var tvUpdateStatus: TextView
    private lateinit var btnCheckUpdate: TextView

    private val uiScope = CoroutineScope(Dispatchers.Main.immediate + Job())
    private var pendingRelease: OtaUpdater.ReleaseInfo? = null
    private var isUpdating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefsStore = PrefsStore(this)

        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        btnEnableAccessibility = findViewById(R.id.btnEnableAccessibility)
        btnPauseAccessibility = findViewById(R.id.btnPauseAccessibility)
        tvBatteryStatus = findViewById(R.id.tvBatteryStatus)
        btnIgnoreBattery = findViewById(R.id.btnIgnoreBattery)
        seekOffsetX = findViewById(R.id.seekOffsetX)
        tvOffsetXValue = findViewById(R.id.tvOffsetXValue)
        seekOffsetY = findViewById(R.id.seekOffsetY)
        tvOffsetYValue = findViewById(R.id.tvOffsetYValue)
        switchShowInApps = findViewById(R.id.switchShowInApps)
        switchLockOnClose = findViewById(R.id.switchLockOnClose)
        tvCloseBehaviorSubtitle = findViewById(R.id.tvCloseBehaviorSubtitle)
        tvHeaderVersion = findViewById(R.id.tvHeaderVersion)
        tvCurrentVersion = findViewById(R.id.tvCurrentVersion)
        etOtaRepo = findViewById(R.id.etOtaRepo)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)

        setupListeners()
        loadInitialValues()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    @SuppressLint("BatteryLife")
    private fun setupListeners() {
        btnEnableAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnPauseAccessibility.setOnClickListener {
            if (FocusAccessibilityService.requestPauseForPayments()) {
                btnPauseAccessibility.postDelayed({ refreshStatuses() }, 250L)
            }
        }

        btnIgnoreBattery.setOnClickListener {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }

        seekOffsetX.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val offset = progress - OFFSET_CENTER
                tvOffsetXValue.text = "$offset px"
                if (fromUser) {
                    prefsStore.offsetX = offset
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        seekOffsetY.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val offset = progress - OFFSET_CENTER
                tvOffsetYValue.text = "$offset px"
                if (fromUser) {
                    prefsStore.offsetY = offset
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        switchShowInApps.setOnCheckedChangeListener { _, isChecked ->
            prefsStore.showInApps = isChecked
        }

        switchLockOnClose.setOnCheckedChangeListener { _, isChecked ->
            prefsStore.lockScreenOnClose = isChecked
            updateCloseBehaviorSubtitle(isChecked)
        }

        btnCheckUpdate.setOnClickListener {
            if (isUpdating) return@setOnClickListener
            val release = pendingRelease
            if (release != null) {
                downloadAndInstall(release)
            } else {
                checkForUpdates()
            }
        }
    }

    private fun currentVersionName(): String {
        return runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
        }.getOrDefault("1.0")
    }

    private fun checkForUpdates() {
        val repo = etOtaRepo.text.toString().trim()
        prefsStore.otaRepo = repo
        if (repo.isEmpty()) {
            tvUpdateStatus.text = "Enter a GitHub repo (e.g. owner/awake-island)."
            tvUpdateStatus.setTextColor(Color.parseColor("#FFD166"))
            return
        }

        isUpdating = true
        btnCheckUpdate.text = "Checking..."
        tvUpdateStatus.text = "Checking GitHub Releases..."
        tvUpdateStatus.setTextColor(Color.parseColor("#8E8E93"))

        uiScope.launch {
            when (val result = OtaUpdater.checkForUpdate(repo, currentVersionName())) {
                is OtaUpdater.CheckResult.UpdateAvailable -> {
                    pendingRelease = result.release
                    tvUpdateStatus.text = "Update available: v${result.release.versionName}"
                    tvUpdateStatus.setTextColor(Color.parseColor("#6EE7B7"))
                    btnCheckUpdate.text = "Download & Install v${result.release.versionName}"
                }
                is OtaUpdater.CheckResult.UpToDate -> {
                    pendingRelease = null
                    tvUpdateStatus.text = "Up to date (v${result.currentVersion})."
                    tvUpdateStatus.setTextColor(Color.parseColor("#6EE7B7"))
                    btnCheckUpdate.text = "Check for Updates"
                }
                is OtaUpdater.CheckResult.Error -> {
                    pendingRelease = null
                    tvUpdateStatus.text = result.message
                    tvUpdateStatus.setTextColor(Color.parseColor("#FF6B6B"))
                    btnCheckUpdate.text = "Check for Updates"
                }
            }
            isUpdating = false
        }
    }

    private fun downloadAndInstall(release: OtaUpdater.ReleaseInfo) {
        if (!packageManager.canRequestPackageInstalls()) {
            tvUpdateStatus.text = "Allow \"Install unknown apps\" for AwakeIsland, then tap again."
            tvUpdateStatus.setTextColor(Color.parseColor("#FFD166"))
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
            return
        }

        isUpdating = true
        btnCheckUpdate.text = "Downloading 0%"
        tvUpdateStatus.text = "Downloading v${release.versionName}..."
        tvUpdateStatus.setTextColor(Color.parseColor("#8E8E93"))

        uiScope.launch {
            val result = OtaUpdater.downloadApk(this@MainActivity, release.downloadUrl) { pct ->
                btnCheckUpdate.text = "Downloading $pct%"
            }
            result.onSuccess { apkFile ->
                tvUpdateStatus.text = "Launching installer for v${release.versionName}..."
                tvUpdateStatus.setTextColor(Color.parseColor("#6EE7B7"))
                btnCheckUpdate.text = "Install v${release.versionName}"
                OtaUpdater.launchInstaller(this@MainActivity, apkFile)
            }.onFailure { err ->
                tvUpdateStatus.text = err.localizedMessage ?: "Download failed"
                tvUpdateStatus.setTextColor(Color.parseColor("#FF6B6B"))
                btnCheckUpdate.text = "Retry Download"
            }
            isUpdating = false
        }
    }

    private fun loadInitialValues() {
        val x = prefsStore.offsetX.coerceIn(-OFFSET_CENTER, OFFSET_CENTER)
        val y = prefsStore.offsetY.coerceIn(-OFFSET_CENTER, OFFSET_CENTER)
        seekOffsetX.progress = x + OFFSET_CENTER
        tvOffsetXValue.text = "$x px"
        seekOffsetY.progress = y + OFFSET_CENTER
        tvOffsetYValue.text = "$y px"

        switchShowInApps.isChecked = prefsStore.showInApps

        val lockOnClose = prefsStore.lockScreenOnClose
        switchLockOnClose.isChecked = lockOnClose
        updateCloseBehaviorSubtitle(lockOnClose)

        val versionStr = "v${currentVersionName()}"
        tvHeaderVersion.text = versionStr
        tvCurrentVersion.text = versionStr
        etOtaRepo.setText(prefsStore.otaRepo)
    }

    private fun updateCloseBehaviorSubtitle(lockOnClose: Boolean) {
        tvCloseBehaviorSubtitle.text = if (lockOnClose) {
            "Exit App + Lock Screen"
        } else {
            "Exit App Only"
        }
    }

    private fun refreshStatuses() {
        val accessibilityEnabled = isAccessibilityServiceEnabled()
        if (accessibilityEnabled) {
            tvAccessibilityStatus.text = "ACTIVE"
            tvAccessibilityStatus.setTextColor(Color.parseColor("#6EE7B7"))
            btnPauseAccessibility.visibility = android.view.View.VISIBLE
        } else {
            tvAccessibilityStatus.text = "DISABLED"
            tvAccessibilityStatus.setTextColor(Color.parseColor("#FF6B6B"))
            btnPauseAccessibility.visibility = android.view.View.GONE
        }

        val pm = getSystemService(PowerManager::class.java)
        val ignoringBattery = pm.isIgnoringBatteryOptimizations(packageName)
        if (ignoringBattery) {
            tvBatteryStatus.text = "UNRESTRICTED"
            tvBatteryStatus.setTextColor(Color.parseColor("#6EE7B7"))
        } else {
            tvBatteryStatus.text = "OPTIMIZED"
            tvBatteryStatus.setTextColor(Color.parseColor("#FFD166"))
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expectedComponent = ComponentName(this, FocusAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentName = ComponentName.unflattenFromString(splitter.next())
            if (componentName == expectedComponent) {
                return true
            }
        }
        return false
    }

    companion object {
        private const val OFFSET_CENTER = 150
    }
}
