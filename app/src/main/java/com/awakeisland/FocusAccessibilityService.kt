package com.awakeisland

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate

class FocusAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tickerJob: Job? = null

    private lateinit var prefsStore: PrefsStore
    private lateinit var windowManager: WindowManager
    private lateinit var powerManager: PowerManager
    private lateinit var keyguardManager: KeyguardManager
    private lateinit var inputMethodManager: InputMethodManager

    private var islandView: FloatingIslandView? = null
    private var islandParams: WindowManager.LayoutParams? = null
    private var overlayView: BreathingOverlayView? = null

    private lateinit var stats: PrefsStore.DailyStats
    private var launcherPackage: String? = null
    private var currentAppPackage: String? = null
    private var isHome: Boolean = true

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PrefsStore.KEY_OFFSET_X || key == PrefsStore.KEY_OFFSET_Y) {
            updateIslandPosition()
        } else if (key == PrefsStore.KEY_SHOW_IN_APPS) {
            applyIslandVisibility()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    stopTickerAndPersist()
                }
                Intent.ACTION_USER_PRESENT -> {
                    startTickerIfAwake()
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (!keyguardManager.isKeyguardLocked) {
                        startTickerIfAwake()
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        prefsStore = PrefsStore(this)
        windowManager = getSystemService(WindowManager::class.java)
        powerManager = getSystemService(PowerManager::class.java)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        inputMethodManager = getSystemService(InputMethodManager::class.java)

        stats = prefsStore.loadDailyStats()
        launcherPackage = resolveDefaultLauncherPackage()

        prefsStore.prefs.registerOnSharedPreferenceChangeListener(prefListener)
        registerScreenReceiver()
        attachFloatingIsland()
        applyIslandVisibility()

        if (powerManager.isInteractive && !keyguardManager.isKeyguardLocked) {
            startTickerIfAwake()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return

        if (pkg == SYSTEM_UI_PACKAGE || pkg == packageName || isInputMethodPackage(pkg)) {
            return
        }

        val nowHome = (pkg == launcherPackage)
        if (pkg != currentAppPackage || nowHome != isHome) {
            currentAppPackage = pkg
            isHome = nowHome
            refreshIslandDisplay()
            applyIslandVisibility()
        }
    }

    override fun onInterrupt() {
        stopTickerAndPersist()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyIslandVisibility(newConfig.orientation)
        if (newConfig.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            updateIslandPosition()
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopTickerAndPersist()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        stopTickerAndPersist()
        runCatching { prefsStore.prefs.unregisterOnSharedPreferenceChangeListener(prefListener) }
        runCatching { unregisterReceiver(screenReceiver) }
        detachOverlay()
        detachFloatingIsland()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun registerScreenReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    private fun startTickerIfAwake() {
        if (!powerManager.isInteractive) return
        if (tickerJob?.isActive == true) return

        ensureCurrentDate()
        refreshIslandDisplay()

        tickerJob = serviceScope.launch {
            while (isActive) {
                delay(1000L)
                onSecondTick()
            }
        }
    }

    private fun stopTickerAndPersist() {
        tickerJob?.cancel()
        tickerJob = null
        if (::prefsStore.isInitialized && ::stats.isInitialized) {
            prefsStore.saveDailyStats(stats)
        }
    }

    private fun onSecondTick() {
        ensureCurrentDate()
        stats = stats.copy(totalSeconds = stats.totalSeconds + 1L)
        if (!isHome) {
            val pkg = currentAppPackage
            if (pkg != null) {
                val prev = stats.appSeconds[pkg] ?: 0L
                stats.appSeconds[pkg] = prev + 1L
            }
        }

        refreshIslandDisplay()

        if (stats.totalSeconds % 5L == 0L) {
            prefsStore.saveDailyStats(stats)
        }
        if (stats.totalSeconds % 60L == 0L) {
            islandView?.pulse()
        }
    }

    private fun ensureCurrentDate() {
        val today = LocalDate.now()
        if (stats.date != today) {
            stats = PrefsStore.DailyStats(today, 0L, mutableMapOf())
            prefsStore.saveDailyStats(stats)
        }
    }

    private fun refreshIslandDisplay() {
        val appSecs = if (!isHome && currentAppPackage != null) {
            stats.appSeconds[currentAppPackage] ?: 0L
        } else {
            null
        }
        islandView?.updateTime(appSecs, stats.totalSeconds, isHome)
    }

    private fun attachFloatingIsland() {
        if (islandView != null) return

        val (posX, posY) = computeIslandPosition()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = posX
            y = posY
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val view = FloatingIslandView(this).apply {
            setOnClickListener {
                triggerTapHaptic()
                showBreathingOverlay()
            }
        }

        islandParams = params
        islandView = view
        windowManager.addView(view, params)
        refreshIslandDisplay()
    }

    private fun detachFloatingIsland() {
        val view = islandView ?: return
        runCatching { windowManager.removeViewImmediate(view) }
        islandView = null
        islandParams = null
    }

    private fun updateIslandPosition() {
        val view = islandView ?: return
        val params = islandParams ?: return
        val (posX, posY) = computeIslandPosition()
        params.x = posX
        params.y = posY
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun computeIslandPosition(): Pair<Int, Int> {
        val cutout = windowManager.currentWindowMetrics.windowInsets.displayCutout
            ?.boundingRects
            ?.firstOrNull()
        val baseX = if (cutout != null) cutout.right + 16 else 48
        val baseY = cutout?.top ?: 24
        return Pair(baseX + prefsStore.offsetX, baseY + prefsStore.offsetY)
    }

    private fun applyIslandVisibility(
        orientation: Int = resources.configuration.orientation
    ) {
        val shouldShow = (isHome || prefsStore.showInApps) &&
            orientation != Configuration.ORIENTATION_LANDSCAPE
        islandView?.visibility = if (shouldShow) View.VISIBLE else View.GONE
    }

    private fun showBreathingOverlay() {
        if (overlayView != null) return
        val island = islandView ?: return
        val params = islandParams ?: return

        val originX = params.x + island.width / 2
        val originY = params.y + island.height / 2

        val pkg = currentAppPackage
        val displayText = if (!isHome && pkg != null) {
            val appName = resolveAppLabel(pkg)
            val appSecs = stats.appSeconds[pkg] ?: 0L
            "$appName · ${PrefsStore.formatDuration(appSecs)}"
        } else {
            "Screen Awake · ${PrefsStore.formatDuration(stats.totalSeconds)}"
        }

        val overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val view = BreathingOverlayView(
            context = this,
            appDisplayText = displayText,
            originX = originX,
            originY = originY,
            onCloseApp = {
                detachOverlay()
                performGlobalAction(GLOBAL_ACTION_HOME)
                if (prefsStore.lockScreenOnClose) {
                    serviceScope.launch {
                        delay(120L)
                        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                    }
                }
            },
            onStay = {
                detachOverlay()
            }
        )

        overlayView = view
        windowManager.addView(view, overlayParams)
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        runCatching { windowManager.removeViewImmediate(view) }
        overlayView = null
    }

    private fun resolveDefaultLauncherPackage(): String? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolveInfo = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolveInfo?.activityInfo?.packageName
    }

    private fun isInputMethodPackage(pkg: String): Boolean {
        return inputMethodManager.enabledInputMethodList.any { it.packageName == pkg } ||
            inputMethodManager.inputMethodList.any { it.packageName == pkg }
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrElse { pkg }
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"

        @Volatile
        private var activeInstance: FocusAccessibilityService? = null

        fun requestPauseForPayments(): Boolean {
            val service = activeInstance ?: return false
            service.disableSelf()
            return true
        }
    }
}
