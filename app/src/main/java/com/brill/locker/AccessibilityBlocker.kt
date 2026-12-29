package com.brill.locker

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

class AccessibilityBlocker : AccessibilityService() {

    companion object {
        private const val TAG = "AccessibilityBlocker"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val ANDROID_FRAMEWORK_PACKAGE = "android"
        private const val TIMER_TICK_MS = 500L
        private const val SCHEDULE_CHECK_CHUNK_MS = 60_000L
        private const val BRING_TO_FRONT_THROTTLE_MS = 400L

        internal const val VOLUME_DIALOG_RESTORE_DELAY_MS = 4_000L
        internal const val TRANSIENT_DIALOG_RESTORE_DELAY_MS = 8_000L

        private const val OVERLAY_BG_COLOR = 0xFFFFF0F5.toInt()
        private const val OVERLAY_MAIN_PINK = 0xFFFF8DA1.toInt()
        private const val OVERLAY_TEXT_SECONDARY = 0xFF9E8489.toInt()

        private val ALLOWED_SYSTEM_UI_KEYWORDS = listOf(
            "GlobalActions",
            "Keyguard",
            "VolumeDialog",
            "Biometric",
            "EmergencyDialer"
        )

        private val ALLOWED_EMERGENCY_EXACT_PACKAGES = setOf(
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.emergency",
            "com.android.incallui",
            "com.android.dialer",
            "com.google.android.dialer"
        )

        private val ALLOWED_EMERGENCY_PACKAGE_KEYWORDS = listOf(
            "incallui",
            "telecom",
            "dialer",
            "emergencydialer"
        )

        @Volatile
        var isBlocking: Boolean = false

        @Volatile
        private var activeInstanceRef: WeakReference<AccessibilityBlocker>? = null

        private val _isConnectedFlow = MutableStateFlow(false)
        val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

        val isServiceConnected: Boolean
            get() = _isConnectedFlow.value

        internal fun isAllowedSystemUiClass(className: String?): Boolean {
            if (className.isNullOrEmpty()) return false
            return ALLOWED_SYSTEM_UI_KEYWORDS.any { keyword ->
                className.contains(keyword, ignoreCase = true)
            }
        }

        internal fun transientDialogRestoreDelayMs(className: String?): Long? {
            if (className.isNullOrEmpty()) return null
            return when {
                className.contains("VolumeDialog", ignoreCase = true) -> VOLUME_DIALOG_RESTORE_DELAY_MS
                className.contains("GlobalActions", ignoreCase = true) ||
                    className.contains("Biometric", ignoreCase = true) -> TRANSIENT_DIALOG_RESTORE_DELAY_MS
                else -> null
            }
        }

        internal fun isAllowedEmergencyPackage(packageName: String?): Boolean {
            if (packageName.isNullOrBlank()) return false
            val normalized = packageName.trim().lowercase()
            if (normalized in ALLOWED_EMERGENCY_EXACT_PACKAGES) return true
            return ALLOWED_EMERGENCY_PACKAGE_KEYWORDS.any { keyword ->
                normalized.contains(keyword)
            }
        }

        internal fun isKeyguardLocked(context: Context): Boolean {
            return try {
                val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                km?.isKeyguardLocked == true
            } catch (_: Exception) {
                false
            }
        }

        fun shouldSuppressBringToFront(context: Context? = null): Boolean {
            val service = activeInstanceRef?.get()
            if (service != null) {
                return service.isInAllowedEmergencyWindow ||
                    service.isTransientDialogActive ||
                    isKeyguardLocked(service)
            }
            return context != null && isKeyguardLocked(context)
        }

        internal fun notifyLockStarted(unlockTimestamp: Long) {
            isBlocking = true
            activeInstanceRef?.get()?.startLockEnforcement(unlockTimestamp)
        }

        internal fun onLockStarted(unlockTimestamp: Long) {
            notifyLockStarted(unlockTimestamp)
        }

        internal fun onUnlockCleanup() {
            isBlocking = false
            activeInstanceRef?.get()?.stopLockEnforcement()
        }

        internal fun requestBringMainActivityToFront() {
            val service = activeInstanceRef?.get() ?: return
            service.runOnMainThread {
                if (service.isEffectivelyBlocking() && !shouldSuppressBringToFront(service)) {
                    service.setOverlayVisible(true)
                    service.bringMainActivityToFront(force = true)
                }
            }
        }

        fun notifyScheduleUpdated() {
            val service = activeInstanceRef?.get() ?: return
            service.runOnMainThread {
                service.schedulePendingStartCheck()
            }
        }

        fun triggerScheduledLockIfDue(context: Context): Job? {
            val appContext = context.applicationContext
            if (LockStateManager.isLockActive(appContext)) return null

            val schedule = LockStateManager.getScheduledLock(appContext) ?: return null
            val now = System.currentTimeMillis()
            return when (LockStateManager.classifySchedule(schedule, now)) {
                ScheduleStatus.ACTIVE -> {
                    val service = activeInstanceRef?.get()
                    if (service == null || !isServiceConnected) {
                        // Service is not currently bound; keep the schedule persisted so
                        // onServiceConnected() -> recoverLockStateIfNeeded() activates it cleanly once bound.
                        return null
                    }
                    LockStateManager.activateLockNow(appContext, schedule.endTimestamp, service.serviceScope)
                }

                ScheduleStatus.PENDING -> {
                    ScheduleAlarmManager.scheduleStartAlarm(appContext, schedule.startTimestamp)
                    notifyScheduleUpdated()
                    null
                }

                ScheduleStatus.EXPIRED -> {
                    LockStateManager.clearScheduledLock(appContext)
                    notifyScheduleUpdated()
                    null
                }
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var countdownTextView: TextView? = null
    private var isTimerRunning = false
    private var lastBringToFrontElapsedMs = 0L

    @Volatile
    private var isInAllowedEmergencyWindow = false

    @Volatile
    private var isTransientDialogActive = false

    private var wasKeyguardLocked = false

    private val transientRestoreRunnable = Runnable {
        isTransientDialogActive = false
        if (isEffectivelyBlocking() && !isKeyguardLocked(this) && !isInAllowedEmergencyWindow) {
            setOverlayVisible(true)
        }
    }

    private val scheduledStartRunnable = Runnable {
        schedulePendingStartCheck()
    }

    private val authoritativeTickRunnable = object : Runnable {
        override fun run() {
            if (!isTimerRunning) return

            val unlockTimestamp = LockStateManager.getUnlockTimestamp(this@AccessibilityBlocker)
            if (unlockTimestamp <= 0L) {
                stopLockEnforcement()
                return
            }

            val remainingMillis = unlockTimestamp - System.currentTimeMillis()
            if (remainingMillis <= 0L) {
                LockStateManager.updateRemainingSeconds(0L)
                countdownTextView?.text = LockStateManager.formatCountdown(0L)
                LockStateManager.unlockAndCleanup(this@AccessibilityBlocker, serviceScope)
                return
            }

            val remainingSeconds = LockStateManager.calculateRemainingSeconds(remainingMillis)
            LockStateManager.updateRemainingSeconds(remainingSeconds)
            countdownTextView?.text = LockStateManager.formatCountdown(remainingSeconds)

            val keyguardLockedNow = isKeyguardLocked(this@AccessibilityBlocker)
            if (keyguardLockedNow) {
                wasKeyguardLocked = true
                setOverlayVisible(false)
            } else if (wasKeyguardLocked) {
                wasKeyguardLocked = false
                if (!isInAllowedEmergencyWindow && !isTransientDialogActive) {
                    setOverlayVisible(true)
                    bringMainActivityToFront(force = true)
                }
            }

            mainHandler.postDelayed(this, TIMER_TICK_MS)
        }
    }

    private fun runOnMainThread(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    private fun isEffectivelyBlocking(): Boolean {
        return LockStateManager.isLockActive(this, isBlocking)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!serviceScope.coroutineContext[kotlinx.coroutines.Job]!!.isActive) {
            serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        activeInstanceRef = WeakReference(this)
        _isConnectedFlow.value = true

        recoverLockStateIfNeeded()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cancelPendingStartCheck()
        stopLockEnforcement()
        if (activeInstanceRef?.get() === this) {
            activeInstanceRef = null
        }
        _isConnectedFlow.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cancelPendingStartCheck()
        stopLockEnforcement()
        mainHandler.removeCallbacksAndMessages(null)
        if (activeInstanceRef?.get() === this) {
            activeInstanceRef = null
        }
        _isConnectedFlow.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun recoverLockStateIfNeeded() {
        val unlockTimestamp = LockStateManager.getUnlockTimestamp(this)
        val now = System.currentTimeMillis()
        when {
            LockStateManager.isLockTimestampActive(unlockTimestamp, now) -> {
                LockStateManager.restoreLockedSession(this, unlockTimestamp, now)
                LockStateManager.muteAndSaveVolumes(this)
                LockStateManager.enableDnd(this)
                ScheduleAlarmManager.scheduleEndAlarm(this, unlockTimestamp)
                startLockEnforcement(unlockTimestamp)
                if (!isKeyguardLocked(this)) {
                    bringMainActivityToFront(force = true)
                }
                return
            }
            unlockTimestamp > 0L -> {
                // Lock expired while device was powered off or service was stopped
                LockStateManager.unlockAndCleanup(this, serviceScope)
            }
            else -> {
                isBlocking = false
                removeOverlay()
            }
        }

        // Recover any persisted scheduled lock (e.g., after device reboot)
        val schedule = LockStateManager.getScheduledLock(this) ?: return
        when (LockStateManager.classifySchedule(schedule, now)) {
            ScheduleStatus.ACTIVE -> {
                LockStateManager.activateLockNow(this, schedule.endTimestamp, serviceScope)
            }

            ScheduleStatus.PENDING -> {
                ScheduleAlarmManager.scheduleStartAlarm(this, schedule.startTimestamp)
                schedulePendingStartCheck()
            }

            ScheduleStatus.EXPIRED -> {
                LockStateManager.clearScheduledLock(this)
            }
        }
    }

    private fun schedulePendingStartCheck() {
        mainHandler.removeCallbacks(scheduledStartRunnable)
        if (isEffectivelyBlocking()) return

        val schedule = LockStateManager.getScheduledLock(this) ?: return
        val now = System.currentTimeMillis()
        when (LockStateManager.classifySchedule(schedule, now)) {
            ScheduleStatus.ACTIVE -> {
                LockStateManager.activateLockNow(this, schedule.endTimestamp, serviceScope)
            }

            ScheduleStatus.PENDING -> {
                val delayMs = (schedule.startTimestamp - now)
                    .coerceAtLeast(0L)
                    .coerceAtMost(SCHEDULE_CHECK_CHUNK_MS)
                mainHandler.postDelayed(scheduledStartRunnable, delayMs)
            }

            ScheduleStatus.EXPIRED -> {
                LockStateManager.clearScheduledLock(this)
            }
        }
    }

    private fun cancelPendingStartCheck() {
        mainHandler.removeCallbacks(scheduledStartRunnable)
    }

    private fun checkPendingScheduleIfDue() {
        val schedule = LockStateManager.scheduledLockFlow.value ?: return
        if (isEffectivelyBlocking()) return
        val now = System.currentTimeMillis()
        if (now >= schedule.startTimestamp) {
            schedulePendingStartCheck()
        }
    }

    private fun startLockEnforcement(unlockTimestamp: Long) {
        runOnMainThread {
            cancelPendingStartCheck()
            isInAllowedEmergencyWindow = false
            cancelTransientRestore()
            val keyguardLocked = isKeyguardLocked(this)
            wasKeyguardLocked = keyguardLocked
            val remainingSeconds = LockStateManager.calculateRemainingSeconds(
                unlockTimestamp - System.currentTimeMillis()
            )
            LockStateManager.updateRemainingSeconds(remainingSeconds)
            mountOverlayIfNeeded(remainingSeconds, startHidden = keyguardLocked)
            startAuthoritativeTimer()
        }
    }

    private fun stopLockEnforcement() {
        runOnMainThread {
            isInAllowedEmergencyWindow = false
            wasKeyguardLocked = false
            cancelTransientRestore()
            stopAuthoritativeTimer()
            removeOverlay()
        }
    }

    private fun hideOverlayForTransientDialog(delayMs: Long) {
        isTransientDialogActive = true
        setOverlayVisible(false)
        mainHandler.removeCallbacks(transientRestoreRunnable)
        mainHandler.postDelayed(transientRestoreRunnable, delayMs)
    }

    private fun cancelTransientRestore() {
        isTransientDialogActive = false
        mainHandler.removeCallbacks(transientRestoreRunnable)
    }

    private fun startAuthoritativeTimer() {
        mainHandler.removeCallbacks(authoritativeTickRunnable)
        isTimerRunning = true
        mainHandler.post(authoritativeTickRunnable)
    }

    private fun stopAuthoritativeTimer() {
        isTimerRunning = false
        mainHandler.removeCallbacks(authoritativeTickRunnable)
    }

    private fun mountOverlayIfNeeded(initialSeconds: Long, startHidden: Boolean) {
        val wm = windowManager ?: (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?.also { windowManager = it } ?: return

        val existing = overlayView
        if (existing != null) {
            countdownTextView?.text = LockStateManager.formatCountdown(initialSeconds)
            existing.visibility = if (startHidden) View.GONE else View.VISIBLE
            return
        }

        val density = resources.displayMetrics.density
        val widthDp = resources.displayMetrics.widthPixels / density
        val heightDp = resources.displayMetrics.heightPixels / density
        val timerTextSizeSp = when {
            widthDp < 320f || heightDp < 300f -> 48f
            widthDp < 400f || heightDp < 420f -> 64f
            else -> 80f
        }
        val horizontalPaddingPx = (24f * density).toInt()
        val labelTopMarginPx = (8f * density).toInt()

        val countdownView = TextView(this).apply {
            text = LockStateManager.formatCountdown(initialSeconds)
            setTextColor(OVERLAY_MAIN_PINK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, timerTextSizeSp)
            typeface = Typeface.DEFAULT_BOLD
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setAutoSizeTextTypeUniformWithConfiguration(
                24,
                timerTextSizeSp.toInt(),
                2,
                TypedValue.COMPLEX_UNIT_SP
            )
        }

        val labelView = TextView(this).apply {
            text = getString(R.string.focus_mode_label)
            setTextColor(OVERLAY_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            letterSpacing = 0.25f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = labelTopMarginPx
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(OVERLAY_BG_COLOR)
            setPadding(horizontalPaddingPx, 0, horizontalPaddingPx, 0)
            isClickable = true
            isLongClickable = true
            visibility = if (startHidden) View.GONE else View.VISIBLE
            addView(countdownView)
            addView(labelView)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.CENTER
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        try {
            wm.addView(root, params)
            overlayView = root
            countdownTextView = countdownView
        } catch (e: Exception) {
            Log.w(TAG, "Failed to mount accessibility overlay", e)
        }
    }

    private fun setOverlayVisible(visible: Boolean) {
        val current = overlayView
        if (current == null) {
            if (visible && isEffectivelyBlocking()) {
                val unlockTs = LockStateManager.getUnlockTimestamp(this)
                val secs = LockStateManager.calculateRemainingSeconds(unlockTs - System.currentTimeMillis())
                mountOverlayIfNeeded(secs, startHidden = false)
            }
            return
        }
        val targetVisibility = if (visible) View.VISIBLE else View.GONE
        if (current.visibility != targetVisibility) {
            current.visibility = targetVisibility
        }
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        overlayView = null
        countdownTextView = null
        try {
            windowManager?.removeViewImmediate(view)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove accessibility overlay", e)
        }
    }

    private fun bringMainActivityToFront(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastBringToFrontElapsedMs < BRING_TO_FRONT_THROTTLE_MS) {
            return
        }
        lastBringToFrontElapsedMs = now
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to bring MainActivity to front", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // Lightweight O(1) check so pending scheduled locks fire promptly when device is awake
        checkPendingScheduleIfDue()

        if (!isEffectivelyBlocking()) return

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val pkgName = event.packageName?.toString() ?: return
        val className = event.className?.toString()

        // Always allow phone / in-call / telecom / emergency dialer windows
        if (isAllowedEmergencyPackage(pkgName) ||
            className?.contains("EmergencyDialer", ignoreCase = true) == true
        ) {
            cancelTransientRestore()
            isInAllowedEmergencyWindow = true
            setOverlayVisible(false)
            return
        }

        if (pkgName == SYSTEM_UI_PACKAGE) {
            val transientDelay = transientDialogRestoreDelayMs(className)
            if (transientDelay != null) {
                hideOverlayForTransientDialog(transientDelay)
                return
            }
            if (isAllowedSystemUiClass(className)) {
                cancelTransientRestore()
                wasKeyguardLocked = isKeyguardLocked(this) ||
                    (className?.contains("Keyguard", ignoreCase = true) == true)
                setOverlayVisible(false)
                return
            }
            // Dismiss notification shade / quick settings without kicking back to launcher
            isInAllowedEmergencyWindow = false
            cancelTransientRestore()
            if (!isKeyguardLocked(this)) {
                setOverlayVisible(true)
            }
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            return
        }

        if (pkgName == ANDROID_FRAMEWORK_PACKAGE) {
            val transientDelay = transientDialogRestoreDelayMs(className)
            if (transientDelay != null) {
                hideOverlayForTransientDialog(transientDelay)
                return
            }
            if (isAllowedSystemUiClass(className)) {
                cancelTransientRestore()
                setOverlayVisible(false)
                return
            }
            cancelTransientRestore()
            if (!isKeyguardLocked(this) && !isInAllowedEmergencyWindow) {
                setOverlayVisible(true)
            }
            return
        }

        if (pkgName == packageName) {
            isInAllowedEmergencyWindow = false
            cancelTransientRestore()
            if (!isKeyguardLocked(this)) {
                setOverlayVisible(true)
            }
            return
        }

        // Any other package (real launcher, recents, other apps): keep overlay shield up & bring Locker to front
        isInAllowedEmergencyWindow = false
        cancelTransientRestore()
        if (!isKeyguardLocked(this)) {
            setOverlayVisible(true)
            bringMainActivityToFront()
        }
    }

    override fun onInterrupt() {
        // Feedback interruption only — service remains connected until onUnbind/onDestroy.
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!isEffectivelyBlocking()) return false

        val action = event.action
        val keyCode = event.keyCode

        if (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP) {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_APP_SWITCH,
                KeyEvent.KEYCODE_SEARCH,
                KeyEvent.KEYCODE_ASSIST,
                KeyEvent.KEYCODE_VOICE_ASSIST -> return true
            }
        }
        return super.onKeyEvent(event)
    }
}
