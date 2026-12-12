package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppCategory
import com.example.data.FocusMode
import com.example.data.FocusSchedule
import com.example.data.InstalledAppInfo
import com.example.system.PermissionsHelper
import com.example.ui.components.ClockTimePickerDialog
import com.example.ui.components.formatMinuteOfDay
import com.example.ui.theme.LocalVelaColors
import com.example.viewmodel.SyncState
import com.example.viewmodel.VelaViewModel

enum class AppsTimeSubTab(val label: String) {
    APPS("Blocked Apps"),
    SCHEDULES("Schedules"),
    SETUP("Setup")
}

@Composable
fun AppsAndTimeScreen(
    viewModel: VelaViewModel,
    initialSubTab: AppsTimeSubTab = AppsTimeSubTab.APPS
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var subTab by remember(initialSubTab) { mutableStateOf(initialSubTab) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String>("ALL") }
    var showCreateScheduleDialog by remember { mutableStateOf(false) }

    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val appsLoading by viewModel.appsLoading.collectAsStateWithLifecycle()
    val blockedPackages by viewModel.blockedPackages.collectAsStateWithLifecycle()
    val schedulesSync by viewModel.schedulesState.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val activeFocus by viewModel.activeFocusState.collectAsStateWithLifecycle()

    val schedules = ((schedulesSync as? SyncState.Ready)?.data ?: emptyList()).filter { !it.archived }
    val strictLocked = activeFocus.active && activeFocus.strictEnforced

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Apps & Time",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${blockedPackages.size} blocked • ${installedApps.size} installed on phone",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { viewModel.refreshInstalledApps() },
                modifier = Modifier.testTag("refresh_installed_apps_btn")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh installed apps")
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            AppsTimeSubTab.entries.forEachIndexed { idx, tab ->
                SegmentedButton(
                    selected = subTab == tab,
                    onClick = { subTab = tab },
                    shape = SegmentedButtonDefaults.itemShape(idx, AppsTimeSubTab.entries.size),
                    modifier = Modifier.testTag("subtab_${tab.name.lowercase()}")
                ) {
                    Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (subTab) {
            AppsTimeSubTab.APPS -> {
                if (!permissions.canBlockApps) {
                    val velaColors = LocalVelaColors.current
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { subTab = AppsTimeSubTab.SETUP }
                            .testTag("apps_permission_warning_banner"),
                        shape = RoundedCornerShape(14.dp),
                        color = velaColors.strictContainer.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, velaColors.strictAccent.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Shield,
                                contentDescription = null,
                                tint = velaColors.strictAccent,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Blocking permissions are off. Tap here to enable them in Setup.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search installed apps...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_apps_input")
                )

                Spacer(modifier = Modifier.height(8.dp))

                val filters = listOf(
                    "ALL" to "All",
                    "BLOCKED" to "Blocked",
                    "SOCIAL" to "Social",
                    "VIDEO" to "Video",
                    "GAMES" to "Games",
                    "ESSENTIAL" to "Always Open"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filters) { (key, label) ->
                        FilterChip(
                            selected = selectedCategory == key,
                            onClick = { selectedCategory = key },
                            label = { Text(label) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                val filteredApps = remember(installedApps, searchQuery, selectedCategory, blockedPackages) {
                    installedApps.filter { app ->
                        val matchesQuery = searchQuery.isBlank() ||
                            app.appName.contains(searchQuery, ignoreCase = true)
                        val matchesFilter = when (selectedCategory) {
                            "BLOCKED" -> app.packageName in blockedPackages
                            "SOCIAL" -> app.category == AppCategory.SOCIAL
                            "VIDEO" -> app.category == AppCategory.VIDEO
                            "GAMES" -> app.category == AppCategory.GAMES
                            "ESSENTIAL" -> !app.canBeBlocked
                            else -> true
                        }
                        matchesQuery && matchesFilter
                    }
                }

                if (appsLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(filteredApps, key = { it.packageName }) { app ->
                            InstalledAppRow(
                                app = app,
                                blocked = app.packageName in blockedPackages,
                                strictLocked = strictLocked,
                                onToggle = { checked -> viewModel.toggleAppBlocked(app, checked) }
                            )
                        }
                    }
                }
            }

            AppsTimeSubTab.SCHEDULES -> {
                Button(
                    onClick = { showCreateScheduleDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("add_schedule_button"),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Add Study / Work Schedule")
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (schedules.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Filled.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "No recurring schedules yet",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Create daily or weekly Study and Work hours. Distracting apps block automatically and unblock when time ends.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(schedules, key = { it.id }) { schedule ->
                            ScheduleItemCard(
                                schedule = schedule,
                                strictLocked = strictLocked,
                                onToggle = { viewModel.toggleSchedule(schedule, it) },
                                onArchive = { viewModel.archiveSchedule(schedule, true) }
                            )
                        }
                    }
                }
            }

            AppsTimeSubTab.SETUP -> {
                val velaColors = LocalVelaColors.current
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = if (permissions.canBlockApps) {
                                velaColors.safeContainer.copy(alpha = 0.55f)
                            } else {
                                velaColors.strictContainer.copy(alpha = 0.5f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (permissions.canBlockApps) velaColors.safeAccent.copy(alpha = 0.6f)
                                else velaColors.strictAccent.copy(alpha = 0.6f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (permissions.canBlockApps) Icons.Filled.CheckCircle else Icons.Filled.Shield,
                                    contentDescription = null,
                                    tint = if (permissions.canBlockApps) velaColors.safeAccent else velaColors.strictAccent
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = if (permissions.canBlockApps) {
                                            "App Blocker Is Active"
                                        } else {
                                            "Turn On Display Over Apps + Usage Access or Accessibility"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (permissions.canBlockApps) {
                                            "Vela Focus will cover and close blocked apps whenever a focus timer or schedule is running."
                                        } else {
                                            "Required so Android lets Vela Focus detect and cover distracting apps in real time."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    item {
                        PermissionGuideCard(
                            step = "1",
                            title = "Display Over Other Apps (Required)",
                            description = "Draws the instant Focus Shield over blocked apps so they cannot be used.",
                            granted = permissions.overlayGranted,
                            tag = "perm_overlay_btn",
                            onEnable = { PermissionsHelper.openOverlaySettings(context) }
                        )
                    }
                    item {
                        PermissionGuideCard(
                            step = "2",
                            title = "Usage Access (Required)",
                            description = "Detects opened apps in real time every half second during focus sessions.",
                            granted = permissions.usageStatsGranted,
                            tag = "perm_usage_btn",
                            onEnable = { PermissionsHelper.openUsageAccessSettings(context) }
                        )
                    }
                    item {
                        PermissionGuideCard(
                            step = "3",
                            title = "Accessibility Shield (Recommended)",
                            description = "Instantly sends blocked apps to Home and locks Strict Mode settings.",
                            granted = permissions.accessibilityGranted,
                            tag = "perm_accessibility_btn",
                            onEnable = { PermissionsHelper.openAccessibilitySettings(context) }
                        )
                    }
                    item {
                        PermissionGuideCard(
                            step = "4",
                            title = "Timer Notifications",
                            description = "Keeps your live HH:MM:SS countdown running reliably in the background.",
                            granted = permissions.notificationsGranted,
                            tag = "perm_notifications_btn",
                            onEnable = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        )
                    }
                    if (!permissions.accessibilityGranted) {
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Accessibility greyed out?",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = "Open App Info, tap the 3-dot menu at the top right, and tap 'Allow restricted settings'.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    OutlinedButton(
                                        onClick = { PermissionsHelper.openAppDetailsSettings(context) },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.testTag("open_app_info_btn")
                                    ) {
                                        Text("App Info")
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Button(
                            onClick = { viewModel.testBlockingOverlay() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("test_blocking_shield_btn"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Filled.Shield, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Test Blocking Shield Now")
                        }
                    }
                }
            }
        }
    }

    if (showCreateScheduleDialog) {
        CreateScheduleDialog(
            onDismiss = { showCreateScheduleDialog = false },
            onCreate = { label, mode, startMin, endMin, days, strict ->
                viewModel.createSchedule(label, mode, startMin, endMin, days, strict)
                showCreateScheduleDialog = false
            }
        )
    }
}

@Composable
private fun InstalledAppRow(
    app: InstalledAppInfo,
    blocked: Boolean,
    strictLocked: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val velaColors = LocalVelaColors.current
    val bitmap = remember(app.packageName) {
        runCatching { app.icon?.toBitmap(width = 84, height = 84)?.asImageBitmap() }.getOrNull()
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (!app.canBeBlocked) velaColors.safeAccent.copy(alpha = 0.4f)
            else if (blocked) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = app.appName,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Apps, contentDescription = app.appName)
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                if (!app.canBeBlocked) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            tint = velaColors.safeAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${app.protectionStatus.badgeText} — Cannot Block",
                            style = MaterialTheme.typography.labelSmall,
                            color = velaColors.safeAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Text(
                        text = if (blocked) "Blocked during focus • ${app.category.label}" else app.category.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (blocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!app.canBeBlocked) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = velaColors.safeContainer.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = "Open",
                        style = MaterialTheme.typography.labelSmall,
                        color = velaColors.safeAccent,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            } else {
                Switch(
                    checked = blocked,
                    onCheckedChange = onToggle,
                    enabled = !strictLocked
                )
            }
        }
    }
}

@Composable
private fun ScheduleItemCard(
    schedule: FocusSchedule,
    strictLocked: Boolean,
    onToggle: (Boolean) -> Unit,
    onArchive: () -> Unit
) {
    val velaColors = LocalVelaColors.current
    val mode = FocusMode.fromRaw(schedule.mode)
    val accent = if (mode == FocusMode.STUDY) velaColors.studyAccent else velaColors.workAccent
    val dayNames = mapOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 7 to "Sun")
    val daysSummary = schedule.daysOfWeek.sorted().mapNotNull { dayNames[it] }.joinToString(", ")

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = if (schedule.enabled) 0.5f else 0.2f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = schedule.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (schedule.strictLocked) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = "Strict Schedule",
                            tint = velaColors.strictAccent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${formatMinuteOfDay(schedule.startMinuteOfDay)} – ${formatMinuteOfDay(schedule.endMinuteOfDay)} • ${mode.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = accent,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = daysSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = schedule.enabled,
                onCheckedChange = onToggle,
                enabled = !strictLocked
            )
            IconButton(onClick = onArchive, enabled = !strictLocked) {
                Icon(
                    Icons.Filled.Archive,
                    contentDescription = "Archive schedule",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PermissionGuideCard(
    step: String,
    title: String,
    description: String,
    granted: Boolean,
    tag: String,
    onEnable: () -> Unit
) {
    val velaColors = LocalVelaColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (granted) velaColors.safeAccent.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (granted) velaColors.safeAccent.copy(alpha = 0.18f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (granted) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = "Granted",
                        tint = velaColors.safeAccent,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Text(
                        text = step,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (granted) {
                Text(
                    text = "Active",
                    style = MaterialTheme.typography.labelLarge,
                    color = velaColors.safeAccent
                )
            } else {
                OutlinedButton(
                    onClick = onEnable,
                    modifier = Modifier.testTag(tag),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Enable")
                }
            }
        }
    }
}

@Composable
private fun CreateScheduleDialog(
    onDismiss: () -> Unit,
    onCreate: (String, FocusMode, Int, Int, List<Int>, Boolean) -> Unit
) {
    var label by remember { mutableStateOf("Morning Study") }
    var mode by remember { mutableStateOf(FocusMode.STUDY) }
    var startMin by remember { mutableIntStateOf(6 * 60) }
    var endMin by remember { mutableIntStateOf(8 * 60) }
    var selectedDays by remember { mutableStateOf(setOf(1, 2, 3, 4, 5)) }
    var strictLocked by remember { mutableStateOf(false) }
    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }

    val dayChips = listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 7 to "S")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Recurring Schedule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(60) },
                    label = { Text("Schedule Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("schedule_label_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FocusMode.entries.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m },
                            label = { Text(m.label) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { pickingStart = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("From ${formatMinuteOfDay(startMin)}", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { pickingEnd = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("To ${formatMinuteOfDay(endMin)}", maxLines = 1)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    dayChips.forEach { (dayNum, shortName) ->
                        val active = dayNum in selectedDays
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .clickable {
                                    selectedDays = if (active && selectedDays.size > 1) {
                                        selectedDays - dayNum
                                    } else {
                                        selectedDays + dayNum
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = shortName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Lock with Strict Mode", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = strictLocked, onCheckedChange = { strictLocked = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onCreate(label, mode, startMin, endMin, selectedDays.sorted(), strictLocked)
                },
                enabled = label.trim().isNotEmpty(),
                modifier = Modifier.testTag("save_schedule_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    if (pickingStart) {
        ClockTimePickerDialog(
            title = "Start Time",
            initialHour = startMin / 60,
            initialMinute = startMin % 60,
            onDismiss = { pickingStart = false },
            onConfirm = { h, m ->
                startMin = h * 60 + m
                pickingStart = false
            }
        )
    }

    if (pickingEnd) {
        ClockTimePickerDialog(
            title = "End Time",
            initialHour = endMin / 60,
            initialMinute = endMin % 60,
            onDismiss = { pickingEnd = false },
            onConfirm = { h, m ->
                endMin = h * 60 + m
                pickingEnd = false
            }
        )
    }
}
