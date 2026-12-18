package com.brill.locker

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class LockViewModel(application: Application) : AndroidViewModel(application) {

    var isLocked by mutableStateOf(false)
        private set

    var timeLeftSeconds by mutableLongStateOf(0L)
        private set

    var isAccessibilityReady by mutableStateOf(false)
        private set

    var isShizukuAvailable by mutableStateOf(false)
        private set

    var isShizukuPermissionGranted by mutableStateOf(false)
        private set

    var showDebugDialog by mutableStateOf(false)
        private set

    var debugOutput by mutableStateOf("")
        private set

    private var timerJob: Job? = null
    private var dndJob: Job? = null
    private var bringToFrontJob: Job? = null
    private var isStartingLock = false
    private var isUnlocking = false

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

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            viewModelScope.launch {
                val available = ShizukuHelper.isShizukuAvailable()
                isShizukuAvailable = available
                isShizukuPermissionGranted = available && grantResult == PackageManager.PERMISSION_GRANTED
            }
        }
    }

    private enum class RestoreOutcome {
        ROLE_SUCCESS,
        PKG_SUCCESS,
        FAILED
    }

    companion object {
        private const val TAG = "LockViewModel"
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 0
        internal const val PREF_NAME = "locker_prefs"
        private const val KEY_PKG = "original_pkg"
        private const val KEY_CLS = "original_cls"
        internal const val KEY_UNLOCK_TIMESTAMP = "unlock_timestamp"
        private const val KEY_VOL_PREFIX = "vol_stream_"

        @Volatile
        var isGlobalLocked: Boolean = false

        fun isLockTimestampActive(
            unlockTimestamp: Long,
            nowMillis: Long = System.currentTimeMillis()
        ): Boolean {
            return unlockTimestamp > nowMillis
        }

        fun calculateRemainingSeconds(
            unlockTimestamp: Long,
            nowMillis: Long = System.currentTimeMillis()
        ): Long {
            val remainingMillis = unlockTimestamp - nowMillis
            if (remainingMillis <= 0L) return 0L
            return (remainingMillis + 999L) / 1000L
        }

        fun isLockActive(
            context: Context,
            fallbackFlag: Boolean = isGlobalLocked
        ): Boolean {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val unlockTimestamp = prefs.getLong(KEY_UNLOCK_TIMESTAMP, 0L)
            if (unlockTimestamp > 0L) {
                return isLockTimestampActive(unlockTimestamp)
            }
            return fallbackFlag
        }
    }

    init {
        registerShizukuListeners()
        refreshStatus()
        observeAccessibilityStatus()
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

    private fun observeAccessibilityStatus() {
        viewModelScope.launch {
            AccessibilityBlocker.isConnectedFlow.collect { connected ->
                isAccessibilityReady = connected
            }
        }
    }

    fun refreshStatus() {
        isAccessibilityReady = AccessibilityBlocker.isServiceConnected
        val available = ShizukuHelper.isShizukuAvailable()
        isShizukuAvailable = available
        isShizukuPermissionGranted = if (available) {
            ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        } else {
            false
        }
    }

    fun requestShizukuPermission() {
        ShizukuHelper.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
    }

    private fun checkLockState() {
        val context = getApplication<Application>()
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val unlockTimestamp = prefs.getLong(KEY_UNLOCK_TIMESTAMP, 0L)
        val currentTimestamp = System.currentTimeMillis()

        if (isLockTimestampActive(unlockTimestamp, currentTimestamp)) {
            isLocked = true
            timeLeftSeconds = calculateRemainingSeconds(unlockTimestamp, currentTimestamp)

            AccessibilityBlocker.isBlocking = true
            isGlobalLocked = true
            muteAll()
            enableDnd()

            startTimer(unlockTimestamp)
        } else if (unlockTimestamp > 0L) {
            unlock()
        }
    }

    fun startLock(minutes: Int) {
        if (minutes <= 0 || isLocked || isStartingLock || isUnlocking) return
        isStartingLock = true

        viewModelScope.launch {
            try {
                val context = getApplication<Application>()

                val shizukuReady = withContext(Dispatchers.IO) {
                    ShizukuHelper.isShizukuAvailable() &&
                        ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                }
                if (!shizukuReady) {
                    refreshStatus()
                    Toast.makeText(context, "请先连接并授权 Shizuku", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                if (!saveOriginalLauncherToPrefs()) {
                    Toast.makeText(context, "无法识别原桌面，请先手动设置默认桌面", Toast.LENGTH_LONG).show()
                    return@launch
                }

                val myPackage = context.packageName
                val myActivity = "$myPackage.MainActivity"

                val (lockSucceeded, errorLog) = withContext(Dispatchers.IO) {
                    val setLauncherRes = ShizukuHelper.setDeviceLauncher(myPackage, myActivity)
                    if (setLauncherRes.isSuccess()) {
                        true to ""
                    } else {
                        val setRoleRes = ShizukuHelper.setHomeRole(myPackage)
                        if (setRoleRes.isSuccess()) {
                            true to ""
                        } else {
                            val details = buildString {
                                appendLine("set-home-activity failed:")
                                appendLine(setLauncherRes.toString())
                                appendLine()
                                appendLine("add-role-holder fallback failed:")
                                append(setRoleRes.toString())
                            }
                            false to details
                        }
                    }
                }

                if (!lockSucceeded) {
                    debugOutput = errorLog
                    showDebugDialog = true
                    return@launch
                }

                val unlockTimestamp = System.currentTimeMillis() + minutes * 60_000L
                val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                prefs.edit { putLong(KEY_UNLOCK_TIMESTAMP, unlockTimestamp) }

                isLocked = true
                timeLeftSeconds = calculateRemainingSeconds(unlockTimestamp)
                AccessibilityBlocker.isBlocking = true
                isGlobalLocked = true

                muteAll()
                enableNotificationListener()
                enableDnd()
                startTimer(unlockTimestamp)

                Toast.makeText(context, "Locked!", Toast.LENGTH_SHORT).show()
            } finally {
                isStartingLock = false
            }
        }
    }

    private fun startTimer(endTime: Long) {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                val remainingSeconds = calculateRemainingSeconds(endTime)
                if (remainingSeconds <= 0L) {
                    timeLeftSeconds = 0L
                    unlock()
                    break
                }
                timeLeftSeconds = remainingSeconds
                delay(250L)
            }
        }
    }

    fun unlock() {
        if (isUnlocking) return
        isUnlocking = true

        timerJob?.cancel()
        timerJob = null
        dndJob?.cancel()
        dndJob = null
        bringToFrontJob?.cancel()
        bringToFrontJob = null

        isLocked = false
        timeLeftSeconds = 0L
        AccessibilityBlocker.isBlocking = false
        isGlobalLocked = false

        disableDnd()
        unmuteAll()

        val context = getApplication<Application>()
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit { remove(KEY_UNLOCK_TIMESTAMP) }

        val originalPkg = prefs.getString(KEY_PKG, null)
        val originalCls = prefs.getString(KEY_CLS, null)

        viewModelScope.launch {
            try {
                if (originalPkg != null && originalCls != null) {
                    val myPackage = context.packageName
                    val outcome = withContext(Dispatchers.IO) {
                        // 1. 清除 Locker 霸权
                        ShizukuHelper.clearPreferredActivities(myPackage)
                        ShizukuHelper.removeHomeRole(myPackage)

                        // 2. 尝试 A 计划 (Role)
                        val resRole = ShizukuHelper.setHomeRole(originalPkg)
                        if (resRole.isSuccess()) {
                            ShizukuHelper.forceStartHome(originalPkg, originalCls)
                            RestoreOutcome.ROLE_SUCCESS
                        } else {
                            // 3. A 计划失败，尝试 B 计划 (Set Home Activity)
                            val resPkg = ShizukuHelper.setDeviceLauncher(originalPkg, originalCls)
                            if (resPkg.isSuccess()) {
                                ShizukuHelper.forceStartHome(originalPkg, originalCls)
                                RestoreOutcome.PKG_SUCCESS
                            } else {
                                RestoreOutcome.FAILED
                            }
                        }
                    }

                    when (outcome) {
                        RestoreOutcome.ROLE_SUCCESS -> {
                            Toast.makeText(context, "恢复成功 (Role)", Toast.LENGTH_SHORT).show()
                        }
                        RestoreOutcome.PKG_SUCCESS -> {
                            Toast.makeText(context, "恢复成功 (Pkg)", Toast.LENGTH_SHORT).show()
                        }
                        RestoreOutcome.FAILED -> {
                            Toast.makeText(context, "自动恢复失败，请手动选择桌面", Toast.LENGTH_LONG).show()
                            openDefaultAppsSettings(context)
                        }
                    }
                } else {
                    Toast.makeText(context, "未找到原桌面记录", Toast.LENGTH_SHORT).show()
                }
            } finally {
                isUnlocking = false
            }
        }
    }

    private fun openDefaultAppsSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            try {
                val fallbackIntent = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
            } catch (fallbackEx: Exception) {
                Log.e(TAG, "Failed to open settings", fallbackEx)
            }
        }
    }

    fun dismissDialog() {
        showDebugDialog = false
    }

    // --- Helper methods ---

    private suspend fun saveOriginalLauncherToPrefs(): Boolean {
        val context = getApplication<Application>()
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

        // 策略 1: 优先通过 Shizuku Shell 直接读取系统当前默认桌面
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
                prefs.edit {
                    putString(KEY_PKG, shellPkg)
                    putString(KEY_CLS, shellCls)
                }
                return true
            } else if (prefs.contains(KEY_PKG) && prefs.contains(KEY_CLS)) {
                return true
            }
        }

        // 策略 2: 备用方案，扫描已安装的 HOME Activity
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
            prefs.edit {
                putString(KEY_PKG, targetInfo.activityInfo.packageName)
                putString(KEY_CLS, targetInfo.activityInfo.name)
            }
            return true
        }

        return false
    }

    private fun enableNotificationListener() {
        val myPackage = getApplication<Application>().packageName
        val componentName = "$myPackage/${NotificationBlocker::class.java.name}"
        viewModelScope.launch(Dispatchers.IO) {
            if (ShizukuHelper.isShizukuAvailable() &&
                ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            ) {
                ShizukuHelper.allowNotificationListener(componentName)
            }
        }
    }

    fun bringAppToFront() {
        if (!isLocked) return
        if (bringToFrontJob?.isActive == true) return

        val context = getApplication<Application>()
        val myPackage = context.packageName
        val myActivity = "$myPackage.MainActivity"

        bringToFrontJob = viewModelScope.launch(Dispatchers.IO) {
            if (ShizukuHelper.isShizukuAvailable() &&
                ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            ) {
                val setRes = ShizukuHelper.setDeviceLauncher(myPackage, myActivity)
                if (!setRes.isSuccess()) {
                    ShizukuHelper.setHomeRole(myPackage)
                }
                ShizukuHelper.forceStartHome(myPackage, myActivity)
            }
        }
    }

    private fun muteAll() {
        val context = getApplication<Application>()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val streams = listOf(
            AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_MUSIC
        )

        prefs.edit {
            streams.forEach { stream ->
                val currentVol = am.getStreamVolume(stream)
                if (!prefs.contains(KEY_VOL_PREFIX + stream)) {
                    putInt(KEY_VOL_PREFIX + stream, currentVol)
                }
                try {
                    am.setStreamVolume(stream, 0, 0)
                } catch (e: SecurityException) {
                    Log.w(TAG, "Cannot mute stream $stream (likely already in DND)", e)
                } catch (e: Exception) {
                    Log.w(TAG, "Unexpected error muting stream $stream", e)
                }
            }
        }
    }

    private fun unmuteAll() {
        val context = getApplication<Application>()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val streams = listOf(
            AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_MUSIC
        )

        prefs.edit {
            streams.forEach { stream ->
                val originalVol = prefs.getInt(KEY_VOL_PREFIX + stream, -1)
                if (originalVol != -1) {
                    try {
                        am.setStreamVolume(stream, originalVol, 0)
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Cannot restore volume for stream $stream", e)
                    } catch (e: Exception) {
                        Log.w(TAG, "Unexpected error restoring volume for stream $stream", e)
                    }
                    remove(KEY_VOL_PREFIX + stream)
                }
            }
        }
    }

    private fun enableDnd() {
        val context = getApplication<Application>()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val myPackage = context.packageName

        dndJob?.cancel()
        dndJob = viewModelScope.launch {
            if (!nm.isNotificationPolicyAccessGranted) {
                withContext(Dispatchers.IO) {
                    if (ShizukuHelper.isShizukuAvailable() &&
                        ShizukuHelper.checkPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                    ) {
                        ShizukuHelper.grantNotificationPermission(myPackage)
                    }
                }
            }

            var retryCount = 0
            while (!nm.isNotificationPolicyAccessGranted && retryCount < 10) {
                delay(200L)
                retryCount++
            }

            if (isLocked && nm.isNotificationPolicyAccessGranted) {
                try {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to enable DND", e)
                }
            }
        }
    }

    private fun disableDnd() {
        val context = getApplication<Application>()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.isNotificationPolicyAccessGranted) {
            try {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to disable DND", e)
            }
        }
    }
}
