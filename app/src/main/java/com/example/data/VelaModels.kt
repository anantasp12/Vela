package com.example.data

import android.graphics.drawable.Drawable
import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light");

    companion object {
        fun fromRaw(raw: String?): ThemeMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SYSTEM
    }
}

enum class VoiceGender(val label: String) {
    FEMALE("Female"),
    MALE("Male");

    companion object {
        fun fromRaw(raw: String?): VoiceGender =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FEMALE
    }
}

enum class FocusMode(val label: String) {
    STUDY("Study Time"),
    WORK("Work Time");

    companion object {
        fun fromRaw(raw: String?): FocusMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: STUDY
    }
}

enum class SessionStatus {
    ACTIVE,
    COMPLETED,
    ENDED_EARLY;

    companion object {
        fun fromRaw(raw: String?): SessionStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ACTIVE
    }
}

enum class TaskCategory(val label: String) {
    STUDY("Study"),
    WORK("Work"),
    PERSONAL("Personal");

    companion object {
        fun fromRaw(raw: String?): TaskCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: STUDY
    }
}

enum class MemoryTag(val label: String) {
    ROUTINE("Routine"),
    STUDY("Study"),
    GOAL("Goal"),
    NOTE("Note");

    companion object {
        fun fromRaw(raw: String?): MemoryTag =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NOTE
    }
}

enum class ChatRole {
    USER,
    ASSISTANT;

    companion object {
        fun fromRaw(raw: String?): ChatRole =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ASSISTANT
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val themeMode: String = ThemeMode.SYSTEM.name,
    val voiceGender: String = VoiceGender.FEMALE.name,
    val strictModeEnabled: Boolean = false,
    val blockedPackages: List<String> = emptyList(),
    val activeSessionEndEpochMs: Long = 0L,
    val activeSessionMode: String = "NONE",
    val activeSessionStrict: Boolean = false,
    val activeSessionDurationMinutes: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FocusSchedule(
    @DocumentId val id: String = "",
    val userId: String = "",
    val label: String = "",
    val mode: String = FocusMode.STUDY.name,
    val startMinuteOfDay: Int = 540,
    val endMinuteOfDay: Int = 600,
    val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5),
    val enabled: Boolean = true,
    val strictLocked: Boolean = false,
    val archived: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FocusSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val mode: String = FocusMode.STUDY.name,
    val plannedMinutes: Int = 25,
    val completedMinutes: Int = 0,
    val strictEnforced: Boolean = false,
    val status: String = SessionStatus.ACTIVE.name,
    val dateKey: String = "",
    val archived: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DailyReport(
    @DocumentId val id: String = "",
    val userId: String = "",
    val dateKey: String = "",
    val focusMinutes: Int = 0,
    val studyMinutes: Int = 0,
    val workMinutes: Int = 0,
    val completedSessions: Int = 0,
    val blockedAttempts: Int = 0,
    val emergencyOpens: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FocusTask(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val category: String = TaskCategory.STUDY.name,
    val completed: Boolean = false,
    val archived: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MemoryNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val content: String = "",
    val tag: String = MemoryTag.ROUTINE.name,
    val archived: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = ChatRole.USER.name,
    val text: String = "",
    val actionSummary: String = "",
    val archived: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

enum class AppProtectionStatus(val badgeText: String) {
    BLOCKABLE("Can Block"),
    ALWAYS_OPEN_CALL_SMS("Always Open — Calls & SMS"),
    ALWAYS_OPEN_GOV("Always Open — Gov & ID"),
    ALWAYS_OPEN_AI("Always Open — AI App"),
    ALWAYS_OPEN_ESSENTIAL("Always Open — Essential")
}

enum class AppCategory(val label: String) {
    SOCIAL("Social"),
    VIDEO("Video"),
    GAMES("Games"),
    ESSENTIAL("Always Open"),
    OTHER("Other")
}

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val category: AppCategory,
    val protectionStatus: AppProtectionStatus,
    val icon: Drawable? = null
) {
    val canBeBlocked: Boolean
        get() = protectionStatus == AppProtectionStatus.BLOCKABLE
}

const val OWNER_ADMIN_EMAIL = "anantshreeprajapat982@gmail.com"

enum class SubscriptionStatus(val label: String) {
    TRIAL("Free Trial"),
    ACTIVE("Active Pass"),
    LIFETIME("Lifetime"),
    REVOKED("Revoked");

    companion object {
        fun fromRaw(raw: String?): SubscriptionStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TRIAL
    }
}

@Keep
@IgnoreExtraProperties
data class UserSubscription(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val displayName: String = "",
    val status: String = SubscriptionStatus.TRIAL.name,
    val planLabel: String = "Free Trial",
    val expiresAtEpochMs: Long = 0L,
    val renewalRequested: Boolean = false,
    val requestNote: String = "",
    val revokedReason: String = "",
    val aiEnabled: Boolean = true,
    val neuralVoiceEnabled: Boolean = false,
    val dailyAiLimitOverride: Int = -1,
    @ServerTimestamp val trialStartedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AccessControlConfig(
    @DocumentId val id: String = "",
    val allowNewTrials: Boolean = true,
    val defaultTrialDays: Int = 3,
    val ownerContactNote: String = "Contact the Vela Focus owner to activate or renew your subscription.",
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "1.0",
    val updateDownloadUrl: String = "",
    val updateNotes: String = "",
    val forceUpdate: Boolean = false,
    val defaultDailyAiLimit: Int = 10,
    val allowAiInTrial: Boolean = false,
    val allowNeuralVoiceForUsers: Boolean = false,
    val useLiteModelForUsers: Boolean = true,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DailyAiUsage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val dateKey: String = "",
    val messageCount: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DeviceTrial(
    @DocumentId val id: String = "",
    val deviceHash: String = "",
    val firstUserId: String = "",
    val firstEmail: String = "",
    @ServerTimestamp val trialStartedAt: Timestamp? = null
)
