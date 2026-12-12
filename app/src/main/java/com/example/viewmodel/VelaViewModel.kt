package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiActionType
import com.example.ai.VelaAiResponse
import com.example.ai.VelaAiService
import com.example.data.AccessControlConfig
import com.example.data.ChatMessage
import com.example.data.ChatRole
import com.example.data.DailyAiUsage
import com.example.data.DailyReport
import com.example.data.FocusMode
import com.example.data.FocusSchedule
import com.example.data.FocusSession
import com.example.data.FocusTask
import com.example.data.InstalledAppInfo
import com.example.data.MemoryNote
import com.example.data.MemoryTag
import com.example.data.OWNER_ADMIN_EMAIL
import com.example.data.SessionStatus
import com.example.data.SubscriptionStatus
import com.example.data.TaskCategory
import com.example.data.ThemeMode
import com.example.data.UserProfile
import com.example.data.UserSubscription
import com.example.data.VelaRepository
import com.example.data.VoiceGender
import com.example.system.ActiveFocusState
import com.example.system.AiRuntimePolicy
import com.example.system.ContactActionKind
import com.example.system.ContactActionOutcome
import com.example.system.FocusOverlayManager
import com.example.system.FocusTimerService
import com.example.system.InstalledAppsManager
import com.example.system.LocalFocusStore
import com.example.system.PermissionStatusSnapshot
import com.example.system.PermissionsHelper
import com.example.system.PhoneActionsHelper
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val VM_TAG = "VelaViewModel"

sealed interface SyncState<out T> {
    data object Loading : SyncState<Nothing>
    data class Ready<T>(val data: T) : SyncState<T>
    data class Error(val message: String) : SyncState<Nothing>
}

data class DailyBarPoint(
    val dateKey: String,
    val dayLabel: String,
    val studyMinutes: Int,
    val workMinutes: Int,
    val totalMinutes: Int,
    val completedSessions: Int,
    val blockedAttempts: Int,
    val emergencyOpens: Int
)

sealed interface AccessDecision {
    data object Loading : AccessDecision

    data class Allowed(
        val isOwner: Boolean,
        val status: SubscriptionStatus,
        val planLabel: String,
        val remainingMs: Long?
    ) : AccessDecision

    data class Locked(
        val status: SubscriptionStatus,
        val reason: String,
        val contactNote: String,
        val renewalRequested: Boolean,
        val requestNote: String
    ) : AccessDecision
}

data class AiQuotaStatus(
    val isOwner: Boolean = false,
    val allowed: Boolean = false,
    val reason: String = "",
    val usedToday: Int = 0,
    val dailyLimit: Int? = null,
    val useCloudNeuralVoice: Boolean = false,
    val useLiteModel: Boolean = true
) {
    val remainingToday: Int
        get() = dailyLimit?.let { (it - usedToday).coerceAtLeast(0) } ?: Int.MAX_VALUE
}

class VelaViewModel(
    private val appContext: Context,
    private val repository: VelaRepository,
    private val aiService: VelaAiService,
    val currentUserId: String,
    val userEmail: String,
    userDisplayName: String
) : ViewModel() {

    private fun <T> Flow<T>.toSyncState(label: String): StateFlow<SyncState<T>> =
        map<T, SyncState<T>> { SyncState.Ready(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(VM_TAG, "Error observing $label", rootError)
                emit(SyncState.Error(rootError.localizedMessage ?: "Failed to sync $label"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = SyncState.Loading
            )

    val isOwnerAdmin: Boolean = userEmail.equals(OWNER_ADMIN_EMAIL, ignoreCase = true)

    val subscriptionState: StateFlow<SyncState<UserSubscription?>> =
        repository.observeUserSubscription(currentUserId).toSyncState("subscription")

    val accessConfigState: StateFlow<SyncState<AccessControlConfig>> =
        repository.observeAccessControlConfig().toSyncState("access_config")

    val allSubscriptionsState: StateFlow<SyncState<List<UserSubscription>>> =
        if (isOwnerAdmin) {
            repository.observeAllSubscriptions(currentUserId).toSyncState("all_subscriptions")
        } else {
            MutableStateFlow<SyncState<List<UserSubscription>>>(SyncState.Ready(emptyList())).asStateFlow()
        }

    private val _accessDecision = MutableStateFlow<AccessDecision>(
        if (isOwnerAdmin) {
            AccessDecision.Allowed(
                isOwner = true,
                status = SubscriptionStatus.LIFETIME,
                planLabel = "Owner Admin",
                remainingMs = null
            )
        } else {
            AccessDecision.Loading
        }
    )
    val accessDecision: StateFlow<AccessDecision> = _accessDecision.asStateFlow()

    private val _renewalSubmitting = MutableStateFlow(false)
    val renewalSubmitting: StateFlow<Boolean> = _renewalSubmitting.asStateFlow()

    private val _deviceTrialUsedByOtherAccount = MutableStateFlow(false)
    private var deviceTrialChecked: Boolean = isOwnerAdmin
    private var subscriptionInitFinished: Boolean = false

    private val _pendingContactAction = MutableStateFlow<ContactActionOutcome.NeedsContactsPermission?>(null)
    val pendingContactAction: StateFlow<ContactActionOutcome.NeedsContactsPermission?> = _pendingContactAction.asStateFlow()

    val todayAiUsageState: StateFlow<SyncState<DailyAiUsage>> =
        repository.observeTodayAiUsage(currentUserId).toSyncState("ai_usage")

    private val _aiQuotaStatus = MutableStateFlow(
        if (isOwnerAdmin) {
            AiQuotaStatus(
                isOwner = true,
                allowed = true,
                reason = "",
                usedToday = 0,
                dailyLimit = null,
                useCloudNeuralVoice = true,
                useLiteModel = false
            )
        } else {
            AiQuotaStatus(
                isOwner = false,
                allowed = false,
                reason = "Checking AI quota...",
                usedToday = 0,
                dailyLimit = 10,
                useCloudNeuralVoice = false,
                useLiteModel = true
            )
        }
    )
    val aiQuotaStatus: StateFlow<AiQuotaStatus> = _aiQuotaStatus.asStateFlow()

    val profileState: StateFlow<SyncState<UserProfile?>> =
        repository.observeUserProfile(currentUserId).toSyncState("profile")

    val schedulesState: StateFlow<SyncState<List<FocusSchedule>>> =
        repository.observeSchedules(currentUserId).toSyncState("schedules")

    val sessionsState: StateFlow<SyncState<List<FocusSession>>> =
        repository.observeSessions(currentUserId).toSyncState("sessions")

    val reportsState: StateFlow<SyncState<List<DailyReport>>> =
        repository.observeDailyReports(currentUserId).toSyncState("reports")

    val tasksState: StateFlow<SyncState<List<FocusTask>>> =
        repository.observeTasks(currentUserId).toSyncState("tasks")

    val memoriesState: StateFlow<SyncState<List<MemoryNote>>> =
        repository.observeMemories(currentUserId).toSyncState("memories")

    val chatState: StateFlow<SyncState<List<ChatMessage>>> =
        repository.observeChatMessages(currentUserId).toSyncState("chat")

    val activeFocusState: StateFlow<ActiveFocusState> = LocalFocusStore.stateFlow

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _appsLoading = MutableStateFlow(true)
    val appsLoading: StateFlow<Boolean> = _appsLoading.asStateFlow()

    private val _permissions = MutableStateFlow(PermissionsHelper.getStatus(appContext))
    val permissions: StateFlow<PermissionStatusSnapshot> = _permissions.asStateFlow()

    private val _blockedPackages = MutableStateFlow(LocalFocusStore.getBlockedPackages(appContext))
    val blockedPackages: StateFlow<Set<String>> = _blockedPackages.asStateFlow()

    private var lastLocalBlockedMutationMs: Long = 0L
    private var hasSyncedCloudBlockedOnce: Boolean = false

    private val _selectedMode = MutableStateFlow(FocusMode.STUDY)
    val selectedMode: StateFlow<FocusMode> = _selectedMode.asStateFlow()

    private val _selectedMinutes = MutableStateFlow(25)
    val selectedMinutes: StateFlow<Int> = _selectedMinutes.asStateFlow()

    private val _aiThinking = MutableStateFlow(false)
    val aiThinking: StateFlow<Boolean> = _aiThinking.asStateFlow()

    private val _streamingAiReply = MutableStateFlow("")
    val streamingAiReply: StateFlow<String> = _streamingAiReply.asStateFlow()

    private val _aiError = MutableStateFlow<String?>(null)
    val aiError: StateFlow<String?> = _aiError.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _autoSpeakReplies = MutableStateFlow(true)
    val autoSpeakReplies: StateFlow<Boolean> = _autoSpeakReplies.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureUserSubscription(
                userId = currentUserId,
                email = userEmail,
                displayName = userDisplayName,
                ownerAccount = isOwnerAdmin
            )
            if (!isOwnerAdmin) {
                val deviceHash = VelaRepository.getHashedDeviceId(appContext)
                val deviceUsedResult = repository.checkOrClaimDeviceTrial(
                    userId = currentUserId,
                    email = userEmail,
                    deviceHash = deviceHash
                )
                _deviceTrialUsedByOtherAccount.value = deviceUsedResult.getOrDefault(false)
                deviceTrialChecked = true
            }
            subscriptionInitFinished = true
            recomputeAccessDecision()
            if (isOwnerAdmin) {
                repository.ensureDefaultAccessControlConfig()
            }
            repository.ensureUserProfile(currentUserId, userDisplayName)
        }
        observeRealTimeSubscriptionGate()
        refreshInstalledApps()
        refreshPermissions()
        startLocalTickerAndSync()
    }

    private fun observeRealTimeSubscriptionGate() {
        viewModelScope.launch {
            subscriptionState.collect {
                recomputeAccessDecision()
                recomputeAiQuotaStatus()
            }
        }
        viewModelScope.launch {
            accessConfigState.collect {
                recomputeAccessDecision()
                recomputeAiQuotaStatus()
            }
        }
        viewModelScope.launch {
            todayAiUsageState.collect {
                recomputeAiQuotaStatus()
            }
        }
    }

    private fun recomputeAiQuotaStatus(): AiQuotaStatus {
        val next = computeAiQuotaStatus()
        _aiQuotaStatus.value = next
        LocalFocusStore.setAiRuntimePolicy(
            appContext,
            AiRuntimePolicy(
                allowed = next.allowed,
                reason = next.reason,
                useCloudNeuralVoice = next.useCloudNeuralVoice,
                useLiteModel = next.useLiteModel,
                isOwner = next.isOwner,
                remainingToday = if (next.isOwner) 9999 else next.remainingToday
            )
        )
        return next
    }

    private fun computeAiQuotaStatus(): AiQuotaStatus {
        val usedToday = (todayAiUsageState.value as? SyncState.Ready)?.data?.messageCount ?: 0
        if (isOwnerAdmin) {
            return AiQuotaStatus(
                isOwner = true,
                allowed = true,
                reason = "",
                usedToday = usedToday,
                dailyLimit = null,
                useCloudNeuralVoice = true,
                useLiteModel = false
            )
        }

        val config = (accessConfigState.value as? SyncState.Ready)?.data ?: AccessControlConfig()
        val sub = (subscriptionState.value as? SyncState.Ready)?.data
            ?: return AiQuotaStatus(
                isOwner = false,
                allowed = false,
                reason = "Checking your AI access...",
                usedToday = usedToday,
                dailyLimit = config.defaultDailyAiLimit,
                useCloudNeuralVoice = false,
                useLiteModel = config.useLiteModelForUsers
            )

        val status = SubscriptionStatus.fromRaw(sub.status)
        val effectiveLimit = if (sub.dailyAiLimitOverride >= 0) {
            sub.dailyAiLimitOverride
        } else {
            config.defaultDailyAiLimit
        }
        val useCloudNeural = config.allowNeuralVoiceForUsers || sub.neuralVoiceEnabled
        val useLite = config.useLiteModelForUsers

        val blockReason = when {
            !sub.aiEnabled -> "AI Helper is turned off for your account by the owner."
            status == SubscriptionStatus.TRIAL && !config.allowAiInTrial ->
                "AI Helper is disabled during free trials. Focus timer, app blocking, schedules, tasks, and reports remain fully active."
            effectiveLimit <= 0 -> "AI Helper is currently paused by the owner."
            usedToday >= effectiveLimit ->
                "You've reached today's AI limit ($usedToday/$effectiveLimit messages). It resets automatically tomorrow."
            else -> ""
        }

        return AiQuotaStatus(
            isOwner = false,
            allowed = blockReason.isEmpty(),
            reason = blockReason,
            usedToday = usedToday,
            dailyLimit = effectiveLimit,
            useCloudNeuralVoice = useCloudNeural,
            useLiteModel = useLite
        )
    }

    private fun recomputeAccessDecision(nowMs: Long = System.currentTimeMillis()) {
        val next = computeAccessDecision(nowMs)
        _accessDecision.value = next
        when (next) {
            is AccessDecision.Locked -> {
                if (!LocalFocusStore.isAccessLocked(appContext)) {
                    LocalFocusStore.setAccessLocked(appContext, true)
                    FocusTimerService.stop(appContext)
                    FocusOverlayManager.dismissOverlay(appContext)
                }
            }
            is AccessDecision.Allowed -> {
                if (LocalFocusStore.isAccessLocked(appContext)) {
                    LocalFocusStore.setAccessLocked(appContext, false)
                }
            }
            AccessDecision.Loading -> Unit
        }
    }

    private fun computeAccessDecision(nowMs: Long): AccessDecision {
        if (isOwnerAdmin) {
            return AccessDecision.Allowed(
                isOwner = true,
                status = SubscriptionStatus.LIFETIME,
                planLabel = "Owner Admin",
                remainingMs = null
            )
        }

        val config = (accessConfigState.value as? SyncState.Ready)?.data ?: AccessControlConfig()
        val subSync = subscriptionState.value

        return when (subSync) {
            SyncState.Loading -> AccessDecision.Loading
            is SyncState.Error -> AccessDecision.Locked(
                status = SubscriptionStatus.REVOKED,
                reason = "Unable to verify your subscription status right now. Please check your connection or contact the owner.",
                contactNote = config.ownerContactNote,
                renewalRequested = false,
                requestNote = ""
            )
            is SyncState.Ready -> {
                val sub = subSync.data
                if (sub == null) {
                    if (!subscriptionInitFinished) {
                        AccessDecision.Loading
                    } else {
                        AccessDecision.Locked(
                            status = SubscriptionStatus.TRIAL,
                            reason = "Subscription setup is pending approval from the owner.",
                            contactNote = config.ownerContactNote,
                            renewalRequested = false,
                            requestNote = ""
                        )
                    }
                } else {
                    val status = SubscriptionStatus.fromRaw(sub.status)
                    when (status) {
                        SubscriptionStatus.LIFETIME -> AccessDecision.Allowed(
                            isOwner = false,
                            status = SubscriptionStatus.LIFETIME,
                            planLabel = sub.planLabel.ifBlank { "Lifetime Pass" },
                            remainingMs = null
                        )
                        SubscriptionStatus.REVOKED -> AccessDecision.Locked(
                            status = SubscriptionStatus.REVOKED,
                            reason = sub.revokedReason.ifBlank {
                                "Your access to Vela Focus has been revoked by the owner."
                            },
                            contactNote = config.ownerContactNote,
                            renewalRequested = sub.renewalRequested,
                            requestNote = sub.requestNote
                        )
                        SubscriptionStatus.ACTIVE -> {
                            val remaining = sub.expiresAtEpochMs - nowMs
                            if (remaining > 0L) {
                                AccessDecision.Allowed(
                                    isOwner = false,
                                    status = SubscriptionStatus.ACTIVE,
                                    planLabel = sub.planLabel.ifBlank { "Active Pass" },
                                    remainingMs = remaining
                                )
                            } else {
                                AccessDecision.Locked(
                                    status = SubscriptionStatus.ACTIVE,
                                    reason = "Your ${sub.planLabel.ifBlank { "subscription" }} has expired.",
                                    contactNote = config.ownerContactNote,
                                    renewalRequested = sub.renewalRequested,
                                    requestNote = sub.requestNote
                                )
                            }
                        }
                        SubscriptionStatus.TRIAL -> {
                            if (!deviceTrialChecked) {
                                AccessDecision.Loading
                            } else if (_deviceTrialUsedByOtherAccount.value) {
                                AccessDecision.Locked(
                                    status = SubscriptionStatus.TRIAL,
                                    reason = "A free trial was already used on this device with another account. Request approval from the owner to unlock Vela Focus.",
                                    contactNote = config.ownerContactNote,
                                    renewalRequested = sub.renewalRequested,
                                    requestNote = sub.requestNote
                                )
                            } else if (!config.allowNewTrials || config.defaultTrialDays <= 0) {
                                AccessDecision.Locked(
                                    status = SubscriptionStatus.TRIAL,
                                    reason = "Free trials are currently closed. Request approval from the owner to unlock Vela Focus.",
                                    contactNote = config.ownerContactNote,
                                    renewalRequested = sub.renewalRequested,
                                    requestNote = sub.requestNote
                                )
                            } else {
                                val trialStartMs = sub.trialStartedAt?.toDate()?.time ?: nowMs
                                val trialEndMs = trialStartMs + config.defaultTrialDays * 86_400_000L
                                val remaining = trialEndMs - nowMs
                                if (remaining > 0L) {
                                    AccessDecision.Allowed(
                                        isOwner = false,
                                        status = SubscriptionStatus.TRIAL,
                                        planLabel = "Free Trial (${config.defaultTrialDays}d)",
                                        remainingMs = remaining
                                    )
                                } else {
                                    AccessDecision.Locked(
                                        status = SubscriptionStatus.TRIAL,
                                        reason = "Your ${config.defaultTrialDays}-day free trial has ended.",
                                        contactNote = config.ownerContactNote,
                                        renewalRequested = sub.renewalRequested,
                                        requestNote = sub.requestNote
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun startLocalTickerAndSync() {
        // Keep local countdown state and live subscription expiry accurate every second
        viewModelScope.launch {
            while (isActive) {
                recomputeAccessDecision()
                LocalFocusStore.refreshState(appContext)
                if (_accessDecision.value !is AccessDecision.Locked) {
                    flushPendingDeltasToCloud()
                }
                delay(1000L)
            }
        }

        // Mirror cloud profile changes (blocked apps, voice gender, multi-device active session) into LocalFocusStore
        viewModelScope.launch {
            profileState.collect { sync ->
                val profile = (sync as? SyncState.Ready)?.data ?: return@collect
                val cloudBlocked = profile.blockedPackages.toSet()
                val localBlocked = _blockedPackages.value
                val recentlyMutatedLocally = (System.currentTimeMillis() - lastLocalBlockedMutationMs) < 2500L

                if (!hasSyncedCloudBlockedOnce) {
                    hasSyncedCloudBlockedOnce = true
                    if (cloudBlocked.isEmpty() && localBlocked.isNotEmpty()) {
                        // Preserve locally toggled apps before first cloud profile sync
                        repository.updateUserPreferences(currentUserId, blockedPackages = localBlocked.toList())
                    } else {
                        _blockedPackages.value = cloudBlocked
                        LocalFocusStore.setBlockedPackages(appContext, cloudBlocked)
                    }
                } else if (!recentlyMutatedLocally) {
                    _blockedPackages.value = cloudBlocked
                    LocalFocusStore.setBlockedPackages(appContext, cloudBlocked)
                }

                LocalFocusStore.setVoiceGender(appContext, VoiceGender.fromRaw(profile.voiceGender))

                // Multi-device session sync: if another device started a session that hasn't ended yet
                val now = System.currentTimeMillis()
                val local = LocalFocusStore.evaluateActiveFocus(appContext, now)
                if (!local.active && profile.activeSessionEndEpochMs > now + 2000L && profile.activeSessionMode != "NONE") {
                    val mode = FocusMode.fromRaw(profile.activeSessionMode)
                    val durationMin = profile.activeSessionDurationMinutes.coerceAtLeast(1)
                    val startMs = (profile.activeSessionEndEpochMs - durationMin * 60_000L).coerceAtMost(now)
                    LocalFocusStore.startManualSession(
                        context = appContext,
                        sessionId = "",
                        mode = mode,
                        plannedMinutes = durationMin,
                        startEpochMs = startMs,
                        endEpochMs = profile.activeSessionEndEpochMs,
                        strictEnforced = profile.activeSessionStrict
                    )
                    FocusTimerService.start(appContext)
                }
            }
        }

        // Mirror cloud schedules into LocalFocusStore for zero-latency background schedule enforcement
        viewModelScope.launch {
            schedulesState.collect { sync ->
                val list = (sync as? SyncState.Ready)?.data ?: return@collect
                LocalFocusStore.cacheSchedules(appContext, list)
                val state = LocalFocusStore.refreshState(appContext)
                if (state.active && state.fromSchedule) {
                    FocusTimerService.start(appContext)
                }
            }
        }
    }

    private suspend fun flushPendingDeltasToCloud() {
        val deltas = LocalFocusStore.consumePendingDeltas(appContext)
        if (deltas.blockedAttempts == 0 && deltas.emergencyOpens == 0 && deltas.completedMinutes == 0) {
            return
        }
        val completedSessionsDelta = if (deltas.completedMinutes > 0) 1 else 0
        val studyMin = if (deltas.completedMode == FocusMode.STUDY.name) deltas.completedMinutes else 0
        val workMin = if (deltas.completedMode == FocusMode.WORK.name) deltas.completedMinutes else 0

        if (deltas.completedSessionId.isNotBlank() && deltas.completedMinutes > 0) {
            repository.finishSession(
                userId = currentUserId,
                sessionId = deltas.completedSessionId,
                completedMinutes = deltas.completedMinutes,
                status = SessionStatus.COMPLETED
            )
            repository.syncActiveSession(currentUserId, 0L, "NONE", false, 0)
        }

        repository.recordDailyMetrics(
            userId = currentUserId,
            focusMinutesDelta = deltas.completedMinutes,
            studyMinutesDelta = studyMin,
            workMinutesDelta = workMin,
            completedSessionsDelta = completedSessionsDelta,
            blockedAttemptsDelta = deltas.blockedAttempts,
            emergencyOpensDelta = deltas.emergencyOpens
        )
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _appsLoading.value = true
            _installedApps.value = InstalledAppsManager.loadInstalledApps(appContext)
            _appsLoading.value = false
        }
    }

    fun refreshPermissions() {
        _permissions.value = PermissionsHelper.getStatus(appContext)
    }

    fun setFocusMode(mode: FocusMode) {
        if (activeFocusState.value.active && activeFocusState.value.strictEnforced) {
            showBanner("Strict Mode is active. Mode is locked until your timer ends.")
            return
        }
        _selectedMode.value = mode
    }

    fun setSelectedMinutes(minutes: Int) {
        if (activeFocusState.value.active && activeFocusState.value.strictEnforced) {
            showBanner("Strict Mode is active. Timer length is locked.")
            return
        }
        _selectedMinutes.value = minutes.coerceIn(1, 720)
    }

    fun startFocusForMinutes(
        minutes: Int = _selectedMinutes.value,
        mode: FocusMode = _selectedMode.value,
        strictOverride: Boolean? = null
    ) {
        val safeMinutes = minutes.coerceIn(1, 720)
        val profile = (profileState.value as? SyncState.Ready)?.data
        val strict = strictOverride ?: (profile?.strictModeEnabled ?: false)

        refreshPermissions()
        val currentBlocked = _blockedPackages.value
        LocalFocusStore.setBlockedPackages(appContext, currentBlocked)

        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val endMs = now + safeMinutes * 60_000L
            val sessionId = repository.createSession(
                userId = currentUserId,
                mode = mode,
                plannedMinutes = safeMinutes,
                strictEnforced = strict
            ).getOrDefault("")

            LocalFocusStore.startManualSession(
                context = appContext,
                sessionId = sessionId,
                mode = mode,
                plannedMinutes = safeMinutes,
                startEpochMs = now,
                endEpochMs = endMs,
                strictEnforced = strict
            )
            FocusTimerService.start(appContext)
            repository.syncActiveSession(currentUserId, endMs, mode.name, strict, safeMinutes)

            val perms = _permissions.value
            val msg = when {
                !perms.canBlockApps ->
                    "Timer started! Enable Display Over Apps + Usage Access or Accessibility in Setup to block apps."
                currentBlocked.isEmpty() ->
                    "Timer started! Turn on apps to block in Apps & Time → Blocked Apps."
                else ->
                    "Started ${safeMinutes}m ${mode.label}${if (strict) " (Strict)" else ""} • Blocking ${currentBlocked.size} apps."
            }
            showBanner(msg)
        }
    }

    fun testBlockingOverlay() {
        refreshPermissions()
        if (!PermissionsHelper.hasOverlayPermission(appContext)) {
            showBanner("Turn on 'Display Over Other Apps' first so the blocking shield can appear.")
            return
        }
        FocusOverlayManager.showBlockingOverlay(
            context = appContext,
            blockedAppName = "Test App",
            isTestPreview = true
        )
    }

    fun startFocusUntilClockTime(targetHour24: Int, targetMinute: Int) {
        val nowCal = Calendar.getInstance()
        val targetCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, targetHour24.coerceIn(0, 23))
            set(Calendar.MINUTE, targetMinute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowCal.timeInMillis + 30_000L) {
                add(Calendar.DAY_OF_MONTH, 1)
            }
        }
        val diffMinutes = (((targetCal.timeInMillis - nowCal.timeInMillis) + 59_999L) / 60_000L)
            .toInt()
            .coerceIn(1, 720)
        _selectedMinutes.value = diffMinutes
        startFocusForMinutes(minutes = diffMinutes, mode = _selectedMode.value)
    }

    fun stopActiveSession() {
        val current = activeFocusState.value
        if (!current.active) return
        if (current.strictEnforced) {
            showBanner("Strict Mode is ON. You cannot stop early until the countdown ends.")
            return
        }
        if (current.fromSchedule) {
            showBanner("This session is running from an active schedule. Disable the schedule to stop.")
            return
        }

        val elapsedMinutes = (((System.currentTimeMillis() - current.startEpochMs) / 60_000L)
            .toInt()
            .coerceIn(0, current.plannedMinutes))

        LocalFocusStore.stopManualSession(appContext, recordCompletion = false)
        FocusTimerService.stop(appContext)

        viewModelScope.launch {
            if (current.sessionId.isNotBlank()) {
                repository.finishSession(
                    userId = currentUserId,
                    sessionId = current.sessionId,
                    completedMinutes = elapsedMinutes,
                    status = SessionStatus.ENDED_EARLY
                )
            }
            repository.syncActiveSession(currentUserId, 0L, "NONE", false, 0)
            if (elapsedMinutes > 0) {
                repository.recordDailyMetrics(
                    userId = currentUserId,
                    focusMinutesDelta = elapsedMinutes,
                    studyMinutesDelta = if (current.mode == FocusMode.STUDY) elapsedMinutes else 0,
                    workMinutesDelta = if (current.mode == FocusMode.WORK) elapsedMinutes else 0
                )
            }
            showBanner("Session ended. All apps are unblocked.")
        }
    }

    fun toggleStrictMode(enabled: Boolean) {
        val current = activeFocusState.value
        if (current.active && current.strictEnforced && !enabled) {
            showBanner("Strict Mode cannot be turned off while a locked session is running.")
            return
        }
        viewModelScope.launch {
            repository.updateUserPreferences(currentUserId, strictModeEnabled = enabled)
        }
    }

    fun updateThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.updateUserPreferences(currentUserId, themeMode = mode)
        }
    }

    fun updateVoiceGender(gender: VoiceGender) {
        LocalFocusStore.setVoiceGender(appContext, gender)
        viewModelScope.launch {
            repository.updateUserPreferences(currentUserId, voiceGender = gender)
        }
    }

    fun toggleAutoSpeak(enabled: Boolean) {
        _autoSpeakReplies.value = enabled
    }

    fun toggleAppBlocked(app: InstalledAppInfo, blocked: Boolean) {
        if (!app.canBeBlocked) {
            showBanner("${app.appName} is permanently Always Open and cannot be blocked.")
            return
        }
        if (activeFocusState.value.active && activeFocusState.value.strictEnforced) {
            showBanner("Strict Mode is active. Blocked apps stay locked until time ends.")
            return
        }

        lastLocalBlockedMutationMs = System.currentTimeMillis()
        val nextSet = _blockedPackages.value.toMutableSet()
        if (blocked) nextSet.add(app.packageName) else nextSet.remove(app.packageName)

        _blockedPackages.value = nextSet
        LocalFocusStore.setBlockedPackages(appContext, nextSet)
        viewModelScope.launch {
            repository.updateUserPreferences(currentUserId, blockedPackages = nextSet.toList())
        }
    }

    // ---- Recurring Schedules ----

    fun createSchedule(
        label: String,
        mode: FocusMode,
        startMinuteOfDay: Int,
        endMinuteOfDay: Int,
        daysOfWeek: List<Int>,
        strictLocked: Boolean
    ) {
        viewModelScope.launch {
            val res = repository.addSchedule(
                userId = currentUserId,
                label = label,
                mode = mode,
                startMinuteOfDay = startMinuteOfDay,
                endMinuteOfDay = endMinuteOfDay,
                daysOfWeek = daysOfWeek,
                strictLocked = strictLocked
            )
            if (res.isSuccess) {
                showBanner("Schedule saved and synced.")
            } else {
                showBanner("Could not save schedule. Please try again.")
            }
        }
    }

    fun toggleSchedule(schedule: FocusSchedule, enabled: Boolean) {
        val current = activeFocusState.value
        if (current.active && current.strictEnforced && !enabled) {
            showBanner("Strict Mode is active. Schedules cannot be turned off right now.")
            return
        }
        viewModelScope.launch {
            repository.toggleScheduleEnabled(currentUserId, schedule.id, enabled)
        }
    }

    fun archiveSchedule(schedule: FocusSchedule, archived: Boolean = true) {
        val current = activeFocusState.value
        if (current.active && current.strictEnforced && archived) {
            showBanner("Strict Mode is active. Schedules are locked until the session ends.")
            return
        }
        viewModelScope.launch {
            repository.archiveSchedule(currentUserId, schedule.id, archived)
            showBanner(if (archived) "Schedule archived safely." else "Schedule restored.")
        }
    }

    // ---- Tasks & Memories (Archive-only) ----

    fun addTask(title: String, category: TaskCategory = TaskCategory.STUDY) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repository.addTask(currentUserId, clean, category)
        }
    }

    fun toggleTaskCompleted(task: FocusTask) {
        viewModelScope.launch {
            repository.setTaskCompleted(currentUserId, task.id, !task.completed)
        }
    }

    fun archiveTask(task: FocusTask, archived: Boolean = true) {
        viewModelScope.launch {
            repository.archiveTask(currentUserId, task.id, archived)
            showBanner(if (archived) "Task archived safely." else "Task restored.")
        }
    }

    fun addMemory(content: String, tag: MemoryTag = MemoryTag.ROUTINE) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repository.addMemory(currentUserId, clean, tag)
            showBanner("Routine memory saved for Vela AI.")
        }
    }

    fun archiveMemory(memory: MemoryNote, archived: Boolean = true) {
        viewModelScope.launch {
            repository.archiveMemory(currentUserId, memory.id, archived)
            showBanner(if (archived) "Memory archived safely." else "Memory restored.")
        }
    }

    // ---- Fast Personal Voice AI Companion (Live Streaming + Sentence-Pipelined TTS) ----

    fun sendToVelaAi(
        prompt: String,
        onBeginSpeechStream: () -> Long,
        onEnqueueSpeechSentence: (String, Long) -> Unit,
        onFinishSpeechStream: (Long) -> Unit,
        onCancelSpeechStream: () -> Unit
    ) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || _aiThinking.value) return

        val quota = recomputeAiQuotaStatus()
        if (!quota.allowed) {
            _aiError.value = quota.reason.ifBlank { "AI Helper is currently unavailable for your account." }
            return
        }

        _aiError.value = null
        _streamingAiReply.value = ""
        _aiThinking.value = true

        viewModelScope.launch {
            // Enforce cloud daily message counter before calling Gemini for non-owner users
            if (!isOwnerAdmin) {
                val incResult = repository.incrementTodayAiUsage(currentUserId)
                if (incResult.isFailure) {
                    _aiThinking.value = false
                    _aiError.value = "Could not verify your daily AI quota. Please check your connection."
                    return@launch
                }
                val newCount = incResult.getOrDefault(quota.usedToday + 1)
                val limit = quota.dailyLimit ?: 0
                if (limit in 1 until newCount) {
                    _aiThinking.value = false
                    _aiError.value = "You've reached today's AI limit ($limit/$limit messages). It resets tomorrow."
                    return@launch
                }
            }

            // Save user message concurrently so cloud write never delays Gemini first-token latency
            launch {
                repository.addChatMessage(currentUserId, ChatRole.USER, cleanPrompt)
            }

            var speechSessionId = if (_autoSpeakReplies.value) onBeginSpeechStream() else -1L
            try {
                val memories = (memoriesState.value as? SyncState.Ready)?.data.orEmpty()
                val tasks = (tasksState.value as? SyncState.Ready)?.data.orEmpty()
                val recentMessages = (chatState.value as? SyncState.Ready)?.data.orEmpty()
                val focus = activeFocusState.value
                val focusSummary = if (focus.active) {
                    "Active ${focus.mode.label}, ${FocusTimerService.formatHms(focus.remainingSeconds)} left, Strict Mode ${if (focus.strictEnforced) "ON" else "OFF"}"
                } else {
                    "No active focus session"
                }

                val response = aiService.askCompanionStreaming(
                    userPrompt = cleanPrompt,
                    memories = memories,
                    tasks = tasks,
                    recentMessages = recentMessages,
                    activeFocusSummary = focusSummary,
                    forceLiteModel = quota.useLiteModel,
                    onPartialText = { partial ->
                        _streamingAiReply.value = partial
                    },
                    onSentenceReady = { sentence ->
                        if (_autoSpeakReplies.value && speechSessionId != -1L) {
                            onEnqueueSpeechSentence(sentence, speechSessionId)
                        }
                    },
                    onStreamReset = {
                        _streamingAiReply.value = ""
                        if (_autoSpeakReplies.value) {
                            speechSessionId = onBeginSpeechStream()
                        }
                    }
                )

                if (speechSessionId != -1L) {
                    onFinishSpeechStream(speechSessionId)
                }

                val actionSummary = executeAiAction(response, tasks)
                repository.addChatMessage(
                    userId = currentUserId,
                    role = ChatRole.ASSISTANT,
                    text = response.replyText,
                    actionSummary = actionSummary
                )
                _streamingAiReply.value = ""
            } catch (e: TimeoutCancellationException) {
                Log.e(VM_TAG, "Vela AI timed out", e)
                onCancelSpeechStream()
                _streamingAiReply.value = ""
                _aiError.value = "Vela AI took too long to reply. Please try again."
            } catch (e: CancellationException) {
                onCancelSpeechStream()
                _streamingAiReply.value = ""
                throw e
            } catch (e: Exception) {
                Log.e(VM_TAG, "Vela AI failed", e)
                onCancelSpeechStream()
                _streamingAiReply.value = ""
                _aiError.value = e.localizedMessage ?: "Vela AI could not respond right now."
            } finally {
                _aiThinking.value = false
            }
        }
    }

    private suspend fun executeAiAction(response: VelaAiResponse, existingTasks: List<FocusTask>): String {
        return when (response.actionType) {
            AiActionType.NONE -> ""
            AiActionType.START_TIMER -> {
                val mins = response.timerMinutes.takeIf { it > 0 } ?: 25
                val mode = FocusMode.fromRaw(response.timerMode)
                startFocusForMinutes(minutes = mins, mode = mode)
                "Started ${mins}m ${mode.label}"
            }
            AiActionType.ADD_TASK -> {
                val title = response.taskTitle.ifBlank { "Focus task" }
                repository.addTask(currentUserId, title, TaskCategory.STUDY)
                "Added task: $title"
            }
            AiActionType.COMPLETE_TASK -> {
                val target = response.taskTitle.lowercase()
                val match = existingTasks.firstOrNull {
                    !it.archived && !it.completed && it.title.lowercase().contains(target)
                }
                if (match != null) {
                    repository.setTaskCompleted(currentUserId, match.id, true)
                    "Completed task: ${match.title}"
                } else ""
            }
            AiActionType.SAVE_MEMORY -> {
                val note = response.memoryText
                if (note.isNotBlank()) {
                    repository.addMemory(currentUserId, note, MemoryTag.fromRaw(response.memoryTag))
                    "Saved to AI memory"
                } else ""
            }
            AiActionType.WHATSAPP -> handleContactOutcome(
                PhoneActionsHelper.openWhatsApp(
                    context = appContext,
                    phoneNumber = response.targetContact,
                    message = response.messageBody,
                    countAsEmergency = false
                )
            )
            AiActionType.SMS -> handleContactOutcome(
                PhoneActionsHelper.openSms(
                    context = appContext,
                    phoneNumber = response.targetContact,
                    body = response.messageBody,
                    countAsEmergency = false
                )
            )
            AiActionType.CALL -> handleContactOutcome(
                PhoneActionsHelper.openCall(
                    context = appContext,
                    phoneNumber = response.targetContact,
                    countAsEmergency = false
                )
            )
            AiActionType.EMAIL -> {
                PhoneActionsHelper.openEmail(
                    context = appContext,
                    to = response.targetContact,
                    subject = response.messageSubject,
                    body = response.messageBody,
                    countAsEmergency = false
                )
                "Opened Email Draft"
            }
            AiActionType.WEB_SEARCH -> {
                val query = response.searchQuery.ifBlank { response.messageBody }
                PhoneActionsHelper.openWebSearch(
                    context = appContext,
                    query = query,
                    countAsEmergency = false
                )
                "Searched web: $query"
            }
        }
    }

    private fun handleContactOutcome(outcome: ContactActionOutcome): String {
        return when (outcome) {
            is ContactActionOutcome.Launched -> {
                _pendingContactAction.value = null
                outcome.summary
            }
            is ContactActionOutcome.NeedsContactsPermission -> {
                _pendingContactAction.value = outcome
                "Allow Contacts to ${outcome.kind.label.lowercase()} ${outcome.targetName}"
            }
            is ContactActionOutcome.ContactNotFound -> {
                _pendingContactAction.value = null
                "Contact not found: ${outcome.targetName}"
            }
        }
    }

    fun retryPendingContactAction() {
        val pending = _pendingContactAction.value ?: return
        _pendingContactAction.value = null
        val outcome = when (pending.kind) {
            ContactActionKind.CALL -> PhoneActionsHelper.openCall(
                context = appContext,
                phoneNumber = pending.targetName,
                countAsEmergency = false
            )
            ContactActionKind.SMS -> PhoneActionsHelper.openSms(
                context = appContext,
                phoneNumber = pending.targetName,
                body = pending.messageBody,
                countAsEmergency = false
            )
            ContactActionKind.WHATSAPP -> PhoneActionsHelper.openWhatsApp(
                context = appContext,
                phoneNumber = pending.targetName,
                message = pending.messageBody,
                countAsEmergency = false
            )
        }
        when (outcome) {
            is ContactActionOutcome.Launched -> showBanner(outcome.summary)
            is ContactActionOutcome.ContactNotFound -> showBanner("Could not find \"${outcome.targetName}\" in your contacts.")
            is ContactActionOutcome.NeedsContactsPermission -> {
                _pendingContactAction.value = outcome
                showBanner("Contacts access is needed to find ${outcome.targetName}.")
            }
        }
    }

    fun dismissPendingContactAction() {
        _pendingContactAction.value = null
    }

    // ---- 7-Day Real-Time Chart Builder (All zeros until real activity happens) ----

    fun buildLastSevenDays(reports: List<DailyReport>): List<DailyBarPoint> {
        val byDate = reports.associateBy { it.dateKey }
        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayFmt = SimpleDateFormat("EEE", Locale.US)
        val cal = Calendar.getInstance()
        val points = mutableListOf<DailyBarPoint>()

        for (offset in 6 downTo 0) {
            val c = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -offset) }
            val key = keyFmt.format(c.time)
            val label = if (offset == 0) "Today" else dayFmt.format(c.time)
            val rep = byDate[key]
            points.add(
                DailyBarPoint(
                    dateKey = key,
                    dayLabel = label,
                    studyMinutes = rep?.studyMinutes ?: 0,
                    workMinutes = rep?.workMinutes ?: 0,
                    totalMinutes = rep?.focusMinutes ?: 0,
                    completedSessions = rep?.completedSessions ?: 0,
                    blockedAttempts = rep?.blockedAttempts ?: 0,
                    emergencyOpens = rep?.emergencyOpens ?: 0
                )
            )
        }
        return points
    }

    // ---- Subscription Renewal & Owner Admin Controls ----

    fun submitRenewalRequest(note: String) {
        if (_renewalSubmitting.value) return
        _renewalSubmitting.value = true
        viewModelScope.launch {
            val res = repository.requestSubscriptionRenewal(currentUserId, note)
            _renewalSubmitting.value = false
            if (res.isSuccess) {
                showBanner("Renewal request sent to the owner.")
            } else {
                showBanner("Could not send request. Please try again.")
            }
        }
    }

    fun adminGrantDays(sub: UserSubscription, days: Int, planLabel: String) {
        if (!isOwnerAdmin) return
        val now = System.currentTimeMillis()
        val currentStatus = SubscriptionStatus.fromRaw(sub.status)
        val baseEpochMs = if (currentStatus == SubscriptionStatus.ACTIVE && sub.expiresAtEpochMs > now) {
            sub.expiresAtEpochMs
        } else {
            now
        }
        val nextExpiry = baseEpochMs + days.coerceAtLeast(1) * 86_400_000L
        viewModelScope.launch {
            val res = repository.adminUpdateSubscription(
                targetUserId = sub.userId,
                status = SubscriptionStatus.ACTIVE,
                planLabel = planLabel,
                expiresAtEpochMs = nextExpiry,
                revokedReason = "",
                clearRenewalRequest = true
            )
            if (res.isSuccess) {
                showBanner("Unlocked ${sub.displayName.ifBlank { sub.email }} ($planLabel).")
            } else {
                showBanner("Could not update subscription.")
            }
        }
    }

    fun adminGrantLifetime(sub: UserSubscription) {
        if (!isOwnerAdmin) return
        viewModelScope.launch {
            val res = repository.adminUpdateSubscription(
                targetUserId = sub.userId,
                status = SubscriptionStatus.LIFETIME,
                planLabel = "Lifetime Pass",
                expiresAtEpochMs = 0L,
                revokedReason = "",
                clearRenewalRequest = true
            )
            if (res.isSuccess) {
                showBanner("Granted Lifetime access to ${sub.displayName.ifBlank { sub.email }}.")
            } else {
                showBanner("Could not grant Lifetime access.")
            }
        }
    }

    fun adminRevokeUser(sub: UserSubscription, reason: String) {
        if (!isOwnerAdmin) return
        if (sub.email.equals(OWNER_ADMIN_EMAIL, ignoreCase = true)) {
            showBanner("Owner account cannot be revoked.")
            return
        }
        viewModelScope.launch {
            val res = repository.adminUpdateSubscription(
                targetUserId = sub.userId,
                status = SubscriptionStatus.REVOKED,
                planLabel = "Revoked",
                expiresAtEpochMs = 0L,
                revokedReason = reason.ifBlank { "Access revoked by owner." },
                clearRenewalRequest = true
            )
            if (res.isSuccess) {
                showBanner("Revoked ${sub.displayName.ifBlank { sub.email }} immediately.")
            } else {
                showBanner("Could not revoke access.")
            }
        }
    }

    fun adminUpdateTrialSettings(
        allowNewTrials: Boolean,
        defaultTrialDays: Int,
        ownerContactNote: String
    ) {
        if (!isOwnerAdmin) return
        val current = (accessConfigState.value as? SyncState.Ready)?.data ?: AccessControlConfig()
        viewModelScope.launch {
            val res = repository.adminUpdateAccessControlConfig(
                allowNewTrials = allowNewTrials,
                defaultTrialDays = defaultTrialDays,
                ownerContactNote = ownerContactNote,
                latestVersionCode = current.latestVersionCode,
                latestVersionName = current.latestVersionName,
                updateDownloadUrl = current.updateDownloadUrl,
                updateNotes = current.updateNotes,
                forceUpdate = current.forceUpdate,
                defaultDailyAiLimit = current.defaultDailyAiLimit,
                allowAiInTrial = current.allowAiInTrial,
                allowNeuralVoiceForUsers = current.allowNeuralVoiceForUsers,
                useLiteModelForUsers = current.useLiteModelForUsers
            )
            if (res.isSuccess) {
                showBanner("Global trial & access settings saved.")
            } else {
                showBanner("Could not save access settings.")
            }
        }
    }

    fun adminUpdateAiQuotaPolicy(
        defaultDailyAiLimit: Int,
        allowAiInTrial: Boolean,
        allowNeuralVoiceForUsers: Boolean,
        useLiteModelForUsers: Boolean
    ) {
        if (!isOwnerAdmin) return
        val current = (accessConfigState.value as? SyncState.Ready)?.data ?: AccessControlConfig()
        viewModelScope.launch {
            val res = repository.adminUpdateAccessControlConfig(
                allowNewTrials = current.allowNewTrials,
                defaultTrialDays = current.defaultTrialDays,
                ownerContactNote = current.ownerContactNote,
                latestVersionCode = current.latestVersionCode,
                latestVersionName = current.latestVersionName,
                updateDownloadUrl = current.updateDownloadUrl,
                updateNotes = current.updateNotes,
                forceUpdate = current.forceUpdate,
                defaultDailyAiLimit = defaultDailyAiLimit,
                allowAiInTrial = allowAiInTrial,
                allowNeuralVoiceForUsers = allowNeuralVoiceForUsers,
                useLiteModelForUsers = useLiteModelForUsers
            )
            if (res.isSuccess) {
                showBanner("AI quota & credit-saver policy updated across all devices.")
            } else {
                showBanner("Could not save AI quota policy.")
            }
        }
    }

    fun adminUpdateUserAiControls(
        sub: UserSubscription,
        aiEnabled: Boolean,
        neuralVoiceEnabled: Boolean,
        dailyAiLimitOverride: Int
    ) {
        if (!isOwnerAdmin) return
        if (sub.email.equals(OWNER_ADMIN_EMAIL, ignoreCase = true)) return
        viewModelScope.launch {
            val res = repository.adminUpdateUserAiControls(
                targetUserId = sub.userId,
                aiEnabled = aiEnabled,
                neuralVoiceEnabled = neuralVoiceEnabled,
                dailyAiLimitOverride = dailyAiLimitOverride
            )
            if (res.isSuccess) {
                val label = sub.displayName.ifBlank { sub.email }
                showBanner("Updated AI settings for $label.")
            } else {
                showBanner("Could not update user AI controls.")
            }
        }
    }

    fun adminPublishUpdateAlert(
        latestVersionCode: Int,
        latestVersionName: String,
        updateDownloadUrl: String,
        updateNotes: String,
        forceUpdate: Boolean
    ) {
        if (!isOwnerAdmin) return
        val cleanUrl = updateDownloadUrl.trim()
        if (cleanUrl.isNotEmpty() && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            showBanner("Update download link must start with https://")
            return
        }
        val current = (accessConfigState.value as? SyncState.Ready)?.data ?: AccessControlConfig()
        viewModelScope.launch {
            val res = repository.adminUpdateAccessControlConfig(
                allowNewTrials = current.allowNewTrials,
                defaultTrialDays = current.defaultTrialDays,
                ownerContactNote = current.ownerContactNote,
                latestVersionCode = latestVersionCode,
                latestVersionName = latestVersionName,
                updateDownloadUrl = cleanUrl,
                updateNotes = updateNotes,
                forceUpdate = forceUpdate,
                defaultDailyAiLimit = current.defaultDailyAiLimit,
                allowAiInTrial = current.allowAiInTrial,
                allowNeuralVoiceForUsers = current.allowNeuralVoiceForUsers,
                useLiteModelForUsers = current.useLiteModelForUsers
            )
            if (res.isSuccess) {
                showBanner("Update alert v$latestVersionName published to all devices.")
            } else {
                showBanner("Could not publish update alert.")
            }
        }
    }

    fun showBanner(message: String) {
        _bannerMessage.value = message
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun clearAiError() {
        _aiError.value = null
    }

    companion object {
        fun formatRemainingDuration(remainingMs: Long?): String {
            if (remainingMs == null) return "Lifetime"
            if (remainingMs <= 0L) return "Expired"
            val totalMinutes = (remainingMs + 59_999L) / 60_000L
            val days = totalMinutes / (24 * 60)
            val hours = (totalMinutes % (24 * 60)) / 60
            val mins = totalMinutes % 60
            return when {
                days > 0 -> "${days}d ${hours}h left"
                hours > 0 -> "${hours}h ${mins}m left"
                else -> "${mins.coerceAtLeast(1)}m left"
            }
        }
    }
}
