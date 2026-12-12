package com.example.system

import android.content.Context
import android.content.SharedPreferences
import com.example.data.FocusMode
import com.example.data.FocusSchedule
import com.example.data.VoiceGender
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

data class ActiveFocusState(
    val active: Boolean = false,
    val fromSchedule: Boolean = false,
    val mode: FocusMode = FocusMode.STUDY,
    val label: String = "",
    val sessionId: String = "",
    val startEpochMs: Long = 0L,
    val endEpochMs: Long = 0L,
    val plannedMinutes: Int = 0,
    val strictEnforced: Boolean = false,
    val remainingSeconds: Long = 0L,
    val progress: Float = 0f
)

data class PendingReportDeltas(
    val blockedAttempts: Int = 0,
    val emergencyOpens: Int = 0,
    val completedSessionId: String = "",
    val completedMode: String = "",
    val completedMinutes: Int = 0
)

data class AiRuntimePolicy(
    val allowed: Boolean = false,
    val reason: String = "AI Helper is currently unavailable.",
    val useCloudNeuralVoice: Boolean = false,
    val useLiteModel: Boolean = true,
    val isOwner: Boolean = false,
    val remainingToday: Int = 0
)

object LocalFocusStore {
    private const val PREFS_NAME = "vela_focus_runtime_store"
    private const val KEY_MANUAL_ACTIVE = "manual_active"
    private const val KEY_MANUAL_MODE = "manual_mode"
    private const val KEY_MANUAL_SESSION_ID = "manual_session_id"
    private const val KEY_MANUAL_START_MS = "manual_start_ms"
    private const val KEY_MANUAL_END_MS = "manual_end_ms"
    private const val KEY_MANUAL_PLANNED_MIN = "manual_planned_min"
    private const val KEY_MANUAL_STRICT = "manual_strict"
    private const val KEY_BLOCKED_PACKAGES_CSV = "blocked_packages_csv"
    private const val KEY_SCHEDULES_JSON = "schedules_json"
    private const val KEY_PENDING_BLOCKED = "pending_blocked_attempts"
    private const val KEY_PENDING_EMERGENCY = "pending_emergency_opens"
    private const val KEY_PENDING_COMPLETED_ID = "pending_completed_id"
    private const val KEY_PENDING_COMPLETED_MODE = "pending_completed_mode"
    private const val KEY_PENDING_COMPLETED_MIN = "pending_completed_min"
    private const val KEY_EMERGENCY_ALLOW_PKG = "emergency_allow_pkg"
    private const val KEY_EMERGENCY_ALLOW_UNTIL = "emergency_allow_until"
    private const val KEY_VOICE_GENDER = "voice_gender"
    private const val KEY_LAST_BLOCKED_APP_NAME = "last_blocked_app_name"
    private const val KEY_ACCESS_LOCKED = "access_locked"
    private const val KEY_AI_ALLOWED = "ai_allowed"
    private const val KEY_AI_REASON = "ai_reason"
    private const val KEY_AI_CLOUD_VOICE = "ai_cloud_voice"
    private const val KEY_AI_LITE_MODEL = "ai_lite_model"
    private const val KEY_AI_IS_OWNER = "ai_is_owner"
    private const val KEY_AI_REMAINING_TODAY = "ai_remaining_today"

    private val _stateFlow = MutableStateFlow(ActiveFocusState())
    val stateFlow: StateFlow<ActiveFocusState> = _stateFlow.asStateFlow()

    private val _deltasTick = MutableStateFlow(0L)
    val deltasTick: StateFlow<Long> = _deltasTick.asStateFlow()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun refreshState(context: Context, nowMs: Long = System.currentTimeMillis()): ActiveFocusState {
        val state = evaluateActiveFocus(context, nowMs)
        _stateFlow.value = state
        return state
    }

    fun startManualSession(
        context: Context,
        sessionId: String,
        mode: FocusMode,
        plannedMinutes: Int,
        startEpochMs: Long,
        endEpochMs: Long,
        strictEnforced: Boolean
    ) {
        prefs(context).edit()
            .putBoolean(KEY_MANUAL_ACTIVE, true)
            .putString(KEY_MANUAL_SESSION_ID, sessionId)
            .putString(KEY_MANUAL_MODE, mode.name)
            .putLong(KEY_MANUAL_START_MS, startEpochMs)
            .putLong(KEY_MANUAL_END_MS, endEpochMs)
            .putInt(KEY_MANUAL_PLANNED_MIN, plannedMinutes)
            .putBoolean(KEY_MANUAL_STRICT, strictEnforced)
            .putString(KEY_LAST_BLOCKED_APP_NAME, "")
            .commit()
        refreshState(context)
    }

    fun stopManualSession(context: Context, recordCompletion: Boolean = false) {
        val p = prefs(context)
        val wasActive = p.getBoolean(KEY_MANUAL_ACTIVE, false)
        val sessionId = p.getString(KEY_MANUAL_SESSION_ID, "").orEmpty()
        val mode = p.getString(KEY_MANUAL_MODE, FocusMode.STUDY.name).orEmpty()
        val plannedMin = p.getInt(KEY_MANUAL_PLANNED_MIN, 0)

        val editor = p.edit()
            .putBoolean(KEY_MANUAL_ACTIVE, false)
            .putLong(KEY_MANUAL_END_MS, 0L)
            .putBoolean(KEY_MANUAL_STRICT, false)
            .putString(KEY_LAST_BLOCKED_APP_NAME, "")

        if (recordCompletion && wasActive && plannedMin > 0) {
            editor
                .putString(KEY_PENDING_COMPLETED_ID, sessionId)
                .putString(KEY_PENDING_COMPLETED_MODE, mode)
                .putInt(KEY_PENDING_COMPLETED_MIN, plannedMin)
        }
        editor.commit()
        FocusOverlayManager.dismissOverlay(context)
        refreshState(context)
        if (recordCompletion && wasActive) {
            _deltasTick.value = System.currentTimeMillis()
        }
    }

    // Stored as CSV with synchronous commit() to avoid Android's SharedPreferences.putStringSet cross-service bug.
    fun setBlockedPackages(context: Context, packages: Set<String>) {
        val csv = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
        prefs(context).edit()
            .putString(KEY_BLOCKED_PACKAGES_CSV, csv)
            .commit()
    }

    fun getBlockedPackages(context: Context): Set<String> {
        val csv = prefs(context).getString(KEY_BLOCKED_PACKAGES_CSV, "").orEmpty()
        if (csv.isBlank()) return emptySet()
        return csv.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun setVoiceGender(context: Context, gender: VoiceGender) {
        prefs(context).edit().putString(KEY_VOICE_GENDER, gender.name).apply()
    }

    fun getVoiceGender(context: Context): VoiceGender =
        VoiceGender.fromRaw(prefs(context).getString(KEY_VOICE_GENDER, VoiceGender.FEMALE.name))

    fun setAccessLocked(context: Context, locked: Boolean) {
        prefs(context).edit().putBoolean(KEY_ACCESS_LOCKED, locked).commit()
        if (locked) {
            stopManualSession(context, recordCompletion = false)
            FocusOverlayManager.dismissOverlay(context)
        } else {
            refreshState(context)
        }
    }

    fun isAccessLocked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ACCESS_LOCKED, false)

    fun setAiRuntimePolicy(context: Context, policy: AiRuntimePolicy) {
        prefs(context).edit()
            .putBoolean(KEY_AI_ALLOWED, policy.allowed)
            .putString(KEY_AI_REASON, policy.reason)
            .putBoolean(KEY_AI_CLOUD_VOICE, policy.useCloudNeuralVoice)
            .putBoolean(KEY_AI_LITE_MODEL, policy.useLiteModel)
            .putBoolean(KEY_AI_IS_OWNER, policy.isOwner)
            .putInt(KEY_AI_REMAINING_TODAY, policy.remainingToday)
            .commit()
    }

    fun getAiRuntimePolicy(context: Context): AiRuntimePolicy {
        val p = prefs(context)
        return AiRuntimePolicy(
            allowed = p.getBoolean(KEY_AI_ALLOWED, false),
            reason = p.getString(KEY_AI_REASON, "AI Helper is currently unavailable.").orEmpty(),
            useCloudNeuralVoice = p.getBoolean(KEY_AI_CLOUD_VOICE, false),
            useLiteModel = p.getBoolean(KEY_AI_LITE_MODEL, true),
            isOwner = p.getBoolean(KEY_AI_IS_OWNER, false),
            remainingToday = p.getInt(KEY_AI_REMAINING_TODAY, 0)
        )
    }

    fun cacheSchedules(context: Context, schedules: List<FocusSchedule>) {
        val arr = JSONArray()
        schedules.filter { it.enabled && !it.archived }.forEach { s ->
            val obj = JSONObject().apply {
                put("id", s.id)
                put("label", s.label)
                put("mode", s.mode)
                put("start", s.startMinuteOfDay)
                put("end", s.endMinuteOfDay)
                put("strict", s.strictLocked)
                put("days", JSONArray(s.daysOfWeek))
            }
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_SCHEDULES_JSON, arr.toString()).commit()
        refreshState(context)
    }

    fun grantTemporaryEmergencyAccess(context: Context, packagePrefix: String, durationMs: Long = 3 * 60_000L) {
        prefs(context).edit()
            .putString(KEY_EMERGENCY_ALLOW_PKG, packagePrefix.lowercase())
            .putLong(KEY_EMERGENCY_ALLOW_UNTIL, System.currentTimeMillis() + durationMs)
            .commit()
    }

    fun isTemporarilyAllowedForEmergency(context: Context, packageName: String): Boolean {
        val p = prefs(context)
        val until = p.getLong(KEY_EMERGENCY_ALLOW_UNTIL, 0L)
        if (System.currentTimeMillis() > until) return false
        val prefix = p.getString(KEY_EMERGENCY_ALLOW_PKG, "").orEmpty()
        return prefix.isNotBlank() && packageName.lowercase().contains(prefix)
    }

    fun recordBlockedAttempt(context: Context, appName: String) {
        val p = prefs(context)
        val cur = p.getInt(KEY_PENDING_BLOCKED, 0)
        p.edit()
            .putInt(KEY_PENDING_BLOCKED, cur + 1)
            .putString(KEY_LAST_BLOCKED_APP_NAME, appName)
            .commit()
        _deltasTick.value = System.currentTimeMillis()
    }

    fun recordEmergencyOpen(context: Context) {
        val p = prefs(context)
        val cur = p.getInt(KEY_PENDING_EMERGENCY, 0)
        p.edit().putInt(KEY_PENDING_EMERGENCY, cur + 1).commit()
        _deltasTick.value = System.currentTimeMillis()
    }

    fun consumePendingDeltas(context: Context): PendingReportDeltas {
        val p = prefs(context)
        val blocked = p.getInt(KEY_PENDING_BLOCKED, 0)
        val emergency = p.getInt(KEY_PENDING_EMERGENCY, 0)
        val compId = p.getString(KEY_PENDING_COMPLETED_ID, "").orEmpty()
        val compMode = p.getString(KEY_PENDING_COMPLETED_MODE, "").orEmpty()
        val compMin = p.getInt(KEY_PENDING_COMPLETED_MIN, 0)

        if (blocked > 0 || emergency > 0 || compMin > 0) {
            p.edit()
                .putInt(KEY_PENDING_BLOCKED, 0)
                .putInt(KEY_PENDING_EMERGENCY, 0)
                .putString(KEY_PENDING_COMPLETED_ID, "")
                .putString(KEY_PENDING_COMPLETED_MODE, "")
                .putInt(KEY_PENDING_COMPLETED_MIN, 0)
                .commit()
        }
        return PendingReportDeltas(
            blockedAttempts = blocked,
            emergencyOpens = emergency,
            completedSessionId = compId,
            completedMode = compMode,
            completedMinutes = compMin
        )
    }

    fun evaluateActiveFocus(context: Context, nowMs: Long = System.currentTimeMillis()): ActiveFocusState {
        val p = prefs(context)
        if (p.getBoolean(KEY_ACCESS_LOCKED, false)) {
            return ActiveFocusState(active = false)
        }
        val manualActive = p.getBoolean(KEY_MANUAL_ACTIVE, false)
        val endMs = p.getLong(KEY_MANUAL_END_MS, 0L)
        val startMs = p.getLong(KEY_MANUAL_START_MS, 0L)
        val plannedMin = p.getInt(KEY_MANUAL_PLANNED_MIN, 0)
        val manualStrict = p.getBoolean(KEY_MANUAL_STRICT, false)
        val mode = FocusMode.fromRaw(p.getString(KEY_MANUAL_MODE, FocusMode.STUDY.name))
        val sessionId = p.getString(KEY_MANUAL_SESSION_ID, "").orEmpty()

        if (manualActive && endMs > nowMs) {
            val totalMs = (endMs - startMs).coerceAtLeast(1000L)
            val remainingMs = (endMs - nowMs).coerceAtLeast(0L)
            val progress = (1f - (remainingMs.toFloat() / totalMs.toFloat())).coerceIn(0f, 1f)
            return ActiveFocusState(
                active = true,
                fromSchedule = false,
                mode = mode,
                label = mode.label,
                sessionId = sessionId,
                startEpochMs = startMs,
                endEpochMs = endMs,
                plannedMinutes = plannedMin,
                strictEnforced = manualStrict,
                remainingSeconds = (remainingMs + 999L) / 1000L,
                progress = progress
            )
        } else if (manualActive && endMs in 1..nowMs) {
            stopManualSession(context, recordCompletion = true)
        }

        val scheduleMatch = findActiveScheduleWindow(p.getString(KEY_SCHEDULES_JSON, "[]").orEmpty(), nowMs)
        if (scheduleMatch != null) {
            return scheduleMatch
        }

        return ActiveFocusState(active = false)
    }

    private fun findActiveScheduleWindow(jsonStr: String, nowMs: Long): ActiveFocusState? {
        val arr = runCatching { JSONArray(jsonStr) }.getOrNull() ?: return null
        if (arr.length() == 0) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val isoDay = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 7
        }
        val currentMinute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val currentSecond = cal.get(Calendar.SECOND)

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val daysArr = obj.optJSONArray("days") ?: continue
            var dayMatches = false
            for (d in 0 until daysArr.length()) {
                if (daysArr.optInt(d) == isoDay) {
                    dayMatches = true
                    break
                }
            }
            if (!dayMatches) continue

            val startMin = obj.optInt("start", 0)
            val endMin = obj.optInt("end", 0)
            if (startMin == endMin) continue

            val inWindow = if (startMin < endMin) {
                currentMinute in startMin until endMin
            } else {
                currentMinute >= startMin || currentMinute < endMin
            }
            if (!inWindow) continue

            val totalMinutes = if (startMin < endMin) {
                endMin - startMin
            } else {
                (1440 - startMin) + endMin
            }
            val elapsedMinutes = if (currentMinute >= startMin) {
                currentMinute - startMin
            } else {
                (1440 - startMin) + currentMinute
            }
            val remainingSec = ((totalMinutes - elapsedMinutes) * 60L - currentSecond).coerceAtLeast(1L)
            val totalSec = (totalMinutes * 60L).coerceAtLeast(60L)
            val progress = (1f - (remainingSec.toFloat() / totalSec.toFloat())).coerceIn(0f, 1f)

            return ActiveFocusState(
                active = true,
                fromSchedule = true,
                mode = FocusMode.fromRaw(obj.optString("mode", FocusMode.STUDY.name)),
                label = obj.optString("label", "Scheduled Focus"),
                sessionId = obj.optString("id", ""),
                startEpochMs = nowMs - (totalSec - remainingSec) * 1000L,
                endEpochMs = nowMs + remainingSec * 1000L,
                plannedMinutes = totalMinutes,
                strictEnforced = obj.optBoolean("strict", false),
                remainingSeconds = remainingSec,
                progress = progress
            )
        }
        return null
    }
}
