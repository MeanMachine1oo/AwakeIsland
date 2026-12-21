package com.awakeisland

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.PowerManager
import android.provider.Settings
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var prefsStore: PrefsStore

    private lateinit var tvOverlayStatus: TextView
    private lateinit var btnGrantOverlay: TextView
    private lateinit var tvUsageStatus: TextView
    private lateinit var btnGrantUsage: TextView
    private lateinit var tvServiceStatus: TextView
    private lateinit var btnToggleService: TextView
    private lateinit var tvBatteryStatus: TextView
    private lateinit var btnIgnoreBattery: TextView
    private lateinit var seekOffsetX: SeekBar
    private lateinit var tvOffsetXValue: TextView
    private lateinit var seekOffsetY: SeekBar
    private lateinit var tvOffsetYValue: TextView
    private lateinit var switchShowInApps: SwitchCompat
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

        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        btnGrantOverlay = findViewById(R.id.btnGrantOverlay)
        tvUsageStatus = findViewById(R.id.tvUsageStatus)
        btnGrantUsage = findViewById(R.id.btnGrantUsage)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        btnToggleService = findViewById(R.id.btnToggleService)
        tvBatteryStatus = findViewById(R.id.tvBatteryStatus)
        btnIgnoreBattery = findViewById(R.id.btnIgnoreBattery)
        seekOffsetX = findViewById(R.id.seekOffsetX)
        tvOffsetXValue = findViewById(R.id.tvOffsetXValue)
        seekOffsetY = findViewById(R.id.seekOffsetY)
        tvOffsetYValue = findViewById(R.id.tvOffsetYValue)
        switchShowInApps = findViewById(R.id.switchShowInApps)
        tvHeaderVersion = findViewById(R.id.tvHeaderVersion)
        tvCurrentVersion = findViewById(R.id.tvCurrentVersion)
        etOtaRepo = findViewById(R.id.etOtaRepo)
        tvUpdateStatus = findViewById(R.id.tvUpdateStatus)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)

        setupListeners()
        loadInitialValues()
    }

    override fun onResume() {
        super.onResume()
        if (Settings.canDrawOverlays(this) && hasUsageStatsPermission() && !AwakeOverlayService.isRunning) {
            ContextCompat.startForegroundService(this, Intent(this, AwakeOverlayService::class.java))
        }
        refreshStatuses()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    @SuppressLint("BatteryLife")
    private fun setupListeners() {
        btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        btnGrantUsage.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        btnToggleService.setOnClickListener {
            if (AwakeOverlayService.isRunning) {
                stopService(Intent(this, AwakeOverlayService::class.java))
                btnToggleService.postDelayed({ refreshStatuses() }, 200L)
            } else if (Settings.canDrawOverlays(this) && hasUsageStatsPermission()) {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, AwakeOverlayService::class.java)
                )
                btnToggleService.postDelayed({ refreshStatuses() }, 200L)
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

    private fun loadInitialValues() {
        val x = prefsStore.offsetX.coerceIn(-OFFSET_CENTER, OFFSET_CENTER)
        val y = prefsStore.offsetY.coerceIn(-OFFSET_CENTER, OFFSET_CENTER)
        seekOffsetX.progress = x + OFFSET_CENTER
        tvOffsetXValue.text = "$x px"
        seekOffsetY.progress = y + OFFSET_CENTER
        tvOffsetYValue.text = "$y px"

        switchShowInApps.isChecked = prefsStore.showInApps

        val versionStr = "v${currentVersionName()}"
        tvHeaderVersion.text = versionStr
        tvCurrentVersion.text = versionStr
        etOtaRepo.setText(prefsStore.otaRepo)
    }

    private fun refreshStatuses() {
        val overlayGranted = Settings.canDrawOverlays(this)
        if (overlayGranted) {
            tvOverlayStatus.text = "ACTIVE"
            tvOverlayStatus.setTextColor(Color.parseColor("#6EE7B7"))
        } else {
            tvOverlayStatus.text = "MISSING"
            tvOverlayStatus.setTextColor(Color.parseColor("#FF6B6B"))
        }

        val usageGranted = hasUsageStatsPermission()
        if (usageGranted) {
            tvUsageStatus.text = "ACTIVE"
            tvUsageStatus.setTextColor(Color.parseColor("#6EE7B7"))
        } else {
            tvUsageStatus.text = "MISSING"
            tvUsageStatus.setTextColor(Color.parseColor("#FF6B6B"))
        }

        val running = AwakeOverlayService.isRunning
        if (running) {
            tvServiceStatus.text = "RUNNING"
            tvServiceStatus.setTextColor(Color.parseColor("#6EE7B7"))
            btnToggleService.text = "Stop Floating Timer"
        } else {
            tvServiceStatus.text = "STOPPED"
            tvServiceStatus.setTextColor(Color.parseColor("#FFD166"))
            btnToggleService.text = "Start Floating Timer"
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

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(AppOpsManager::class.java)
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun currentVersionName(): String {
        return runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "2.0"
        }.getOrDefault("2.0")
    }

    private fun checkForUpdates() {
        val repo = etOtaRepo.text.toString().trim()
        prefsStore.otaRepo = repo
        if (repo.isEmpty()) {
            tvUpdateStatus.text = "Enter a GitHub repo (e.g. MeanMachine1oo/AwakeIsland)."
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

    companion object {
        private const val OFFSET_CENTER = 150
    }
}
