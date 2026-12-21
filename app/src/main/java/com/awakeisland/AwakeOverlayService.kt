package com.awakeisland

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.core.app.NotificationCompat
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

class AwakeOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tickerJob: Job? = null

    private lateinit var prefsStore: PrefsStore
    private lateinit var windowManager: WindowManager
    private lateinit var powerManager: PowerManager
    private lateinit var keyguardManager: KeyguardManager
    private lateinit var inputMethodManager: InputMethodManager
    private lateinit var usageStatsManager: UsageStatsManager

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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true

        prefsStore = PrefsStore(this)
        windowManager = getSystemService(WindowManager::class.java)
        powerManager = getSystemService(PowerManager::class.java)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        inputMethodManager = getSystemService(InputMethodManager::class.java)
        usageStatsManager = getSystemService(UsageStatsManager::class.java)

        stats = prefsStore.loadDailyStats()
        launcherPackage = resolveDefaultLauncherPackage()

        startAsForeground()

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        prefsStore.prefs.registerOnSharedPreferenceChangeListener(prefListener)
        registerScreenReceiver()
        attachFloatingIsland()
        detectForegroundApp()
        applyIslandVisibility()

        if (powerManager.isInteractive && !keyguardManager.isKeyguardLocked) {
            startTickerIfAwake()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyIslandVisibility(newConfig.orientation)
        if (newConfig.orientation != Configuration.ORIENTATION_LANDSCAPE) {
            updateIslandPosition()
        }
    }

    override fun onDestroy() {
        isRunning = false
        stopTickerAndPersist()
        runCatching { prefsStore.prefs.unregisterOnSharedPreferenceChangeListener(prefListener) }
        runCatching { unregisterReceiver(screenReceiver) }
        detachOverlay()
        detachFloatingIsland()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "AwakeIsland Timer",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(false)
            description = "Keeps the screen-awake timer pill active while your screen is on."
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AwakeIsland")
            .setContentText("Tracking screen-awake time")
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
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
        detectForegroundApp()
        refreshIslandDisplay()
        applyIslandVisibility()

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
        detectForegroundApp()

        stats = stats.copy(totalSeconds = stats.totalSeconds + 1L)
        if (!isHome) {
            val pkg = currentAppPackage
            if (pkg != null) {
                val prev = stats.appSeconds[pkg] ?: 0L
                stats.appSeconds[pkg] = prev + 1L
            }
        }

        refreshIslandDisplay()
        applyIslandVisibility()

        if (stats.totalSeconds % 5L == 0L) {
            prefsStore.saveDailyStats(stats)
        }
    }

    private fun detectForegroundApp() {
        val end = System.currentTimeMillis()
        val start = end - 10_000L
        val events = runCatching { usageStatsManager.queryEvents(start, end) }.getOrNull() ?: return
        val event = UsageEvents.Event()
        var latestPkg: String? = null
        var latestTime = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && event.timeStamp >= latestTime) {
                val pkg = event.packageName ?: continue
                if (pkg == SYSTEM_UI_PACKAGE || pkg == packageName || isInputMethodPackage(pkg)) {
                    continue
                }
                latestPkg = pkg
                latestTime = event.timeStamp
            }
        }

        if (latestPkg != null) {
            val nowHome = (latestPkg == launcherPackage)
            if (latestPkg != currentAppPackage || nowHome != isHome) {
                currentAppPackage = latestPkg
                isHome = nowHome
            }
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
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(homeIntent)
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
        private const val CHANNEL_ID = "awake_island_timer"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
