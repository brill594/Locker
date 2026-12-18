package com.brill.locker

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AccessibilityBlocker : AccessibilityService() {

    companion object {
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val ANDROID_FRAMEWORK_PACKAGE = "android"

        private val ALLOWED_SYSTEM_UI_KEYWORDS = listOf(
            "GlobalActions",
            "Keyguard",
            "VolumeDialog",
            "Biometric"
        )

        @Volatile
        var isBlocking: Boolean = false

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
    }

    private fun isEffectivelyBlocking(): Boolean {
        return LockViewModel.isLockActive(this, isBlocking)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnectedFlow.value = true
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isConnectedFlow.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isConnectedFlow.value = false
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !isEffectivelyBlocking()) return

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val pkgName = event.packageName?.toString() ?: return

        if (pkgName == SYSTEM_UI_PACKAGE) {
            val className = event.className?.toString()
            if (isAllowedSystemUiClass(className)) {
                return
            }
            // Dismiss notification shade / quick settings without breaking power menu, keyguard, or volume dialog
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }

        if (pkgName != packageName && pkgName != ANDROID_FRAMEWORK_PACKAGE) {
            performGlobalAction(GLOBAL_ACTION_HOME)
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
