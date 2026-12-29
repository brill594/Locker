package com.brill.locker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log

object ScheduleAlarmManager {

    private const val TAG = "ScheduleAlarmManager"

    const val ACTION_SCHEDULE_START = "com.brill.locker.ACTION_SCHEDULE_START"
    const val ACTION_SCHEDULE_END = "com.brill.locker.ACTION_SCHEDULE_END"

    private const val REQUEST_CODE_START = 1001
    private const val REQUEST_CODE_END = 1002

    fun canScheduleExactAlarms(context: Context): Boolean {
        return try {
            val am = context.applicationContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                ?: return false
            am.canScheduleExactAlarms()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query canScheduleExactAlarms", e)
            false
        }
    }

    fun scheduleStartAlarm(context: Context, startTimestamp: Long) {
        scheduleAlarm(
            context = context,
            triggerAtMillis = startTimestamp,
            action = ACTION_SCHEDULE_START,
            requestCode = REQUEST_CODE_START
        )
    }

    fun scheduleEndAlarm(context: Context, endTimestamp: Long) {
        scheduleAlarm(
            context = context,
            triggerAtMillis = endTimestamp,
            action = ACTION_SCHEDULE_END,
            requestCode = REQUEST_CODE_END
        )
    }

    fun cancelStartAlarm(context: Context) {
        cancelAlarm(context, ACTION_SCHEDULE_START, REQUEST_CODE_START)
    }

    fun cancelEndAlarm(context: Context) {
        cancelAlarm(context, ACTION_SCHEDULE_END, REQUEST_CODE_END)
    }

    fun cancelAllAlarms(context: Context) {
        cancelStartAlarm(context)
        cancelEndAlarm(context)
    }

    fun cancelAlarms(context: Context) {
        cancelAllAlarms(context)
    }

    private fun scheduleAlarm(
        context: Context,
        triggerAtMillis: Long,
        action: String,
        requestCode: Int
    ) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(
            context = appContext,
            action = action,
            requestCode = requestCode,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ) ?: return

        try {
            if (canScheduleExactAlarms(appContext)) {
                try {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                    return
                } catch (e: SecurityException) {
                    Log.w(TAG, "Exact alarm denied for $action; falling back to inexact", e)
                }
            }
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to schedule alarm for $action", e)
        }
    }

    private fun cancelAlarm(context: Context, action: String, requestCode: Int) {
        val appContext = context.applicationContext
        val am = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            val pendingIntent = buildPendingIntent(
                context = appContext,
                action = action,
                requestCode = requestCode,
                flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            am.cancel(pendingIntent)
            pendingIntent.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel alarm for $action", e)
        }
    }

    private fun buildPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
        flags: Int
    ): PendingIntent? {
        val intent = Intent(context, ScheduleReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }
}
