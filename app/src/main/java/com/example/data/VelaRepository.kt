package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import com.example.BuildConfig
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VelaRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user write." }
        }
        return uid
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    private fun <T> Flow<T>.logAndRethrowFirestoreErrors(
        uid: String,
        operationType: OperationType,
        path: String
    ): Flow<T> = catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }

    // ---- User Profile & Synced Settings ----

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            userDoc(uid).snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.GET, path)
        )
    }

    suspend fun ensureUserProfile(userId: String, displayName: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = userDoc(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val safeName = displayName.trim().take(100)
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "themeMode" to ThemeMode.SYSTEM.name,
                    "voiceGender" to VoiceGender.FEMALE.name,
                    "strictModeEnabled" to false,
                    "blockedPackages" to emptyList<String>(),
                    "activeSessionEndEpochMs" to 0L,
                    "activeSessionMode" to "NONE",
                    "activeSessionStrict" to false,
                    "activeSessionDurationMinutes" to 0,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserPreferences(
        userId: String,
        themeMode: ThemeMode? = null,
        voiceGender: VoiceGender? = null,
        strictModeEnabled: Boolean? = null,
        blockedPackages: List<String>? = null
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            themeMode?.let { updates["themeMode"] = it.name }
            voiceGender?.let { updates["voiceGender"] = it.name }
            strictModeEnabled?.let { updates["strictModeEnabled"] = it }
            blockedPackages?.let { list ->
                updates["blockedPackages"] = list.distinct().take(200).map { it.take(200) }
            }
            userDoc(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun syncActiveSession(
        userId: String,
        endEpochMs: Long,
        mode: String,
        strict: Boolean,
        durationMinutes: Int
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val safeMode = if (mode in listOf("NONE", "STUDY", "WORK")) mode else "NONE"
            val updates = mapOf(
                "activeSessionEndEpochMs" to endEpochMs.coerceAtLeast(0L),
                "activeSessionMode" to safeMode,
                "activeSessionStrict" to strict,
                "activeSessionDurationMinutes" to durationMinutes.coerceIn(0, 1440),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            userDoc(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ---- Recurring Focus Schedules (Zero-Deletion: archive only) ----

    fun observeSchedules(userId: String): Flow<List<FocusSchedule>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/schedules"
        emitAll(
            userDoc(uid).collection("schedules").snapshots()
                .map { snap ->
                    snap.toObjects(FocusSchedule::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.startMinuteOfDay }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun addSchedule(
        userId: String,
        label: String,
        mode: FocusMode,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysOfWeek: List<Int>,
        strictLocked: Boolean
    ): Result<String> {
        val path = "users/$userId/schedules"
        return try {
            val uid = requireUserId(userId)
            val cleanLabel = label.trim().ifBlank { mode.label }.take(60)
            val cleanDays = daysOfWeek.filter { it in 1..7 }.distinct().sorted().ifEmpty { listOf(1, 2, 3, 4, 5) }
            val docRef = userDoc(uid).collection("schedules").document()
            val payload = mapOf(
                "userId" to uid,
                "label" to cleanLabel,
                "mode" to mode.name,
                "startMinuteOfDay" to startMinuteOfDay.coerceIn(0, 1439),
                "endMinuteOfDay" to endMinuteOfDay.coerceIn(0, 1439),
                "daysOfWeek" to cleanDays,
                "enabled" to true,
                "strictLocked" to strictLocked,
                "archived" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleScheduleEnabled(userId: String, scheduleId: String, enabled: Boolean): Result<Unit> {
        val path = "users/$userId/schedules/$scheduleId"
        return try {
            val uid = requireUserId(userId)
            require(scheduleId.isNotBlank())
            userDoc(uid).collection("schedules").document(scheduleId).update(
                mapOf(
                    "enabled" to enabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun archiveSchedule(userId: String, scheduleId: String, archived: Boolean): Result<Unit> {
        val path = "users/$userId/schedules/$scheduleId"
        return try {
            val uid = requireUserId(userId)
            require(scheduleId.isNotBlank())
            userDoc(uid).collection("schedules").document(scheduleId).update(
                mapOf(
                    "archived" to archived,
                    "enabled" to !archived,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ---- Focus Sessions (Zero-Deletion + Terminal State Locking) ----

    fun observeSessions(userId: String): Flow<List<FocusSession>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/sessions"
        emitAll(
            userDoc(uid).collection("sessions").snapshots()
                .map { snap ->
                    snap.toObjects(FocusSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun createSession(
        userId: String,
        mode: FocusMode,
        plannedMinutes: Int,
        strictEnforced: Boolean,
        dateKey: String = todayDateKey()
    ): Result<String> {
        val path = "users/$userId/sessions"
        return try {
            val uid = requireUserId(userId)
            val docRef = userDoc(uid).collection("sessions").document()
            val payload = mapOf(
                "userId" to uid,
                "mode" to mode.name,
                "plannedMinutes" to plannedMinutes.coerceIn(1, 1440),
                "completedMinutes" to 0,
                "strictEnforced" to strictEnforced,
                "status" to SessionStatus.ACTIVE.name,
                "dateKey" to dateKey,
                "archived" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun finishSession(
        userId: String,
        sessionId: String,
        completedMinutes: Int,
        status: SessionStatus
    ): Result<Unit> {
        val path = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId(userId)
            require(sessionId.isNotBlank())
            userDoc(uid).collection("sessions").document(sessionId).update(
                mapOf(
                    "completedMinutes" to completedMinutes.coerceIn(0, 1440),
                    "status" to status.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ---- Real-Time Daily Usage Reports (Starts at 0, Zero-Deletion) ----

    fun observeDailyReports(userId: String): Flow<List<DailyReport>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/daily_reports"
        emitAll(
            userDoc(uid).collection("daily_reports").snapshots()
                .map { snap ->
                    snap.toObjects(DailyReport::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.dateKey }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun recordDailyMetrics(
        userId: String,
        dateKey: String = todayDateKey(),
        focusMinutesDelta: Int = 0,
        studyMinutesDelta: Int = 0,
        workMinutesDelta: Int = 0,
        completedSessionsDelta: Int = 0,
        blockedAttemptsDelta: Int = 0,
        emergencyOpensDelta: Int = 0
    ): Result<Unit> {
        val path = "users/$userId/daily_reports/$dateKey"
        return try {
            val uid = requireUserId(userId)
            val docRef = userDoc(uid).collection("daily_reports").document(dateKey)
            db.runTransaction { txn ->
                val snap = txn.get(docRef)
                if (!snap.exists()) {
                    txn.set(
                        docRef,
                        mapOf(
                            "userId" to uid,
                            "dateKey" to dateKey,
                            "focusMinutes" to focusMinutesDelta.coerceIn(0, 10000),
                            "studyMinutes" to studyMinutesDelta.coerceIn(0, 10000),
                            "workMinutes" to workMinutesDelta.coerceIn(0, 10000),
                            "completedSessions" to completedSessionsDelta.coerceIn(0, 500),
                            "blockedAttempts" to blockedAttemptsDelta.coerceIn(0, 10000),
                            "emergencyOpens" to emergencyOpensDelta.coerceIn(0, 10000),
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    val curFocus = (snap.getLong("focusMinutes") ?: 0L).toInt()
                    val curStudy = (snap.getLong("studyMinutes") ?: 0L).toInt()
                    val curWork = (snap.getLong("workMinutes") ?: 0L).toInt()
                    val curSessions = (snap.getLong("completedSessions") ?: 0L).toInt()
                    val curBlocked = (snap.getLong("blockedAttempts") ?: 0L).toInt()
                    val curEmergency = (snap.getLong("emergencyOpens") ?: 0L).toInt()
                    txn.update(
                        docRef,
                        mapOf(
                            "focusMinutes" to (curFocus + focusMinutesDelta).coerceIn(0, 10000),
                            "studyMinutes" to (curStudy + studyMinutesDelta).coerceIn(0, 10000),
                            "workMinutes" to (curWork + workMinutesDelta).coerceIn(0, 10000),
                            "completedSessions" to (curSessions + completedSessionsDelta).coerceIn(0, 500),
                            "blockedAttempts" to (curBlocked + blockedAttemptsDelta).coerceIn(0, 10000),
                            "emergencyOpens" to (curEmergency + emergencyOpensDelta).coerceIn(0, 10000),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ---- Personal Tasks (Zero-Deletion: archive only) ----

    fun observeTasks(userId: String): Flow<List<FocusTask>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/tasks"
        emitAll(
            userDoc(uid).collection("tasks").snapshots()
                .map { snap ->
                    snap.toObjects(FocusTask::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun addTask(userId: String, title: String, category: TaskCategory): Result<String> {
        val path = "users/$userId/tasks"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "Task title cannot be empty" }
            val docRef = userDoc(uid).collection("tasks").document()
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "title" to cleanTitle,
                    "category" to category.name,
                    "completed" to false,
                    "archived" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun setTaskCompleted(userId: String, taskId: String, completed: Boolean): Result<Unit> {
        val path = "users/$userId/tasks/$taskId"
        return try {
            val uid = requireUserId(userId)
            require(taskId.isNotBlank())
            userDoc(uid).collection("tasks").document(taskId).update(
                mapOf(
                    "completed" to completed,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun archiveTask(userId: String, taskId: String, archived: Boolean): Result<Unit> {
        val path = "users/$userId/tasks/$taskId"
        return try {
            val uid = requireUserId(userId)
            require(taskId.isNotBlank())
            userDoc(uid).collection("tasks").document(taskId).update(
                mapOf(
                    "archived" to archived,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ---- AI Memory & Routine Notes (Zero-Deletion: archive only) ----

    fun observeMemories(userId: String): Flow<List<MemoryNote>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/memories"
        emitAll(
            userDoc(uid).collection("memories").snapshots()
                .map { snap ->
                    snap.toObjects(MemoryNote::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun addMemory(userId: String, content: String, tag: MemoryTag): Result<String> {
        val path = "users/$userId/memories"
        return try {
            val uid = requireUserId(userId)
            val cleanContent = content.trim().take(400)
            require(cleanContent.isNotEmpty()) { "Memory note cannot be empty" }
            val docRef = userDoc(uid).collection("memories").document()
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "content" to cleanContent,
                    "tag" to tag.name,
                    "archived" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun archiveMemory(userId: String, memoryId: String, archived: Boolean): Result<Unit> {
        val path = "users/$userId/memories/$memoryId"
        return try {
            val uid = requireUserId(userId)
            require(memoryId.isNotBlank())
            userDoc(uid).collection("memories").document(memoryId).update(
                mapOf(
                    "archived" to archived,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ---- Voice AI Chat Messages (Zero-Deletion: archive only) ----

    fun observeChatMessages(userId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/chat_messages"
        emitAll(
            userDoc(uid).collection("chat_messages").snapshots()
                .map { snap ->
                    snap.toObjects(ChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt?.seconds ?: Long.MAX_VALUE }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun addChatMessage(
        userId: String,
        role: ChatRole,
        text: String,
        actionSummary: String = ""
    ): Result<String> {
        val path = "users/$userId/chat_messages"
        return try {
            val uid = requireUserId(userId)
            val cleanText = text.trim().take(4000)
            require(cleanText.isNotEmpty()) { "Message text cannot be empty" }
            val docRef = userDoc(uid).collection("chat_messages").document()
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "role" to role.name,
                    "text" to cleanText,
                    "actionSummary" to actionSummary.trim().take(200),
                    "archived" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    // ---- Owner-Controlled Subscriptions & Real-Time Access Control ----

    private fun subscriptionDoc(uid: String) = db.collection("subscriptions").document(uid)

    private fun accessControlDoc() = db.collection("app_settings").document("access_control")

    fun observeUserSubscription(userId: String): Flow<UserSubscription?> = flow {
        val uid = requireUserId(userId)
        val path = "subscriptions/$uid"
        emitAll(
            subscriptionDoc(uid).snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(UserSubscription::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.GET, path)
        )
    }

    fun observeAccessControlConfig(): Flow<AccessControlConfig> = flow {
        val uid = requireUserId()
        val path = "app_settings/access_control"
        emitAll(
            accessControlDoc().snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(AccessControlConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            ?: AccessControlConfig()
                    } else {
                        AccessControlConfig()
                    }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.GET, path)
        )
    }

    fun observeAllSubscriptions(ownerUserId: String): Flow<List<UserSubscription>> = flow {
        val uid = requireUserId(ownerUserId)
        val path = "subscriptions"
        emitAll(
            db.collection("subscriptions").snapshots()
                .map { snap ->
                    snap.toObjects(UserSubscription::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareByDescending<UserSubscription> { it.renewalRequested }
                                .thenByDescending { it.updatedAt?.seconds ?: 0L }
                        )
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.LIST, path)
        )
    }

    suspend fun ensureUserSubscription(
        userId: String,
        email: String,
        displayName: String,
        ownerAccount: Boolean
    ): Result<Unit> {
        val path = "subscriptions/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = subscriptionDoc(uid)
            val snap = docRef.get().await()
            val authEmail = (auth.currentUser?.email ?: email).trim().take(160)
            val safeName = displayName.trim().ifBlank { "Focus User" }.take(100)

            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "email" to authEmail,
                    "displayName" to safeName,
                    "status" to if (ownerAccount) SubscriptionStatus.LIFETIME.name else SubscriptionStatus.TRIAL.name,
                    "planLabel" to if (ownerAccount) "Owner Lifetime" else "Free Trial",
                    "expiresAtEpochMs" to 0L,
                    "renewalRequested" to false,
                    "requestNote" to "",
                    "revokedReason" to "",
                    "aiEnabled" to true,
                    "neuralVoiceEnabled" to ownerAccount,
                    "dailyAiLimitOverride" to -1,
                    "trialStartedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else if (ownerAccount && (snap.getString("status") != SubscriptionStatus.LIFETIME.name || snap.getBoolean("neuralVoiceEnabled") != true)) {
                docRef.update(
                    mapOf(
                        "status" to SubscriptionStatus.LIFETIME.name,
                        "planLabel" to "Owner Lifetime",
                        "expiresAtEpochMs" to 0L,
                        "renewalRequested" to false,
                        "requestNote" to "",
                        "revokedReason" to "",
                        "aiEnabled" to true,
                        "neuralVoiceEnabled" to true,
                        "dailyAiLimitOverride" to -1,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun ensureDefaultAccessControlConfig(): Result<Unit> {
        val path = "app_settings/access_control"
        return try {
            requireUserId()
            val docRef = accessControlDoc()
            val snap = docRef.get().await()
            val needsSeed = !snap.exists() ||
                !snap.contains("defaultDailyAiLimit") ||
                !snap.contains("allowAiInTrial") ||
                !snap.contains("allowNeuralVoiceForUsers") ||
                !snap.contains("useLiteModelForUsers")
            if (needsSeed) {
                val existing = if (snap.exists()) {
                    snap.toObject(AccessControlConfig::class.java) ?: AccessControlConfig()
                } else {
                    AccessControlConfig(
                        latestVersionCode = BuildConfig.VERSION_CODE,
                        latestVersionName = BuildConfig.VERSION_NAME
                    )
                }
                docRef.set(
                    mapOf(
                        "allowNewTrials" to existing.allowNewTrials,
                        "defaultTrialDays" to existing.defaultTrialDays.coerceIn(0, 30),
                        "ownerContactNote" to existing.ownerContactNote.take(200),
                        "latestVersionCode" to existing.latestVersionCode.coerceIn(1, 100000),
                        "latestVersionName" to existing.latestVersionName.ifBlank { BuildConfig.VERSION_NAME }.take(30),
                        "updateDownloadUrl" to existing.updateDownloadUrl.take(500),
                        "updateNotes" to existing.updateNotes.take(300),
                        "forceUpdate" to existing.forceUpdate,
                        "defaultDailyAiLimit" to existing.defaultDailyAiLimit.coerceIn(0, 500),
                        "allowAiInTrial" to existing.allowAiInTrial,
                        "allowNeuralVoiceForUsers" to existing.allowNeuralVoiceForUsers,
                        "useLiteModelForUsers" to existing.useLiteModelForUsers,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observeTodayAiUsage(userId: String): Flow<DailyAiUsage> = flow {
        val uid = requireUserId(userId)
        val dateKey = todayDateKey()
        val path = "users/$uid/ai_usage/$dateKey"
        emitAll(
            userDoc(uid).collection("ai_usage").document(dateKey).snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(DailyAiUsage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            ?: DailyAiUsage(userId = uid, dateKey = dateKey, messageCount = 0)
                    } else {
                        DailyAiUsage(userId = uid, dateKey = dateKey, messageCount = 0)
                    }
                }
                .logAndRethrowFirestoreErrors(uid, OperationType.GET, path)
        )
    }

    suspend fun incrementTodayAiUsage(userId: String): Result<Int> {
        val dateKey = todayDateKey()
        val path = "users/$userId/ai_usage/$dateKey"
        return try {
            val uid = requireUserId(userId)
            val docRef = userDoc(uid).collection("ai_usage").document(dateKey)
            val newCount = db.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "userId" to uid,
                            "dateKey" to dateKey,
                            "messageCount" to 1,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    1
                } else {
                    val current = (snap.getLong("messageCount") ?: 0L).toInt()
                    val next = (current + 1).coerceAtMost(1000)
                    tx.update(
                        docRef,
                        mapOf(
                            "messageCount" to next,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    next
                }
            }.await()
            Result.success(newCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    /**
     * Checks whether this physical device already claimed a free trial under a different account.
     * Returns true if another account already used the device trial; false if this user owns/just claimed it.
     */
    suspend fun checkOrClaimDeviceTrial(
        userId: String,
        email: String,
        deviceHash: String
    ): Result<Boolean> {
        val path = "device_trials/$deviceHash"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("device_trials").document(deviceHash)
            val snap = docRef.get().await()
            if (snap.exists()) {
                val firstUserId = snap.getString("firstUserId").orEmpty()
                Result.success(firstUserId.isNotBlank() && firstUserId != uid)
            } else {
                val authEmail = (auth.currentUser?.email ?: email).trim().take(160)
                docRef.set(
                    mapOf(
                        "deviceHash" to deviceHash,
                        "firstUserId" to uid,
                        "firstEmail" to authEmail,
                        "trialStartedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun requestSubscriptionRenewal(userId: String, note: String): Result<Unit> {
        val path = "subscriptions/$userId"
        return try {
            val uid = requireUserId(userId)
            subscriptionDoc(uid).update(
                mapOf(
                    "renewalRequested" to true,
                    "requestNote" to note.trim().take(200),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminUpdateSubscription(
        targetUserId: String,
        status: SubscriptionStatus,
        planLabel: String,
        expiresAtEpochMs: Long,
        revokedReason: String = "",
        clearRenewalRequest: Boolean = true
    ): Result<Unit> {
        val path = "subscriptions/$targetUserId"
        return try {
            requireUserId()
            require(targetUserId.isNotBlank())
            val updates = mutableMapOf<String, Any>(
                "status" to status.name,
                "planLabel" to planLabel.trim().ifBlank { status.label }.take(60),
                "expiresAtEpochMs" to expiresAtEpochMs.coerceAtLeast(0L),
                "revokedReason" to revokedReason.trim().take(200),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (clearRenewalRequest) {
                updates["renewalRequested"] = false
                updates["requestNote"] = ""
            }
            subscriptionDoc(targetUserId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminUpdateUserAiControls(
        targetUserId: String,
        aiEnabled: Boolean,
        neuralVoiceEnabled: Boolean,
        dailyAiLimitOverride: Int
    ): Result<Unit> {
        val path = "subscriptions/$targetUserId"
        return try {
            requireUserId()
            require(targetUserId.isNotBlank())
            subscriptionDoc(targetUserId).update(
                mapOf(
                    "aiEnabled" to aiEnabled,
                    "neuralVoiceEnabled" to neuralVoiceEnabled,
                    "dailyAiLimitOverride" to dailyAiLimitOverride.coerceIn(-1, 500),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun adminUpdateAccessControlConfig(
        allowNewTrials: Boolean,
        defaultTrialDays: Int,
        ownerContactNote: String,
        latestVersionCode: Int,
        latestVersionName: String,
        updateDownloadUrl: String,
        updateNotes: String,
        forceUpdate: Boolean,
        defaultDailyAiLimit: Int,
        allowAiInTrial: Boolean,
        allowNeuralVoiceForUsers: Boolean,
        useLiteModelForUsers: Boolean
    ): Result<Unit> {
        val path = "app_settings/access_control"
        return try {
            requireUserId()
            val cleanUrl = updateDownloadUrl.trim().take(500).let {
                if (it.isEmpty() || it.startsWith("https://", ignoreCase = true)) it else ""
            }
            accessControlDoc().set(
                mapOf(
                    "allowNewTrials" to allowNewTrials,
                    "defaultTrialDays" to defaultTrialDays.coerceIn(0, 30),
                    "ownerContactNote" to ownerContactNote.trim().take(200),
                    "latestVersionCode" to latestVersionCode.coerceIn(1, 100000),
                    "latestVersionName" to latestVersionName.trim().ifBlank { BuildConfig.VERSION_NAME }.take(30),
                    "updateDownloadUrl" to cleanUrl,
                    "updateNotes" to updateNotes.trim().take(300),
                    "forceUpdate" to forceUpdate,
                    "defaultDailyAiLimit" to defaultDailyAiLimit.coerceIn(0, 500),
                    "allowAiInTrial" to allowAiInTrial,
                    "allowNeuralVoiceForUsers" to allowNeuralVoiceForUsers,
                    "useLiteModelForUsers" to useLiteModelForUsers,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    companion object {
        fun todayDateKey(): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        }

        @SuppressLint("HardwareIds")
        fun getHashedDeviceId(context: Context): String {
            val androidId = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull().orEmpty().ifBlank { "unknown_android_device" }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("vela_focus_v1:$androidId".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
