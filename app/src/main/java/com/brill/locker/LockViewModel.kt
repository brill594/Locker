package com.brill.locker

import android.app.Application
import android.content.pm.PackageManager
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

    var scheduledLock by mutableStateOf(LockStateManager.scheduledLockFlow.value)
        private set

    var secondsUntilScheduledStart by mutableLongStateOf(0L)
        private set

    var canScheduleExactAlarms by mutableStateOf(false)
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
    private var scheduledCountdownJob: Job? = null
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
        private const val TICK_INTERVAL_MS = 500L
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
                if (locked) {
                    val unlockTs = LockStateManager.getUnlockTimestamp(getApplication())
                    if (unlockTs > 0L && fallbackTimerJob?.isActive != true) {
                        startFallbackTimer(unlockTs)
                    }
                    refreshStatus()
                } else {
                    fallbackTimerJob?.cancel()
                    fallbackTimerJob = null
                }
                updateScheduledCountdownTicker()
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
        viewModelScope.launch {
            LockStateManager.scheduledLockFlow.collect { schedule ->
                scheduledLock = schedule
                updateScheduledCountdownTicker()
            }
        }
    }

    fun refreshStatus() {
        val context = getApplication<Application>()
        isAccessibilityReady = AccessibilityBlocker.isServiceConnected
        isDndPermissionGranted = LockStateManager.isDndPermissionGranted(context)
        canScheduleExactAlarms = ScheduleAlarmManager.canScheduleExactAlarms(context)
        val available = ShizukuHelper.isShizukuAvailable()
        isShizukuAvailable = available
        isShizukuPermissionGranted = if (available) {
            ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        } else {
            false
        }

        val currentSchedule = LockStateManager.getScheduledLock(context)
        if (!isLocked && currentSchedule != null &&
            System.currentTimeMillis() >= currentSchedule.startTimestamp
        ) {
            AccessibilityBlocker.triggerScheduledLockIfDue(context)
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
            ScheduleAlarmManager.scheduleEndAlarm(context, unlockTimestamp)
            AccessibilityBlocker.notifyLockStarted(unlockTimestamp)
            startFallbackTimer(unlockTimestamp)
            return
        } else if (unlockTimestamp > 0L) {
            unlock()
        }

        val persistedSchedule = LockStateManager.getScheduledLock(context)
        if (persistedSchedule != null) {
            when (LockStateManager.classifySchedule(persistedSchedule, now)) {
                ScheduleStatus.ACTIVE -> {
                    AccessibilityBlocker.triggerScheduledLockIfDue(context)
                }

                ScheduleStatus.PENDING -> {
                    ScheduleAlarmManager.scheduleStartAlarm(context, persistedSchedule.startTimestamp)
                    AccessibilityBlocker.notifyScheduleUpdated()
                    updateScheduledCountdownTicker()
                }

                ScheduleStatus.EXPIRED -> {
                    LockStateManager.clearScheduledLock(context)
                }
            }
        }
    }

    fun startLock(minutes: Int) {
        if (minutes <= 0 || isLocked || isStartingLock || LockStateManager.isActivationInProgress) return
        val context = getApplication<Application>()

        if (!AccessibilityBlocker.isServiceConnected) {
            refreshStatus()
            Toast.makeText(context, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
            return
        }

        isStartingLock = true
        val unlockTimestamp = System.currentTimeMillis() + minutes * 60_000L
        val job = LockStateManager.activateLockNow(context, unlockTimestamp, viewModelScope)
        if (job == null) {
            isStartingLock = false
        } else {
            job.invokeOnCompletion {
                viewModelScope.launch {
                    isStartingLock = false
                    refreshStatus()
                }
            }
        }
    }

    fun scheduleLock(startHour: Int, startMinute: Int, endHour: Int, endMinute: Int) {
        val context = getApplication<Application>()
        if (isLocked || isStartingLock || LockStateManager.isActivationInProgress || LockStateManager.isLockActive(context)) return

        if (!AccessibilityBlocker.isServiceConnected) {
            refreshStatus()
            Toast.makeText(context, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
            return
        }

        val schedule = LockStateManager.computeScheduleWindow(
            startHour = startHour,
            startMinute = startMinute,
            endHour = endHour,
            endMinute = endMinute
        )
        if (schedule == null) {
            Toast.makeText(context, "结束时间不能与开始时间相同", Toast.LENGTH_SHORT).show()
            return
        }

        LockStateManager.saveScheduledLock(context, schedule)
        ScheduleAlarmManager.scheduleStartAlarm(context, schedule.startTimestamp)
        AccessibilityBlocker.notifyScheduleUpdated()
        Toast.makeText(context, "已设定定时专注", Toast.LENGTH_SHORT).show()
    }

    fun cancelScheduledLock() {
        val context = getApplication<Application>()
        if (isLocked || isStartingLock || LockStateManager.isActivationInProgress || LockStateManager.isLockActive(context)) return
        if (scheduledLock == null && LockStateManager.getScheduledLock(context) == null) return

        LockStateManager.clearScheduledLock(context)
        AccessibilityBlocker.notifyScheduleUpdated()
        Toast.makeText(context, "已取消定时", Toast.LENGTH_SHORT).show()
    }

    private fun updateScheduledCountdownTicker() {
        val currentSchedule = scheduledLock
        if (currentSchedule == null || isLocked) {
            scheduledCountdownJob?.cancel()
            scheduledCountdownJob = null
            secondsUntilScheduledStart = 0L
            return
        }

        scheduledCountdownJob?.cancel()
        scheduledCountdownJob = viewModelScope.launch {
            val context = getApplication<Application>()
            while (true) {
                val activeSchedule = scheduledLock
                if (activeSchedule == null || isLocked) {
                    secondsUntilScheduledStart = 0L
                    break
                }

                val remainingMillis = activeSchedule.startTimestamp - System.currentTimeMillis()
                val remainingSeconds = LockStateManager.calculateRemainingSeconds(remainingMillis)
                secondsUntilScheduledStart = remainingSeconds

                if (remainingMillis <= 0L) {
                    AccessibilityBlocker.triggerScheduledLockIfDue(context)
                }

                delay(TICK_INTERVAL_MS)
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
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    fun unlock() {
        fallbackTimerJob?.cancel()
        fallbackTimerJob = null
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
}
