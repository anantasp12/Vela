package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.VelaAiService
import com.example.ai.VelaVoiceEngine
import com.example.data.AccessControlConfig
import com.example.data.ThemeMode
import com.example.data.VelaRepository
import com.example.data.authStateFlow
import com.example.data.configureAppCheck
import com.example.data.signOutUser
import com.example.system.PhoneActionsHelper
import com.example.ui.screens.AiHelperScreen
import com.example.ui.screens.AppsAndTimeScreen
import com.example.ui.screens.AppsTimeSubTab
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OwnerAdminScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SubscriptionGateScreen
import com.example.ui.theme.VelaFocusTheme
import com.example.viewmodel.AccessDecision
import com.example.viewmodel.SyncState
import com.example.viewmodel.VelaViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

enum class VelaTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    HOME("Home", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    APPS_TIME("Apps & Time", Icons.Filled.Apps, Icons.Outlined.Apps, "nav_apps_time"),
    AI_HELPER("AI Helper", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_ai_helper"),
    REPORTS("Reports", Icons.Filled.BarChart, Icons.Outlined.BarChart, "nav_reports"),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Step 1: Configure App Check with launch intent BEFORE Compose UI or any Firebase operation
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        setContent {
            VelaRootApp()
        }
    }
}

@Composable
fun VelaRootApp() {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        VelaFocusTheme(themeMode = ThemeMode.DARK) {
            AuthScreen(onAuthSuccess = {})
        }
    } else {
        key(user.uid) {
            AuthenticatedVelaApp(
                currentUserId = user.uid,
                userEmail = user.email.orEmpty(),
                userDisplayName = user.displayName.orEmpty().ifBlank { "Focus User" }
            )
        }
    }
}

@Composable
private fun AuthenticatedVelaApp(
    currentUserId: String,
    userEmail: String,
    userDisplayName: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: VelaViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                VelaViewModel(
                    appContext = app,
                    repository = VelaRepository(db),
                    aiService = VelaAiService(),
                    currentUserId = currentUserId,
                    userEmail = userEmail,
                    userDisplayName = userDisplayName
                )
            }
        }
    )

    val voiceEngine = remember(currentUserId) { VelaVoiceEngine(context) }
    DisposableEffect(voiceEngine) {
        onDispose { voiceEngine.release() }
    }

    val profileSync by viewModel.profileState.collectAsStateWithLifecycle()
    val accessConfigSync by viewModel.accessConfigState.collectAsStateWithLifecycle()
    val accessDecision by viewModel.accessDecision.collectAsStateWithLifecycle()
    val renewalSubmitting by viewModel.renewalSubmitting.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val themeMode = ThemeMode.fromRaw((profileSync as? SyncState.Ready)?.data?.themeMode)
    val accessConfig = (accessConfigSync as? SyncState.Ready)?.data ?: AccessControlConfig()
    val hasAppUpdate = accessConfig.latestVersionCode > BuildConfig.VERSION_CODE

    var activeTab by remember { mutableStateOf(VelaTab.HOME) }
    var appsInitialSubTab by remember { mutableStateOf(AppsTimeSubTab.APPS) }
    var showOwnerAdmin by remember { mutableStateOf(false) }
    var dismissedUpdateCode by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBanner()
    }

    LaunchedEffect(accessDecision) {
        if (accessDecision is AccessDecision.Locked) {
            voiceEngine.stopSpeaking()
            showOwnerAdmin = false
        }
    }

    BackHandler(enabled = !showOwnerAdmin && activeTab != VelaTab.HOME && accessDecision is AccessDecision.Allowed) {
        activeTab = VelaTab.HOME
    }

    VelaFocusTheme(themeMode = themeMode) {
        when (val decision = accessDecision) {
            AccessDecision.Loading -> {
                Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Verifying subscription access...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is AccessDecision.Locked -> {
                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding()
                    ) {
                        SubscriptionGateScreen(
                            locked = decision,
                            userEmail = userEmail,
                            isSubmitting = renewalSubmitting,
                            onRequestRenewal = { note -> viewModel.submitRenewalRequest(note) },
                            onSignOut = {
                                voiceEngine.stopSpeaking()
                                signOutUser(credentialManager, scope)
                            }
                        )
                    }
                }
            }

            is AccessDecision.Allowed -> {
                if (showOwnerAdmin && viewModel.isOwnerAdmin) {
                    Scaffold(
                        contentWindowInsets = WindowInsets.safeDrawing,
                        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .consumeWindowInsets(innerPadding)
                                .imePadding()
                        ) {
                            OwnerAdminScreen(
                                viewModel = viewModel,
                                onBack = { showOwnerAdmin = false }
                            )
                        }
                    }
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val useRail = maxWidth >= 600.dp

                        Scaffold(
                            contentWindowInsets = WindowInsets.safeDrawing,
                            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                            bottomBar = {
                                // Hide bottom bar while soft keyboard is open so typing bars stay visible
                                if (!useRail && !isImeVisible) {
                                    NavigationBar(
                                        windowInsets = WindowInsets.navigationBars,
                                        containerColor = MaterialTheme.colorScheme.surface
                                    ) {
                                        VelaTab.entries.forEach { tab ->
                                            val selected = activeTab == tab
                                            NavigationBarItem(
                                                selected = selected,
                                                onClick = {
                                                    if (tab == VelaTab.APPS_TIME) {
                                                        appsInitialSubTab = AppsTimeSubTab.APPS
                                                    }
                                                    activeTab = tab
                                                },
                                                icon = {
                                                    Icon(
                                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                        contentDescription = tab.label
                                                    )
                                                },
                                                label = { Text(tab.label, maxLines = 1) },
                                                modifier = Modifier.testTag(tab.tag)
                                            )
                                        }
                                    }
                                }
                            }
                        ) { innerPadding ->
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                                    .consumeWindowInsets(innerPadding)
                                    .imePadding()
                            ) {
                                if (useRail) {
                                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                        VelaTab.entries.forEach { tab ->
                                            val selected = activeTab == tab
                                            NavigationRailItem(
                                                selected = selected,
                                                onClick = { activeTab = tab },
                                                icon = {
                                                    Icon(
                                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                        contentDescription = tab.label
                                                    )
                                                },
                                                label = { Text(tab.label) },
                                                modifier = Modifier.testTag(tab.tag)
                                            )
                                        }
                                    }
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    if (hasAppUpdate && !accessConfig.forceUpdate && dismissedUpdateCode != accessConfig.latestVersionCode) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(16.dp),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.SystemUpdate,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "Update v${accessConfig.latestVersionName} available",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                                    )
                                                    if (accessConfig.updateNotes.isNotBlank()) {
                                                        Text(
                                                            text = accessConfig.updateNotes,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                                            maxLines = 2
                                                        )
                                                    }
                                                }
                                                if (accessConfig.updateDownloadUrl.isNotBlank()) {
                                                    Button(
                                                        onClick = {
                                                            PhoneActionsHelper.openUpdateUrl(context, accessConfig.updateDownloadUrl)
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                        shape = RoundedCornerShape(12.dp),
                                                        modifier = Modifier.testTag("update_banner_download_btn")
                                                    ) {
                                                        Text("Update")
                                                    }
                                                }
                                                IconButton(
                                                    onClick = { dismissedUpdateCode = accessConfig.latestVersionCode },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Close,
                                                        contentDescription = "Dismiss update notice",
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Box(modifier = Modifier.weight(1f)) {
                                        AnimatedContent(
                                            targetState = activeTab,
                                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                                            label = "tabTransition"
                                        ) { tab ->
                                            when (tab) {
                                                VelaTab.HOME -> HomeScreen(
                                                    viewModel = viewModel,
                                                    onOpenPermissionsSetup = {
                                                        appsInitialSubTab = AppsTimeSubTab.SETUP
                                                        activeTab = VelaTab.APPS_TIME
                                                    }
                                                )
                                                VelaTab.APPS_TIME -> AppsAndTimeScreen(
                                                    viewModel = viewModel,
                                                    initialSubTab = appsInitialSubTab
                                                )
                                                VelaTab.AI_HELPER -> AiHelperScreen(
                                                    viewModel = viewModel,
                                                    voiceEngine = voiceEngine
                                                )
                                                VelaTab.REPORTS -> ReportsScreen(viewModel = viewModel)
                                                VelaTab.SETTINGS -> SettingsScreen(
                                                    viewModel = viewModel,
                                                    voiceEngine = voiceEngine,
                                                    onOpenPermissionsSetup = {
                                                        appsInitialSubTab = AppsTimeSubTab.SETUP
                                                        activeTab = VelaTab.APPS_TIME
                                                    },
                                                    onOpenOwnerAdmin = { showOwnerAdmin = true },
                                                    onSignOut = {
                                                        voiceEngine.stopSpeaking()
                                                        signOutUser(credentialManager, scope)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (hasAppUpdate && accessConfig.forceUpdate && !viewModel.isOwnerAdmin) {
                        AlertDialog(
                            onDismissRequest = {},
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.SystemUpdate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            title = { Text("Update Required (v${accessConfig.latestVersionName})") },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "A newer version of Vela Focus is required to continue.",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (accessConfig.updateNotes.isNotBlank()) {
                                        Text(
                                            text = accessConfig.updateNotes,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        PhoneActionsHelper.openUpdateUrl(context, accessConfig.updateDownloadUrl)
                                    },
                                    modifier = Modifier.testTag("force_update_download_btn")
                                ) {
                                    Text("Update Now")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
