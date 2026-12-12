package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.AccessControlConfig
import com.example.data.OWNER_ADMIN_EMAIL
import com.example.data.SubscriptionStatus
import com.example.data.UserSubscription
import com.example.ui.theme.LocalVelaColors
import com.example.viewmodel.SyncState
import com.example.viewmodel.VelaViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AdminUserFilter(val label: String) {
    ALL("All"),
    REQUESTS("Requests"),
    ACTIVE("Active"),
    TRIAL("Trial"),
    LOCKED("Locked")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OwnerAdminScreen(
    viewModel: VelaViewModel,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val velaColors = LocalVelaColors.current
    val allSubsSync by viewModel.allSubscriptionsState.collectAsStateWithLifecycle()
    val configSync by viewModel.accessConfigState.collectAsStateWithLifecycle()

    val config = (configSync as? SyncState.Ready)?.data ?: AccessControlConfig()
    val allUsers = (allSubsSync as? SyncState.Ready)?.data ?: emptyList()

    var allowNewTrials by remember { mutableStateOf(config.allowNewTrials) }
    var trialDays by remember { mutableIntStateOf(config.defaultTrialDays) }
    var contactNote by remember { mutableStateOf(config.ownerContactNote) }
    var latestVersionCodeText by remember { mutableStateOf(config.latestVersionCode.toString()) }
    var latestVersionName by remember { mutableStateOf(config.latestVersionName) }
    var updateDownloadUrl by remember { mutableStateOf(config.updateDownloadUrl) }
    var updateNotes by remember { mutableStateOf(config.updateNotes) }
    var forceUpdate by remember { mutableStateOf(config.forceUpdate) }
    var defaultDailyAiLimit by remember { mutableIntStateOf(config.defaultDailyAiLimit) }
    var allowAiInTrial by remember { mutableStateOf(config.allowAiInTrial) }
    var allowNeuralVoiceForUsers by remember { mutableStateOf(config.allowNeuralVoiceForUsers) }
    var useLiteModelForUsers by remember { mutableStateOf(config.useLiteModelForUsers) }
    var initializedConfig by remember { mutableStateOf(false) }

    LaunchedEffect(config) {
        if (!initializedConfig || configSync is SyncState.Ready) {
            allowNewTrials = config.allowNewTrials
            trialDays = config.defaultTrialDays
            contactNote = config.ownerContactNote
            latestVersionCodeText = config.latestVersionCode.toString()
            latestVersionName = config.latestVersionName
            updateDownloadUrl = config.updateDownloadUrl
            updateNotes = config.updateNotes
            forceUpdate = config.forceUpdate
            defaultDailyAiLimit = config.defaultDailyAiLimit
            allowAiInTrial = config.allowAiInTrial
            allowNeuralVoiceForUsers = config.allowNeuralVoiceForUsers
            useLiteModelForUsers = config.useLiteModelForUsers
            initializedConfig = true
        }
    }

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(AdminUserFilter.ALL) }
    var revokeTarget by remember { mutableStateOf<UserSubscription?>(null) }

    val nowMs = System.currentTimeMillis()
    val pendingCount = allUsers.count { it.renewalRequested }
    val activeCount = allUsers.count { isUserCurrentlyAllowed(it, config, nowMs) }

    val filteredUsers = remember(allUsers, searchQuery, selectedFilter, config, nowMs) {
        val q = searchQuery.trim().lowercase()
        allUsers.filter { sub ->
            val matchesSearch = q.isEmpty() ||
                sub.email.lowercase().contains(q) ||
                sub.displayName.lowercase().contains(q)
            if (!matchesSearch) return@filter false

            val status = SubscriptionStatus.fromRaw(sub.status)
            val allowedNow = isUserCurrentlyAllowed(sub, config, nowMs)
            when (selectedFilter) {
                AdminUserFilter.ALL -> true
                AdminUserFilter.REQUESTS -> sub.renewalRequested
                AdminUserFilter.ACTIVE -> status == SubscriptionStatus.LIFETIME || (status == SubscriptionStatus.ACTIVE && allowedNow)
                AdminUserFilter.TRIAL -> status == SubscriptionStatus.TRIAL && allowedNow
                AdminUserFilter.LOCKED -> !allowedNow
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("admin_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Settings"
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Owner Access Panel",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Real-time user approvals, expiry dates & free trials",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Filled.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        // Live Summary Counters
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SummaryStatChip(
                    label = "Users",
                    value = allUsers.size.toString(),
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                SummaryStatChip(
                    label = "Active",
                    value = activeCount.toString(),
                    accent = velaColors.safeAccent,
                    modifier = Modifier.weight(1f)
                )
                SummaryStatChip(
                    label = "Requests",
                    value = pendingCount.toString(),
                    accent = if (pendingCount > 0) velaColors.strictAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Global Free Trial & Lock Screen Settings Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Global Free Trial Policy",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Free Trial for New Users",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (allowNewTrials) "New accounts get $trialDays days before lock."
                                else "New accounts are locked immediately until approved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = allowNewTrials,
                            onCheckedChange = { allowNewTrials = it },
                            modifier = Modifier.testTag("admin_allow_trials_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Trial Duration",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0, 1, 3, 7, 14, 30).forEach { days ->
                            FilterChip(
                                selected = trialDays == days,
                                onClick = {
                                    trialDays = days
                                    if (days > 0) allowNewTrials = true
                                },
                                label = { Text(if (days == 0) "No Trial" else "${days}d") },
                                modifier = Modifier.testTag("trial_days_${days}_chip")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = contactNote,
                        onValueChange = { contactNote = it.take(200) },
                        label = { Text("Message on Lock Screen") },
                        maxLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_contact_note_input")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            viewModel.adminUpdateTrialSettings(
                                allowNewTrials = allowNewTrials && trialDays > 0,
                                defaultTrialDays = trialDays,
                                ownerContactNote = contactNote
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_save_config_btn")
                    ) {
                        Text("Save Trial & Lock Settings")
                    }
                }
            }
        }

        // AI Quota & Credit Saver Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "AI Quota & Credit Saver",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Your Owner account stays unlimited with full Cloud Neural Voice. These limits apply to other users.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Daily AI Messages Per User",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0, 5, 10, 20, 50).forEach { limit ->
                            FilterChip(
                                selected = defaultDailyAiLimit == limit,
                                onClick = { defaultDailyAiLimit = limit },
                                label = { Text(if (limit == 0) "Off (0)" else "$limit/day") },
                                modifier = Modifier.testTag("ai_limit_${limit}_chip")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Allow AI During Free Trial",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Off saves credits; trial users still get timer, blocker & schedules.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = allowAiInTrial,
                            onCheckedChange = { allowAiInTrial = it },
                            modifier = Modifier.testTag("admin_allow_ai_trial_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Cloud Neural Voice for Users",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Off uses free on-device Android voice (cuts AI usage by 50%+).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = allowNeuralVoiceForUsers,
                            onCheckedChange = { allowNeuralVoiceForUsers = it },
                            modifier = Modifier.testTag("admin_allow_neural_voice_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Lighter AI Model for Users",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Routes non-owner users to the fast, lower-cost AI model.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = useLiteModelForUsers,
                            onCheckedChange = { useLiteModelForUsers = it },
                            modifier = Modifier.testTag("admin_use_lite_model_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            viewModel.adminUpdateAiQuotaPolicy(
                                defaultDailyAiLimit = defaultDailyAiLimit,
                                allowAiInTrial = allowAiInTrial,
                                allowNeuralVoiceForUsers = allowNeuralVoiceForUsers,
                                useLiteModelForUsers = useLiteModelForUsers
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_save_ai_quota_btn")
                    ) {
                        Text("Save AI Quota Policy")
                    }
                }
            }
        }

        // App Update Broadcast Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.SystemUpdate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "App Update Broadcast",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "When you publish a newer build, bump the Version Code here to notify all other phones immediately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = latestVersionCodeText,
                            onValueChange = { raw -> latestVersionCodeText = raw.filter { it.isDigit() }.take(6) },
                            label = { Text("Version Code") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_update_version_code_input")
                        )
                        OutlinedTextField(
                            value = latestVersionName,
                            onValueChange = { latestVersionName = it.take(30) },
                            label = { Text("Version Name") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_update_version_name_input")
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = updateDownloadUrl,
                        onValueChange = { updateDownloadUrl = it.take(500) },
                        label = { Text("APK / Download Link (https://...)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_update_url_input")
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = updateNotes,
                        onValueChange = { updateNotes = it.take(300) },
                        label = { Text("What's New Notes") },
                        maxLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_update_notes_input")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Force Update",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Require users on older builds to update before continuing.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = forceUpdate,
                            onCheckedChange = { forceUpdate = it },
                            modifier = Modifier.testTag("admin_force_update_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            val code = latestVersionCodeText.toIntOrNull()?.coerceIn(1, 100000)
                                ?: BuildConfig.VERSION_CODE
                            viewModel.adminPublishUpdateAlert(
                                latestVersionCode = code,
                                latestVersionName = latestVersionName.ifBlank { BuildConfig.VERSION_NAME },
                                updateDownloadUrl = updateDownloadUrl,
                                updateNotes = updateNotes,
                                forceUpdate = forceUpdate
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_publish_update_btn")
                    ) {
                        Text("Publish Update Alert")
                    }
                }
            }
        }

        // Search & Filter Controls
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    label = { Text("Search users by name or email") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_search_users_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AdminUserFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            label = {
                                val suffix = if (filter == AdminUserFilter.REQUESTS && pendingCount > 0) {
                                    " ($pendingCount)"
                                } else ""
                                Text("${filter.label}$suffix")
                            },
                            modifier = Modifier.testTag("admin_filter_${filter.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // User Subscription List
        when (allSubsSync) {
            SyncState.Loading -> {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            is SyncState.Error -> {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = velaColors.strictContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = (allSubsSync as SyncState.Error).message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }
            is SyncState.Ready -> {
                if (filteredUsers.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No users match this filter yet. Anyone who signs into Vela Focus appears here automatically.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(filteredUsers, key = { it.userId.ifBlank { it.id } }) { sub ->
                        AdminUserSubscriptionCard(
                            sub = sub,
                            config = config,
                            nowMs = nowMs,
                            onGrant7Days = { viewModel.adminGrantDays(sub, 7, "7-Day Pass") },
                            onGrant30Days = { viewModel.adminGrantDays(sub, 30, "30-Day Pass") },
                            onGrant1Year = { viewModel.adminGrantDays(sub, 365, "1-Year Pass") },
                            onGrantLifetime = { viewModel.adminGrantLifetime(sub) },
                            onRequestRevoke = { revokeTarget = sub },
                            onToggleAiEnabled = { nextAi ->
                                viewModel.adminUpdateUserAiControls(
                                    sub = sub,
                                    aiEnabled = nextAi,
                                    neuralVoiceEnabled = sub.neuralVoiceEnabled,
                                    dailyAiLimitOverride = sub.dailyAiLimitOverride
                                )
                            },
                            onToggleNeuralVoice = { nextVoice ->
                                viewModel.adminUpdateUserAiControls(
                                    sub = sub,
                                    aiEnabled = sub.aiEnabled,
                                    neuralVoiceEnabled = nextVoice,
                                    dailyAiLimitOverride = sub.dailyAiLimitOverride
                                )
                            },
                            onCycleDailyLimit = { nextLimit ->
                                viewModel.adminUpdateUserAiControls(
                                    sub = sub,
                                    aiEnabled = sub.aiEnabled,
                                    neuralVoiceEnabled = sub.neuralVoiceEnabled,
                                    dailyAiLimitOverride = nextLimit
                                )
                            }
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    val targetToRevoke = revokeTarget
    if (targetToRevoke != null) {
        RevokeUserDialog(
            sub = targetToRevoke,
            onDismiss = { revokeTarget = null },
            onConfirmRevoke = { reason ->
                viewModel.adminRevokeUser(targetToRevoke, reason)
                revokeTarget = null
            }
        )
    }
}

@Composable
private fun SummaryStatChip(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminUserSubscriptionCard(
    sub: UserSubscription,
    config: AccessControlConfig,
    nowMs: Long,
    onGrant7Days: () -> Unit,
    onGrant30Days: () -> Unit,
    onGrant1Year: () -> Unit,
    onGrantLifetime: () -> Unit,
    onRequestRevoke: () -> Unit,
    onToggleAiEnabled: (Boolean) -> Unit,
    onToggleNeuralVoice: (Boolean) -> Unit,
    onCycleDailyLimit: (Int) -> Unit
) {
    val velaColors = LocalVelaColors.current
    val isSelfOwner = sub.email.equals(OWNER_ADMIN_EMAIL, ignoreCase = true)
    val status = SubscriptionStatus.fromRaw(sub.status)
    val allowedNow = isUserCurrentlyAllowed(sub, config, nowMs)

    val statusSummary = when {
        isSelfOwner -> "Owner Admin • Unlimited"
        status == SubscriptionStatus.LIFETIME -> "Lifetime Pass"
        status == SubscriptionStatus.REVOKED -> "Revoked"
        status == SubscriptionStatus.ACTIVE -> {
            val remaining = sub.expiresAtEpochMs - nowMs
            if (remaining > 0L) {
                "${sub.planLabel} • ${VelaViewModel.formatRemainingDuration(remaining)}"
            } else {
                "Expired Pass"
            }
        }
        else -> {
            val trialStartMs = sub.trialStartedAt?.toDate()?.time ?: nowMs
            val trialEndMs = trialStartMs + config.defaultTrialDays * 86_400_000L
            val remaining = trialEndMs - nowMs
            if (config.allowNewTrials && config.defaultTrialDays > 0 && remaining > 0L) {
                "Free Trial • ${VelaViewModel.formatRemainingDuration(remaining)}"
            } else {
                "Trial Ended"
            }
        }
    }

    val badgeColor = when {
        isSelfOwner || status == SubscriptionStatus.LIFETIME -> velaColors.safeAccent
        allowedNow -> MaterialTheme.colorScheme.primary
        else -> velaColors.strictAccent
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (sub.renewalRequested) 1.5.dp else 1.dp,
            color = if (sub.renewalRequested) velaColors.strictAccent else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sub.displayName.ifBlank { "Vela Focus User" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = sub.email.ifBlank { sub.userId },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = badgeColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = statusSummary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            if (status == SubscriptionStatus.ACTIVE && sub.expiresAtEpochMs > 0L) {
                Spacer(modifier = Modifier.height(4.dp))
                val dateStr = remember(sub.expiresAtEpochMs) {
                    SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.US).format(Date(sub.expiresAtEpochMs))
                }
                Text(
                    text = "Expires: $dateStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (sub.renewalRequested) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = velaColors.strictContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            tint = velaColors.strictAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (sub.requestNote.isNotBlank()) {
                                "Renewal requested: \"${sub.requestNote}\""
                            } else {
                                "User requested access approval / renewal."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (isSelfOwner) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = velaColors.safeAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Owner Account (Always Unlocked)",
                        style = MaterialTheme.typography.labelMedium,
                        color = velaColors.safeAccent
                    )
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onGrant7Days,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("+7d") }

                    Button(
                        onClick = onGrant30Days,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("+30d") }

                    OutlinedButton(
                        onClick = onGrant1Year,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("+1yr") }

                    OutlinedButton(
                        onClick = onGrantLifetime,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Lifetime") }

                    if (status != SubscriptionStatus.REVOKED) {
                        OutlinedButton(
                            onClick = onRequestRevoke,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = velaColors.strictAccent),
                            border = BorderStroke(1.dp, velaColors.strictAccent.copy(alpha = 0.65f))
                        ) {
                            Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Revoke")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Per-User AI Access, Cloud Voice, and Daily Limit Override Chips
                val limitOptions = listOf(-1, 5, 15, 30, 0)
                val nextLimit = limitOptions[(limitOptions.indexOf(sub.dailyAiLimitOverride) + 1) % limitOptions.size]
                val limitLabel = when {
                    sub.dailyAiLimitOverride < 0 -> "Cap: Default (${config.defaultDailyAiLimit}/d)"
                    sub.dailyAiLimitOverride == 0 -> "Cap: 0/day"
                    else -> "Cap: ${sub.dailyAiLimitOverride}/day"
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = sub.aiEnabled,
                        onClick = { onToggleAiEnabled(!sub.aiEnabled) },
                        leadingIcon = {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(if (sub.aiEnabled) "AI: On" else "AI: Off") }
                    )
                    FilterChip(
                        selected = sub.neuralVoiceEnabled,
                        onClick = { onToggleNeuralVoice(!sub.neuralVoiceEnabled) },
                        leadingIcon = {
                            Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text(if (sub.neuralVoiceEnabled) "Cloud Voice" else "Device Voice") }
                    )
                    FilterChip(
                        selected = sub.dailyAiLimitOverride >= 0,
                        onClick = { onCycleDailyLimit(nextLimit) },
                        label = { Text(limitLabel) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RevokeUserDialog(
    sub: UserSubscription,
    onDismiss: () -> Unit,
    onConfirmRevoke: (String) -> Unit
) {
    var reason by remember { mutableStateOf("Subscription paused or unauthorized device.") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Revoke Access Immediately?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${sub.displayName.ifBlank { sub.email }} will be locked out in real time across their device.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it.take(200) },
                    label = { Text("Reason shown on lock screen") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmRevoke(reason) },
                colors = ButtonDefaults.buttonColors(containerColor = LocalVelaColors.current.strictAccent)
            ) {
                Text("Revoke Now")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private fun isUserCurrentlyAllowed(
    sub: UserSubscription,
    config: AccessControlConfig,
    nowMs: Long
): Boolean {
    if (sub.email.equals(OWNER_ADMIN_EMAIL, ignoreCase = true)) return true
    return when (SubscriptionStatus.fromRaw(sub.status)) {
        SubscriptionStatus.LIFETIME -> true
        SubscriptionStatus.REVOKED -> false
        SubscriptionStatus.ACTIVE -> sub.expiresAtEpochMs > nowMs
        SubscriptionStatus.TRIAL -> {
            if (!config.allowNewTrials || config.defaultTrialDays <= 0) return false
            val startMs = sub.trialStartedAt?.toDate()?.time ?: nowMs
            (startMs + config.defaultTrialDays * 86_400_000L) > nowMs
        }
    }
}
