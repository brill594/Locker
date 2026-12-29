package com.brill.locker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ScheduleReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "ScheduleReceiver"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext

        when (action) {
            ScheduleAlarmManager.ACTION_SCHEDULE_START -> {
                val pendingResult = runCatching { goAsync() }.getOrNull()
                var handedOff = false
                try {
                    val job = AccessibilityBlocker.triggerScheduledLockIfDue(appContext)
                    if (job != null && pendingResult != null) {
                        handedOff = true
                        job.invokeOnCompletion { pendingResult.finish() }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed handling ACTION_SCHEDULE_START", e)
                } finally {
                    if (!handedOff) {
                        pendingResult?.finish()
                    }
                }
            }

            ScheduleAlarmManager.ACTION_SCHEDULE_END -> {
                val unlockTimestamp = LockStateManager.getUnlockTimestamp(appContext)
                if (unlockTimestamp <= 0L) return

                val now = System.currentTimeMillis()
                if (!LockStateManager.isLockTimestampActive(unlockTimestamp, now)) {
                    val pendingResult = runCatching { goAsync() }.getOrNull()
                    val receiverJob = SupervisorJob()
                    val scope = CoroutineScope(receiverJob + Dispatchers.Main.immediate)
                    var handedOff = false
                    try {
                        LockStateManager.unlockAndCleanup(appContext, scope)
                        val children = receiverJob.children.toList()
                        if (children.isNotEmpty()) {
                            val waiter = scope.launch {
                                children.forEach { it.join() }
                            }
                            handedOff = true
                            waiter.invokeOnCompletion {
                                receiverJob.cancel()
                                pendingResult?.finish()
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed handling ACTION_SCHEDULE_END", e)
                    } finally {
                        if (!handedOff) {
                            receiverJob.cancel()
                            pendingResult?.finish()
                        }
                    }
                } else {
                    // Alarm woke up slightly early; re-arm end backup alarm for the exact timestamp
                    ScheduleAlarmManager.scheduleEndAlarm(appContext, unlockTimestamp)
                }
            }
        }
    }
}
