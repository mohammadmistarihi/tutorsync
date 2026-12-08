package com.example.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.MainActivity
import com.example.data.model.PlannedSession
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

class SessionAlarmScheduler(private val context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    data class StoredAlarm(
        val sessionId: String,
        val triggerAtMs: Long,
        val title: String,
        val timeLabel: String
    )

    fun syncAlarmsForSessions(
        sessions: List<PlannedSession>,
        courseNameById: Map<String, String>
    ) {
        val now = System.currentTimeMillis()
        val existingIds = loadStoredAlarms().map { it.sessionId }.toSet()
        val activeAlarms = mutableListOf<StoredAlarm>()

        for (session in sessions) {
            if (!session.alarmEnabled || session.status == "cancelled" || session.status == "completed") {
                cancelAlarm(session.id)
                continue
            }
            val sessionStartMs = parseDateTimeMs(session.date, session.startTime) ?: continue
            val triggerAtMs = sessionStartMs - (session.alarmLeadMinutes * 60_000L)
            if (triggerAtMs <= now) continue

            val courseLabel = session.courseIds
                .mapNotNull { courseNameById[it] }
                .joinToString(" · ")
                .ifBlank { "Tutoring Session" }
            val title = "$courseLabel (${session.startTime})"
            val alarm = StoredAlarm(
                sessionId = session.id,
                triggerAtMs = triggerAtMs,
                title = title,
                timeLabel = "${session.date} at ${session.startTime}"
            )
            scheduleExactAlarm(alarm)
            activeAlarms.add(alarm)
        }

        val activeIds = activeAlarms.map { it.sessionId }.toSet()
        for (oldId in existingIds - activeIds) {
            cancelAlarm(oldId)
        }
        saveStoredAlarms(activeAlarms)
    }

    fun scheduleTestAlarmInSeconds(seconds: Int = 5) {
        val triggerAt = System.currentTimeMillis() + seconds * 1000L
        val alarm = StoredAlarm(
            sessionId = "test_alarm_preview",
            triggerAtMs = triggerAt,
            title = "Tutoring Session Starting Soon",
            timeLabel = "Test Alarm (${seconds}s preview)"
        )
        scheduleExactAlarm(alarm)
    }

    fun rescheduleStoredAlarms() {
        val now = System.currentTimeMillis()
        val stored = loadStoredAlarms().filter { it.triggerAtMs > now }
        stored.forEach { scheduleExactAlarm(it) }
        saveStoredAlarms(stored)
    }

    fun canScheduleExact(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun scheduleExactAlarm(alarm: StoredAlarm) {
        val intent = Intent(appContext, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_TRIGGER_ALARM
            putExtra(AlarmReceiver.EXTRA_SESSION_ID, alarm.sessionId)
            putExtra(AlarmReceiver.EXTRA_TITLE, alarm.title)
            putExtra(AlarmReceiver.EXTRA_TIME_LABEL, alarm.timeLabel)
        }
        val requestCode = alarm.sessionId.hashCode()
        val triggerIntent = PendingIntent.getBroadcast(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showIntent = PendingIntent.getActivity(
            appContext,
            requestCode,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    alarm.triggerAtMs,
                    triggerIntent
                )
            } else {
                val alarmClockInfo = AlarmManager.AlarmClockInfo(alarm.triggerAtMs, showIntent)
                alarmManager.setAlarmClock(alarmClockInfo, triggerIntent)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Exact alarm permission denied, falling back to setAndAllowWhileIdle", e)
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alarm.triggerAtMs,
                triggerIntent
            )
        }
    }

    fun cancelAlarm(sessionId: String) {
        val intent = Intent(appContext, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_TRIGGER_ALARM
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    private fun parseDateTimeMs(date: String, time: String): Long? {
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            fmt.isLenient = false
            fmt.parse("$date $time")?.time
        } catch (_: Exception) {
            null
        }
    }

    private fun saveStoredAlarms(alarms: List<StoredAlarm>) {
        val arr = JSONArray()
        alarms.forEach { a ->
            arr.put(
                JSONObject().apply {
                    put("sessionId", a.sessionId)
                    put("triggerAtMs", a.triggerAtMs)
                    put("title", a.title)
                    put("timeLabel", a.timeLabel)
                }
            )
        }
        prefs.edit().putString(KEY_ALARMS, arr.toString()).apply()
    }

    private fun loadStoredAlarms(): List<StoredAlarm> {
        val raw = prefs.getString(KEY_ALARMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                StoredAlarm(
                    sessionId = obj.optString("sessionId"),
                    triggerAtMs = obj.optLong("triggerAtMs"),
                    title = obj.optString("title"),
                    timeLabel = obj.optString("timeLabel")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val TAG = "SessionAlarmScheduler"
        private const val PREFS_NAME = "tutorsync_alarms"
        private const val KEY_ALARMS = "stored_alarms_json"
    }
}
