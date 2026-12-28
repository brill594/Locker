package com.brill.locker

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

enum class LockMode {
    ACCESSIBILITY,
    SHIZUKU_STRICT
}

object LockStateManager {

    private const val TAG = "LockStateManager"
    internal const val PREF_NAME = "locker_prefs"
    internal const val KEY_UNLOCK_TIMESTAMP = "unlock_timestamp"
    private const val KEY_ACTIVE_LOCK_MODE = "active_lock_mode"
    private const val KEY_SHIZUKU_STRICT_ENABLED = "shizuku_strict_enabled"
    internal const val KEY_OOBE_COMPLETED = "oobe_completed"
    private const val KEY_ORIGINAL_PKG = "original_pkg"
    private const val KEY_ORIGINAL_CLS = "original_cls"
    private const val KEY_ORIGINAL_INTERRUPTION_FILTER = "original_interruption_filter"
    private const val KEY_VOL_PREFIX = "vol_stream_"

    private val MUTE_STREAMS = listOf(
        AudioManager.STREAM_RING,
        AudioManager.STREAM_NOTIFICATION,
        AudioManager.STREAM_SYSTEM,
        AudioManager.STREAM_MUSIC
    )

    private val isCleaningUp = AtomicBoolean(false)
    private val cleanupFallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isLockedFlow = MutableStateFlow(false)
    val isLockedFlow: StateFlow<Boolean> = _isLockedFlow.asStateFlow()

    private val _timeLeftSecondsFlow = MutableStateFlow(0L)
    val timeLeftSecondsFlow: StateFlow<Long> = _timeLeftSecondsFlow.asStateFlow()

    private val _activeLockModeFlow = MutableStateFlow(LockMode.ACCESSIBILITY)
    val activeLockModeFlow: StateFlow<LockMode> = _activeLockModeFlow.asStateFlow()

    // --- Pure testable functions ---

    fun calculateRemainingSeconds(remainingMillis: Long): Long {
        if (remainingMillis <= 0L) return 0L
        return if (remainingMillis > Long.MAX_VALUE - 999L) {
            Long.MAX_VALUE / 1000L
        } else {
            (remainingMillis + 999L) / 1000L
        }
    }

    fun calculateRemainingSeconds(
        unlockTimestamp: Long,
        nowMillis: Long
    ): Long = calculateRemainingSeconds(unlockTimestamp - nowMillis)

    fun isLockTimestampActive(
        unlockTimestamp: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = unlockTimestamp > nowMillis

    fun resolveEffectiveMode(
        shizukuStrictEnabled: Boolean,
        shizukuAvailable: Boolean,
        shizukuGranted: Boolean
    ): LockMode {
        return if (shizukuStrictEnabled && shizukuAvailable && shizukuGranted) {
            LockMode.SHIZUKU_STRICT
        } else {
            LockMode.ACCESSIBILITY
        }
    }

    internal fun formatCountdown(seconds: Long): String {
        val safeSeconds = seconds.coerceAtLeast(0L)
        val mm = (safeSeconds / 60L).toString().padStart(2, '0')
        val ss = (safeSeconds % 60L).toString().padStart(2, '0')
        return "$mm : $ss"
    }

    // --- SharedPreferences accessors ---

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    fun getUnlockTimestamp(context: Context): Long {
        return prefs(context).getLong(KEY_UNLOCK_TIMESTAMP, 0L)
    }

    fun isLockActive(
        context: Context,
        fallbackFlag: Boolean = _isLockedFlow.value
    ): Boolean {
        val unlockTimestamp = getUnlockTimestamp(context)
        if (unlockTimestamp > 0L) {
            return isLockTimestampActive(unlockTimestamp)
        }
        return fallbackFlag
    }

    fun isShizukuStrictEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHIZUKU_STRICT_ENABLED, true)
    }

    fun setShizukuStrictEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit {
            putBoolean(KEY_SHIZUKU_STRICT_ENABLED, enabled)
        }
    }

    fun isOobeCompleted(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_OOBE_COMPLETED, false)
    }

    fun setOobeCompleted(context: Context, completed: Boolean) {
        prefs(context).edit {
            putBoolean(KEY_OOBE_COMPLETED, completed)
        }
    }

    fun getActiveLockMode(context: Context): LockMode {
        val raw = prefs(context).getString(KEY_ACTIVE_LOCK_MODE, null)
        return raw?.let {
            runCatching { LockMode.valueOf(it) }.getOrNull()
        } ?: LockMode.ACCESSIBILITY
    }

    fun saveOriginalLauncher(context: Context, packageName: String, className: String) {
        prefs(context).edit {
            putString(KEY_ORIGINAL_PKG, packageName)
            putString(KEY_ORIGINAL_CLS, className)
        }
    }

    fun getOriginalLauncher(context: Context): Pair<String, String>? {
        val p = prefs(context)
        val pkg = p.getString(KEY_ORIGINAL_PKG, null)
        val cls = p.getString(KEY_ORIGINAL_CLS, null)
        return if (!pkg.isNullOrBlank() && !cls.isNullOrBlank()) {
            Pair(pkg, cls)
        } else {
            null
        }
    }

    fun isDndPermissionGranted(context: Context): Boolean {
        return try {
            val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.isNotificationPolicyAccessGranted
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query DND permission", e)
            false
        }
    }

    // --- State transitions ---

    fun beginLockSession(context: Context, unlockTimestamp: Long, mode: LockMode) {
        prefs(context).edit {
            putLong(KEY_UNLOCK_TIMESTAMP, unlockTimestamp)
            putString(KEY_ACTIVE_LOCK_MODE, mode.name)
        }
        _activeLockModeFlow.value = mode
        _timeLeftSecondsFlow.value = calculateRemainingSeconds(unlockTimestamp - System.currentTimeMillis())
        _isLockedFlow.value = true
        AccessibilityBlocker.isBlocking = true
    }

    fun restoreLockedSession(context: Context, unlockTimestamp: Long, nowMillis: Long = System.currentTimeMillis()) {
        val mode = getActiveLockMode(context)
        _activeLockModeFlow.value = mode
        _timeLeftSecondsFlow.value = calculateRemainingSeconds(unlockTimestamp - nowMillis)
        _isLockedFlow.value = true
        AccessibilityBlocker.isBlocking = true
    }

    fun updateRemainingSeconds(seconds: Long) {
        _timeLeftSecondsFlow.value = seconds.coerceAtLeast(0L)
    }

    // --- System controls ---

    fun setHomeAliasEnabled(context: Context, enabled: Boolean): Boolean {
        return try {
            val appContext = context.applicationContext
            val component = ComponentName(appContext, "${appContext.packageName}.HomeAlias")
            val newState = if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            appContext.packageManager.setComponentEnabledSetting(
                component,
                newState,
                PackageManager.DONT_KILL_APP
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to set HomeAlias enabled=$enabled", e)
            false
        }
    }

    fun muteAndSaveVolumes(context: Context) {
        try {
            val appContext = context.applicationContext
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val p = prefs(appContext)
            p.edit {
                MUTE_STREAMS.forEach { stream ->
                    try {
                        val currentVol = am.getStreamVolume(stream)
                        am.setStreamVolume(stream, 0, 0)
                        if (!p.contains(KEY_VOL_PREFIX + stream)) {
                            putInt(KEY_VOL_PREFIX + stream, currentVol)
                        }
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Cannot mute stream $stream (likely already in DND)", e)
                    } catch (e: Exception) {
                        Log.w(TAG, "Unexpected error muting stream $stream", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to mute and save volumes", e)
        }
    }

    fun restoreVolumes(context: Context) {
        try {
            val appContext = context.applicationContext
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val p = prefs(appContext)
            p.edit {
                MUTE_STREAMS.forEach { stream ->
                    val originalVol = p.getInt(KEY_VOL_PREFIX + stream, -1)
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
        } catch (e: Exception) {
            Log.w(TAG, "Failed to restore volumes", e)
        }
    }

    fun enableDnd(context: Context): Boolean {
        return try {
            val appContext = context.applicationContext
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.isNotificationPolicyAccessGranted) return false

            val p = prefs(appContext)
            if (!p.contains(KEY_ORIGINAL_INTERRUPTION_FILTER)) {
                val previousFilter = nm.currentInterruptionFilter
                p.edit {
                    putInt(KEY_ORIGINAL_INTERRUPTION_FILTER, previousFilter)
                }
            }
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to enable DND", e)
            false
        }
    }

    fun disableDnd(context: Context) {
        try {
            val appContext = context.applicationContext
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val p = prefs(appContext)
            val hadSavedFilter = p.contains(KEY_ORIGINAL_INTERRUPTION_FILTER)
            val savedFilter = p.getInt(
                KEY_ORIGINAL_INTERRUPTION_FILTER,
                NotificationManager.INTERRUPTION_FILTER_ALL
            )
            if (hadSavedFilter) {
                p.edit { remove(KEY_ORIGINAL_INTERRUPTION_FILTER) }
            }
            if (hadSavedFilter && nm.isNotificationPolicyAccessGranted) {
                val targetFilter = if (savedFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
                    NotificationManager.INTERRUPTION_FILTER_ALL
                } else {
                    savedFilter
                }
                nm.setInterruptionFilter(targetFilter)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to restore DND", e)
        }
    }

    /**
     * Idempotent unlock and cleanup safe to call from AccessibilityBlocker, LockViewModel, or reboot recovery.
     */
    fun unlockAndCleanup(context: Context, scope: CoroutineScope) {
        val appContext = context.applicationContext
        if (!isCleaningUp.compareAndSet(false, true)) {
            return
        }

        val usedMode = getActiveLockMode(appContext)
        val originalLauncher = getOriginalLauncher(appContext)

        prefs(appContext).edit {
            remove(KEY_UNLOCK_TIMESTAMP)
            remove(KEY_ACTIVE_LOCK_MODE)
        }

        _isLockedFlow.value = false
        _timeLeftSecondsFlow.value = 0L
        _activeLockModeFlow.value = LockMode.ACCESSIBILITY
        AccessibilityBlocker.isBlocking = false

        // Stop authoritative timer & remove overlay immediately
        AccessibilityBlocker.onUnlockCleanup()

        // Restore DND before volumes so ring/notification volume restoration isn't blocked by DND
        disableDnd(appContext)
        restoreVolumes(appContext)

        // Disabling .HomeAlias works WITHOUT Shizuku and forces Android to revert to the real launcher
        setHomeAliasEnabled(appContext, false)

        if (usedMode != LockMode.SHIZUKU_STRICT) {
            isCleaningUp.set(false)
            return
        }

        val targetScope = if (scope.isActive) scope else cleanupFallbackScope
        val cleanupJob = targetScope.launch(Dispatchers.IO) {
            try {
                if (_isLockedFlow.value) return@launch
                if (ShizukuHelper.isShizukuAvailable() && ShizukuHelper.checkPermission(0)) {
                    val myPackage = appContext.packageName
                    if (_isLockedFlow.value) return@launch
                    ShizukuHelper.clearPreferredActivities(myPackage)
                    if (_isLockedFlow.value) return@launch
                    ShizukuHelper.removeHomeRole(myPackage)

                    if (originalLauncher != null && !_isLockedFlow.value) {
                        val (originalPkg, originalCls) = originalLauncher
                        val resRole = ShizukuHelper.setHomeRole(originalPkg)
                        if (_isLockedFlow.value) return@launch
                        if (resRole.isSuccess()) {
                            ShizukuHelper.forceStartHome(originalPkg, originalCls)
                        } else {
                            val resPkg = ShizukuHelper.setDeviceLauncher(originalPkg, originalCls)
                            if (!_isLockedFlow.value && resPkg.isSuccess()) {
                                ShizukuHelper.forceStartHome(originalPkg, originalCls)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Optional Shizuku unlock cleanup failed (HomeAlias already disabled)", e)
            }
        }
        cleanupJob.invokeOnCompletion {
            isCleaningUp.set(false)
        }
    }
}
