package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CardMembership
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.VelaVoiceEngine
import com.example.data.ThemeMode
import com.example.data.VoiceGender
import com.example.ui.components.StrictModeCard
import com.example.ui.theme.LocalVelaColors
import com.example.viewmodel.AccessDecision
import com.example.viewmodel.SyncState
import com.example.viewmodel.VelaViewModel

@Composable
fun SettingsScreen(
    viewModel: VelaViewModel,
    voiceEngine: VelaVoiceEngine,
    onOpenPermissionsSetup: () -> Unit,
    onOpenOwnerAdmin: () -> Unit,
    onSignOut: () -> Unit
) {
    val velaColors = LocalVelaColors.current
    val profileSync by viewModel.profileState.collectAsStateWithLifecycle()
    val tasksSync by viewModel.tasksState.collectAsStateWithLifecycle()
    val schedulesSync by viewModel.schedulesState.collectAsStateWithLifecycle()
    val memoriesSync by viewModel.memoriesState.collectAsStateWithLifecycle()
    val activeFocus by viewModel.activeFocusState.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val accessDecision by viewModel.accessDecision.collectAsStateWithLifecycle()
    val aiQuota by viewModel.aiQuotaStatus.collectAsStateWithLifecycle()
    val allSubsSync by viewModel.allSubscriptionsState.collectAsStateWithLifecycle()
    val isSpeaking by voiceEngine.speaking.collectAsStateWithLifecycle()

    val profile = (profileSync as? SyncState.Ready)?.data
    val themeMode = ThemeMode.fromRaw(profile?.themeMode)
    val voiceGender = VoiceGender.fromRaw(profile?.voiceGender)
    val strictEnabled = profile?.strictModeEnabled ?: false
    val strictLocked = activeFocus.active && activeFocus.strictEnforced

    val archivedTasks = ((tasksSync as? SyncState.Ready)?.data ?: emptyList()).filter { it.archived }
    val archivedSchedules = ((schedulesSync as? SyncState.Ready)?.data ?: emptyList()).filter { it.archived }
    val archivedMemories = ((memoriesSync as? SyncState.Ready)?.data ?: emptyList()).filter { it.archived }
    val totalArchived = archivedTasks.size + archivedSchedules.size + archivedMemories.size

    var showArchiveVault by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Simple controls for theme, voice, safety, and cloud sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Owner Access Panel (Owner Only) or User Subscription Status Card
        if (viewModel.isOwnerAdmin) {
            item {
                val allUsers = (allSubsSync as? SyncState.Ready)?.data ?: emptyList()
                val pendingRequests = allUsers.count { it.renewalRequested }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.5.dp,
                        if (pendingRequests > 0) velaColors.strictAccent else MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AdminPanelSettings,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Owner Access Panel",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (pendingRequests > 0) {
                                            "$pendingRequests renewal request${if (pendingRequests == 1) "" else "s"} waiting • ${allUsers.size} total users"
                                        } else {
                                            "Approve users, set expiry dates, revoke access, or adjust free trials"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (pendingRequests > 0) velaColors.strictAccent else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onOpenOwnerAdmin,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_owner_admin_btn")
                        ) {
                            Text(if (pendingRequests > 0) "Review Requests & Manage Users" else "Manage Users & Subscriptions")
                        }
                    }
                }
            }
        } else if (accessDecision is AccessDecision.Allowed) {
            item {
                val allowed = accessDecision as AccessDecision.Allowed
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CardMembership,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = allowed.planLabel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Status: ${VelaViewModel.formatRemainingDuration(allowed.remainingMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Cloud Sync & Account Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, velaColors.safeAccent.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CloudDone, contentDescription = null, tint = velaColors.safeAccent)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Google Cloud Sync Active", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = viewModel.userEmail.ifBlank { "Private account synced" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onSignOut,
                        enabled = !strictLocked,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sign_out_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (strictLocked) "Sign Out Locked (Strict Mode)" else "Sign Out")
                    }
                }
            }
        }

        // Theme Selector (System / Dark / Light)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Theme", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = themeMode == mode,
                                onClick = { viewModel.updateThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size),
                                modifier = Modifier.testTag("theme_${mode.name.lowercase()}")
                            ) {
                                Text(mode.label)
                            }
                        }
                    }
                }
            }
        }

        // Voice Companion (Male / Female Natural Voice)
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
                            Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("AI Companion Voice", style = MaterialTheme.typography.titleMedium)
                        }
                        TextButton(
                            onClick = {
                                if (isSpeaking) {
                                    voiceEngine.stopSpeaking()
                                } else {
                                    val sample = if (voiceGender == VoiceGender.FEMALE) {
                                        "Hey there! I'm Vela. Whenever you're ready to study or tackle work, I'm right here with you."
                                    } else {
                                        "Hey! Good to see you. Let's get into a smooth focus session together whenever you're ready."
                                    }
                                    voiceEngine.speak(sample, voiceGender, allowCloudNeural = aiQuota.useCloudNeuralVoice)
                                }
                            },
                            modifier = Modifier.testTag("test_voice_button")
                        ) {
                            Text(if (isSpeaking) "Stop" else "Test Voice")
                        }
                    }
                    Text(
                        text = buildString {
                            append(if (aiQuota.useCloudNeuralVoice) "Cloud Neural Voice" else "On-Device Voice")
                            append(" • ")
                            append(
                                if (voiceGender == VoiceGender.FEMALE) {
                                    "Warm & encouraging female companion"
                                } else {
                                    "Friendly & calm male companion"
                                }
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        VoiceGender.entries.forEachIndexed { idx, g ->
                            SegmentedButton(
                                selected = voiceGender == g,
                                onClick = {
                                    viewModel.updateVoiceGender(g)
                                    val greeting = if (g == VoiceGender.FEMALE) {
                                        "Hi! I'm using the warm female voice now. Ready to help you focus!"
                                    } else {
                                        "Hey! I'm using the friendly male voice now. Let's have a great session!"
                                    }
                                    voiceEngine.speak(greeting, g, allowCloudNeural = aiQuota.useCloudNeuralVoice)
                                },
                                shape = SegmentedButtonDefaults.itemShape(idx, VoiceGender.entries.size),
                                modifier = Modifier.testTag("voice_${g.name.lowercase()}")
                            ) {
                                Text("${g.label} Voice")
                            }
                        }
                    }
                }
            }
        }

        // Strict Mode Setting
        item {
            StrictModeCard(
                enabled = strictEnabled,
                lockedActive = strictLocked,
                onToggle = { viewModel.toggleStrictMode(it) }
            )
        }

        // Zero-Deletion Protection & Archive Vault
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = velaColors.safeAccent)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Zero-Deletion Protection", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Personal tasks, routine memories, schedules, and focus history are never permanently deleted. Archived items stay safely stored in your cloud account.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { showArchiveVault = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_archive_vault_btn"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Filled.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Archived Items ($totalArchived)")
                    }
                }
            }
        }

        // OS Blocking Permissions Shortcut
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("App Blocking Permissions", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (permissions.allBlockingReady) "All active" else "Needs quick setup",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (permissions.allBlockingReady) velaColors.safeAccent else MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    TextButton(onClick = onOpenPermissionsSetup) {
                        Text("Manage")
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (showArchiveVault) {
        AlertDialog(
            onDismissRequest = { showArchiveVault = false },
            title = { Text("Archived Vault (Restore Anytime)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (totalArchived == 0) {
                        Text(
                            text = "No archived items yet. Whenever you archive a task, schedule, or memory note, it appears here safely.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        archivedTasks.take(5).forEach { task ->
                            ArchiveRow(
                                label = "Task: ${task.title}",
                                onRestore = { viewModel.archiveTask(task, archived = false) }
                            )
                        }
                        archivedSchedules.take(5).forEach { sched ->
                            ArchiveRow(
                                label = "Schedule: ${sched.label}",
                                onRestore = { viewModel.archiveSchedule(sched, archived = false) }
                            )
                        }
                        archivedMemories.take(5).forEach { mem ->
                            ArchiveRow(
                                label = "Memory: ${mem.content}",
                                onRestore = { viewModel.archiveMemory(mem, archived = false) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showArchiveVault = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun ArchiveRow(
    label: String,
    onRestore: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onRestore) {
                Icon(Icons.Filled.Restore, contentDescription = "Restore item", modifier = Modifier.size(18.dp))
            }
        }
    }
}
