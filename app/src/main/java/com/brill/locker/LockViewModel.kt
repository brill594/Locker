package com.brill.locker

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class LockViewModel(application: Application) : AndroidViewModel(application) {

    var isLocked by mutableStateOf(LockStateManager.isLockedFlow.value)
        private set

    var timeLeftSeconds by mutableLongStateOf(LockStateManager.timeLeftSecondsFlow.value)
        private set

    var isAccessibilityReady by mutableStateOf(AccessibilityBlocker.isServiceConnected)
        private set

    var isDndPermissionGranted by mutableStateOf(false)
        private set

    var isShizukuAvailable by mutableStateOf(false)
        private set

    var isShizukuPermissionGranted by mutableStateOf(false)
        private set

    var isOobeCompleted by mutableStateOf(LockStateManager.isOobeCompleted(application))
        private set

    private var _isShizukuStrictEnabled by mutableStateOf(true)
    val isShizukuStrictEnabled: Boolean
        get() = _isShizukuStrictEnabled

    private var runningLockMode by mutableStateOf(LockStateManager.activeLockModeFlow.value)

    val effectiveMode: LockMode
        get() = LockStateManager.resolveEffectiveMode(
            shizukuStrictEnabled = isShizukuStrictEnabled,
            shizukuAvailable = isShizukuAvailable,
            shizukuGranted = isShizukuPermissionGranted
        )

    val activeLockMode: LockMode
        get() = if (isLocked) runningLockMode else effectiveMode

    private var fallbackTimerJob: Job? = null
    private var dndJob: Job? = null
    private var bringToFrontJob: Job? = null
    private var isStartingLock = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        viewModelScope.launch {
            refreshStatus()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        viewModelScope.launch {
            isShizukuAvailable = false
            isShizukuPermissionGranted = false
        }
    }

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                viewModelScope.launch {
                    val available = ShizukuHelper.isShizukuAvailable()
                    isShizukuAvailable = available
                    isShizukuPermissionGranted =
                        available && grantResult == PackageManager.PERMISSION_GRANTED
                }
            }
        }

    companion object {
        private const val TAG = "LockViewModel"
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 0
    }

    init {
        _isShizukuStrictEnabled = LockStateManager.isShizukuStrictEnabled(application)
        registerShizukuListeners()
        refreshStatus()
        observeSharedState()
        checkLockState()
    }

    override fun onCleared() {
        unregisterShizukuListeners()
    }

    private fun registerShizukuListeners() {
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register Shizuku listeners", e)
        }
    }

    private fun unregisterShizukuListeners() {
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove binderReceivedListener", e)
        }
        try {
            Shizuku.removeBinderDeadListener(binderDeadListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove binderDeadListener", e)
        }
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove shizukuPermissionListener", e)
        }
    }

    private fun observeSharedState() {
        viewModelScope.launch {
            AccessibilityBlocker.isConnectedFlow.collect { connected ->
                isAccessibilityReady = connected
            }
        }
        viewModelScope.launch {
            LockStateManager.isLockedFlow.collect { locked ->
                isLocked = locked
                if (!locked) {
                    fallbackTimerJob?.cancel()
                    fallbackTimerJob = null
                    dndJob?.cancel()
                    dndJob = null
                }
            }
        }
        viewModelScope.launch {
            LockStateManager.timeLeftSecondsFlow.collect { remaining ->
                timeLeftSeconds = remaining
            }
        }
        viewModelScope.launch {
            LockStateManager.activeLockModeFlow.collect { mode ->
                runningLockMode = mode
            }
        }
    }

    fun refreshStatus() {
        val context = getApplication<Application>()
        isAccessibilityReady = AccessibilityBlocker.isServiceConnected
        isDndPermissionGranted = LockStateManager.isDndPermissionGranted(context)
        val available = ShizukuHelper.isShizukuAvailable()
        isShizukuAvailable = available
        isShizukuPermissionGranted = if (available) {
            ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        } else {
            false
        }
    }

    fun setShizukuStrictEnabled(enabled: Boolean) {
        _isShizukuStrictEnabled = enabled
        LockStateManager.setShizukuStrictEnabled(getApplication(), enabled)
    }

    fun requestShizukuPermission() {
        ShizukuHelper.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
    }

    fun completeOobe() {
        LockStateManager.setOobeCompleted(getApplication(), true)
        isOobeCompleted = true
    }

    fun reopenOobe() {
        isOobeCompleted = false
    }

    private fun checkLockState() {
        val context = getApplication<Application>()
        val unlockTimestamp = LockStateManager.getUnlockTimestamp(context)
        val now = System.currentTimeMillis()

        if (LockStateManager.isLockTimestampActive(unlockTimestamp, now)) {
            LockStateManager.restoreLockedSession(context, unlockTimestamp, now)
            LockStateManager.muteAndSaveVolumes(context)
            LockStateManager.enableDnd(context)
            AccessibilityBlocker.onLockStarted(unlockTimestamp)
            startFallbackTimer(unlockTimestamp)
        } else if (unlockTimestamp > 0L) {
            unlock()
        }
    }

    fun startLock(minutes: Int) {
        if (minutes <= 0 || isLocked || isStartingLock) return
        val context = getApplication<Application>()

        if (!AccessibilityBlocker.isServiceConnected) {
            refreshStatus()
            Toast.makeText(context, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
            return
        }

        isStartingLock = true
        viewModelScope.launch {
            try {
                val (shizukuAvailableNow, shizukuGrantedNow) = withContext(Dispatchers.IO) {
                    val available = ShizukuHelper.isShizukuAvailable()
                    val granted = available && ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                    available to granted
                }
                isShizukuAvailable = shizukuAvailableNow
                isShizukuPermissionGranted = shizukuGrantedNow

                val targetMode = LockStateManager.resolveEffectiveMode(
                    shizukuStrictEnabled = isShizukuStrictEnabled,
                    shizukuAvailable = shizukuAvailableNow,
                    shizukuGranted = shizukuGrantedNow
                )

                var activeMode = LockMode.ACCESSIBILITY
                var dndGrantedViaShizuku = false

                if (targetMode == LockMode.SHIZUKU_STRICT) {
                    val myPackage = context.packageName
                    val homeAliasComponent = "$myPackage.HomeAlias"

                    // Auto-grant DND via Shizuku if not already granted
                    if (!LockStateManager.isDndPermissionGranted(context)) {
                        val grantRes = withContext(Dispatchers.IO) {
                            ShizukuHelper.grantNotificationPermission(myPackage)
                        }
                        dndGrantedViaShizuku = grantRes.isSuccess()
                    }

                    val savedLauncher = saveOriginalLauncherToPrefs()
                    if (savedLauncher) {
                        val strictActivated = withContext(Dispatchers.IO) {
                            val aliasEnabled = LockStateManager.setHomeAliasEnabled(context, true)
                            if (!aliasEnabled) {
                                false
                            } else {
                                val setLauncherRes =
                                    ShizukuHelper.setDeviceLauncher(myPackage, homeAliasComponent)
                                if (setLauncherRes.isSuccess()) {
                                    true
                                } else {
                                    ShizukuHelper.setHomeRole(myPackage).isSuccess()
                                }
                            }
                        }

                        if (strictActivated) {
                            activeMode = LockMode.SHIZUKU_STRICT
                        } else {
                            // Seamlessly fall back to Pure Accessibility Mode
                            LockStateManager.setHomeAliasEnabled(context, false)
                            activeMode = LockMode.ACCESSIBILITY
                        }
                    }
                }

                val unlockTimestamp = System.currentTimeMillis() + minutes * 60_000L
                LockStateManager.beginLockSession(context, unlockTimestamp, activeMode)
                LockStateManager.muteAndSaveVolumes(context)

                applyDndIfAvailable(dndGrantedViaShizuku)

                AccessibilityBlocker.onLockStarted(unlockTimestamp)
                startFallbackTimer(unlockTimestamp)
            } finally {
                isStartingLock = false
            }
        }
    }

    private fun applyDndIfAvailable(dndGrantedViaShizuku: Boolean) {
        val context = getApplication<Application>()
        dndJob?.cancel()
        dndJob = null

        if (LockStateManager.isDndPermissionGranted(context)) {
            isDndPermissionGranted = true
            LockStateManager.enableDnd(context)
            return
        }

        if (!dndGrantedViaShizuku) {
            return
        }

        dndJob = viewModelScope.launch {
            var retries = 0
            while (!LockStateManager.isDndPermissionGranted(context) && retries < 10) {
                delay(200L)
                retries++
            }
            val granted = LockStateManager.isDndPermissionGranted(context)
            isDndPermissionGranted = granted
            if (isLocked && granted) {
                LockStateManager.enableDnd(context)
            }
        }
    }

    private fun startFallbackTimer(unlockTimestamp: Long) {
        fallbackTimerJob?.cancel()
        fallbackTimerJob = viewModelScope.launch {
            while (true) {
                val remainingMillis = unlockTimestamp - System.currentTimeMillis()
                if (remainingMillis <= 0L) {
                    LockStateManager.updateRemainingSeconds(0L)
                    unlock()
                    break
                }
                if (!AccessibilityBlocker.isServiceConnected) {
                    LockStateManager.updateRemainingSeconds(
                        LockStateManager.calculateRemainingSeconds(remainingMillis)
                    )
                }
                delay(500L)
            }
        }
    }

    fun unlock() {
        fallbackTimerJob?.cancel()
        fallbackTimerJob = null
        dndJob?.cancel()
        dndJob = null
        bringToFrontJob?.cancel()
        bringToFrontJob = null

        LockStateManager.unlockAndCleanup(getApplication(), viewModelScope)
    }

    fun bringAppToFront() {
        if (!isLocked) return

        val context = getApplication<Application>()
        if (AccessibilityBlocker.shouldSuppressBringToFront(context)) return

        AccessibilityBlocker.requestBringMainActivityToFront()

        if (activeLockMode != LockMode.SHIZUKU_STRICT) return
        if (bringToFrontJob?.isActive == true) return

        val myPackage = context.packageName
        val homeAliasComponent = "$myPackage.HomeAlias"

        bringToFrontJob = viewModelScope.launch(Dispatchers.IO) {
            if (!isLocked || AccessibilityBlocker.shouldSuppressBringToFront(context)) return@launch
            if (ShizukuHelper.isShizukuAvailable() &&
                ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            ) {
                val setRes = ShizukuHelper.setDeviceLauncher(myPackage, homeAliasComponent)
                if (!setRes.isSuccess()) {
                    ShizukuHelper.setHomeRole(myPackage)
                }
                if (isLocked && !AccessibilityBlocker.shouldSuppressBringToFront(context)) {
                    ShizukuHelper.forceStartHome(myPackage, homeAliasComponent)
                }
            }
        }
    }

    private suspend fun saveOriginalLauncherToPrefs(): Boolean {
        val context = getApplication<Application>()

        // Strategy 1: Read current default HOME activity directly via Shizuku shell
        val shellResult = withContext(Dispatchers.IO) {
            if (ShizukuHelper.isShizukuAvailable() &&
                ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            ) {
                ShizukuHelper.getHomeActivityFromShell()
            } else {
                null
            }
        }

        if (shellResult != null) {
            val (shellPkg, shellCls) = shellResult
            if (shellPkg != context.packageName) {
                LockStateManager.saveOriginalLauncher(context, shellPkg, shellCls)
                return true
            } else if (LockStateManager.getOriginalLauncher(context) != null) {
                return true
            }
        }

        // Strategy 2: Fallback by querying installed HOME activities
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val invalidPackages = setOf("android", "com.android.internal.app", "com.android.settings")

        val allHomeApps = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            }
        }

        val targetInfo = allHomeApps.firstOrNull {
            it.activityInfo.packageName == "com.microsoft.launcher"
        } ?: allHomeApps.firstOrNull {
            val pkg = it.activityInfo.packageName
            pkg != context.packageName &&
                pkg !in invalidPackages &&
                pkg != "com.android.launcher"
        }

        if (targetInfo != null) {
            LockStateManager.saveOriginalLauncher(
                context,
                targetInfo.activityInfo.packageName,
                targetInfo.activityInfo.name
            )
            return true
        }

        return false
    }
}
