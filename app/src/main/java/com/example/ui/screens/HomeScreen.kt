package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.LockScreenFocusActivity
import com.example.data.FocusMode
import com.example.data.FocusTask
import com.example.data.TaskCategory
import com.example.system.FocusTimerService
import com.example.ui.components.AlwaysOpenEmergencyDock
import com.example.ui.components.ClockTimePickerDialog
import com.example.ui.components.FocusCountdownRing
import com.example.ui.components.StrictModeCard
import com.example.ui.theme.LocalVelaColors
import com.example.viewmodel.AccessDecision
import com.example.viewmodel.SyncState
import com.example.viewmodel.VelaViewModel
import java.util.Calendar

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    viewModel: VelaViewModel,
    onOpenPermissionsSetup: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val velaColors = LocalVelaColors.current
    val activeFocus by viewModel.activeFocusState.collectAsStateWithLifecycle()
    val profileSync by viewModel.profileState.collectAsStateWithLifecycle()
    val tasksSync by viewModel.tasksState.collectAsStateWithLifecycle()
    val selectedMode by viewModel.selectedMode.collectAsStateWithLifecycle()
    val selectedMinutes by viewModel.selectedMinutes.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val blockedPackages by viewModel.blockedPackages.collectAsStateWithLifecycle()
    val accessDecision by viewModel.accessDecision.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val profile = (profileSync as? SyncState.Ready)?.data
    val strictPreference = profile?.strictModeEnabled ?: false
    val blockedCount = blockedPackages.size
    val activeTasks = ((tasksSync as? SyncState.Ready)?.data ?: emptyList()).filter { !it.archived }

    var showCustomMinutesDialog by remember { mutableStateOf(false) }
    var showUntilClockDialog by remember { mutableStateOf(false) }
    var showAddTaskDialog by remember { mutableStateOf(false) }

    val activeMode = if (activeFocus.active) activeFocus.mode else selectedMode
    val accent = if (activeMode == FocusMode.STUDY) velaColors.studyAccent else velaColors.workAccent
    val displayTime = if (activeFocus.active) {
        FocusTimerService.formatHms(activeFocus.remainingSeconds)
    } else {
        FocusTimerService.formatHms(selectedMinutes * 60L)
    }
    val ringSubtitle = when {
        activeFocus.active && activeFocus.strictEnforced -> "${activeFocus.label} • Strict Locked"
        activeFocus.active -> "${activeFocus.label} • Blocking $blockedCount apps"
        else -> "Ready • ${selectedMode.label}"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Vela Focus",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = if (activeFocus.active) "Stay steady. Distractions paused." else "Pick a timer and lock in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!permissions.canBlockApps) {
                    Surface(
                        color = velaColors.strictContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onOpenPermissionsSetup)
                            .testTag("setup_blocker_chip")
                    ) {
                        Text(
                            text = "Fix Blocker",
                            style = MaterialTheme.typography.labelMedium,
                            color = velaColors.strictAccent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // Subtle Trial / Pass Expiring Soon Notice (< 24h left for non-owner)
        val allowedInfo = accessDecision as? AccessDecision.Allowed
        if (allowedInfo != null && !allowedInfo.isOwner && allowedInfo.remainingMs != null && allowedInfo.remainingMs <= 24 * 3_600_000L) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("subscription_expiring_banner"),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "${allowedInfo.planLabel}: ${VelaViewModel.formatRemainingDuration(allowedInfo.remainingMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Actionable Blocker Readiness Warning Card when OS permissions are missing or no apps selected
        if (!permissions.canBlockApps) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("blocker_warning_card"),
                    shape = RoundedCornerShape(20.dp),
                    color = velaColors.strictContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, velaColors.strictAccent.copy(alpha = 0.7f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = "App Blocker Needs Setup",
                            tint = velaColors.strictAccent,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "App Blocker Is Off",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Turn on Display Over Apps + Usage Access or Accessibility so blocked apps cannot open.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onOpenPermissionsSetup,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = velaColors.strictAccent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("home_enable_blocker_btn")
                        ) {
                            Text("Enable", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // Study Time vs Work Time selector
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ModePillCard(
                    title = "Study Time",
                    selected = activeMode == FocusMode.STUDY,
                    accent = velaColors.studyAccent,
                    icon = Icons.Filled.MenuBook,
                    tag = "mode_study_btn",
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.setFocusMode(FocusMode.STUDY) }
                )
                ModePillCard(
                    title = "Work Time",
                    selected = activeMode == FocusMode.WORK,
                    accent = velaColors.workAccent,
                    icon = Icons.Filled.Work,
                    tag = "mode_work_btn",
                    modifier = Modifier.weight(1f),
                    onClick = { viewModel.setFocusMode(FocusMode.WORK) }
                )
            }
        }

        // Hero Live Ticking Countdown Ring
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (activeFocus.active) accent.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    FocusCountdownRing(
                        timeText = displayTime,
                        subtitle = ringSubtitle,
                        progress = if (activeFocus.active) activeFocus.progress else 0f,
                        active = activeFocus.active,
                        accentColor = accent,
                        ringSize = 236.dp
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Presets + Custom Minutes + Until Clock Time (shown when not active)
                    AnimatedVisibility(visible = !activeFocus.active) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                listOf(25, 45, 60, 90).forEach { mins ->
                                    FilterChip(
                                        selected = selectedMinutes == mins,
                                        onClick = { viewModel.setSelectedMinutes(mins) },
                                        label = { Text("${mins}m") },
                                        modifier = Modifier.testTag("preset_${mins}m"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = accent.copy(alpha = 0.2f),
                                            selectedLabelColor = accent
                                        )
                                    )
                                }
                                FilterChip(
                                    selected = selectedMinutes !in listOf(25, 45, 60, 90),
                                    onClick = { showCustomMinutesDialog = true },
                                    label = { Text("Custom") },
                                    modifier = Modifier.testTag("custom_minutes_chip")
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { showUntilClockDialog = true },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.Schedule,
                                            contentDescription = "Until Clock Time",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = { Text("Until Time") },
                                    modifier = Modifier.testTag("until_clock_time_chip")
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }

                    // Primary Start / Lock Screen Focus View & Stop buttons
                    if (!activeFocus.active) {
                        Button(
                            onClick = { viewModel.startFocusForMinutes() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("start_focus_button"),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accent)
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Start ${selectedMode.label} (${selectedMinutes}m)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    context.startActivity(
                                        Intent(context, LockScreenFocusActivity::class.java)
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .testTag("open_lock_focus_view_btn"),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accent)
                            ) {
                                Icon(
                                    Icons.Filled.ScreenLockPortrait,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Lock View")
                            }

                            if (!activeFocus.strictEnforced) {
                                OutlinedButton(
                                    onClick = { viewModel.stopActiveSession() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                        .testTag("stop_focus_button"),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("End Early")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Strict Mode Toggle with Plain English Explanation
        item {
            StrictModeCard(
                enabled = strictPreference,
                lockedActive = activeFocus.active && activeFocus.strictEnforced,
                onToggle = { viewModel.toggleStrictMode(it) }
            )
        }

        // Always-Open Emergency Bar
        item {
            AlwaysOpenEmergencyDock(context = context)
        }

        // Quick Tasks Strip
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Focus Tasks",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                TextButton(
                    onClick = { showAddTaskDialog = true },
                    modifier = Modifier.testTag("add_task_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Task")
                }
            }
        }

        if (activeTasks.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Text(
                        text = "No tasks yet. Add one here or ask Vela AI by voice.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(activeTasks.take(6), key = { it.id }) { task ->
                TaskRowCard(
                    task = task,
                    onToggle = { viewModel.toggleTaskCompleted(task) },
                    onArchive = { viewModel.archiveTask(task, true) }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    if (showCustomMinutesDialog) {
        CustomMinutesDialog(
            initialMinutes = selectedMinutes,
            onDismiss = { showCustomMinutesDialog = false },
            onConfirm = { mins ->
                viewModel.setSelectedMinutes(mins)
                showCustomMinutesDialog = false
            }
        )
    }

    if (showUntilClockDialog) {
        val now = Calendar.getInstance()
        ClockTimePickerDialog(
            title = "Focus Until Clock Time",
            initialHour = (now.get(Calendar.HOUR_OF_DAY) + 1) % 24,
            initialMinute = now.get(Calendar.MINUTE),
            onDismiss = { showUntilClockDialog = false },
            onConfirm = { hour, minute ->
                showUntilClockDialog = false
                viewModel.startFocusUntilClockTime(hour, minute)
            }
        )
    }

    if (showAddTaskDialog) {
        AddTaskDialog(
            onDismiss = { showAddTaskDialog = false },
            onAdd = { title, cat ->
                viewModel.addTask(title, cat)
                showAddTaskDialog = false
            }
        )
    }
}

@Composable
private fun ModePillCard(
    title: String,
    selected: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) accent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun TaskRowCard(
    task: FocusTask,
    onToggle: () -> Unit,
    onArchive: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (task.completed) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = if (task.completed) "Completed" else "Open",
                tint = if (task.completed) LocalVelaColors.current.safeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None
                )
                Text(
                    text = TaskCategory.fromRaw(task.category).label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onArchive) {
                Icon(
                    imageVector = Icons.Filled.Archive,
                    contentDescription = "Archive task",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun CustomMinutesDialog(
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var input by remember { mutableStateOf(initialMinutes.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Focus Minutes") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { value -> input = value.filter { it.isDigit() }.take(3) },
                label = { Text("Minutes (1 to 720)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_minutes_input")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = input.toIntOrNull()?.coerceIn(1, 720) ?: 25
                    onConfirm(parsed)
                },
                modifier = Modifier.testTag("confirm_custom_minutes_btn")
            ) {
                Text("Set")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddTaskDialog(
    onDismiss: () -> Unit,
    onAdd: (String, TaskCategory) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(TaskCategory.STUDY) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Focus Task") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(160) },
                    label = { Text("What do you want to finish?") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_task_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TaskCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(title, category) },
                enabled = title.trim().isNotEmpty(),
                modifier = Modifier.testTag("save_task_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
