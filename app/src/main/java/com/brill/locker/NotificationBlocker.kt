package com.brill.locker

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class NotificationBlocker : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (LockViewModel.isLockActive(this, LockViewModel.isGlobalLocked)) {
            try {
                cancelAllNotifications()
            } catch (e: SecurityException) {
                Log.w(TAG, "Cannot cancel notifications while listener is disconnecting", e)
            } catch (e: Exception) {
                Log.w(TAG, "Unexpected error canceling notifications", e)
            }
        }
    }

    companion object {
        private const val TAG = "NotificationBlocker"
    }
}
