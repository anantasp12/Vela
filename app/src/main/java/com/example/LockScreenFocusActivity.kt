package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.AiActionType
import com.example.ai.VelaAiService
import com.example.ai.VelaVoiceEngine
import com.example.data.FocusMode
import com.example.data.ThemeMode
import com.example.data.VelaRepository
import com.example.data.configureAppCheck
import com.example.system.FocusOverlayManager
import com.example.system.FocusTimerService
import com.example.system.LocalFocusStore
import com.example.system.PermissionsHelper
import com.example.system.PhoneActionsHelper
import com.example.ui.components.AlwaysOpenEmergencyDock
import com.example.ui.theme.LocalVelaColors
import com.example.ui.theme.VelaFocusTheme
import com.example.ui.theme.VelaLockTimerStyle
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LockScreenFocusActivity : ComponentActivity() {

    private lateinit var voiceEngine: VelaVoiceEngine
    private val aiService = VelaAiService()
    private val blockedAppNotice = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        voiceEngine = VelaVoiceEngine(this)
        blockedAppNotice.value = intent?.getStringExtra(EXTRA_BLOCKED_APP_NAME).orEmpty()

        setContent {
            VelaFocusTheme(themeMode = ThemeMode.DARK) {
                LockScreenFocusView(
                    blockedAppName = blockedAppNotice.value,
                    voiceEngine = voiceEngine,
                    aiService = aiService,
                    onExitAllowed = { finish() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val name = intent.getStringExtra(EXTRA_BLOCKED_APP_NAME).orEmpty()
        if (name.isNotBlank()) {
            blockedAppNotice.value = name
        }
    }

    override fun onDestroy() {
        voiceEngine.release()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_BLOCKED_APP_NAME = "extra_blocked_app_name"
    }
}

@Composable
private fun LockScreenFocusView(
    blockedAppName: String,
    voiceEngine: VelaVoiceEngine,
    aiService: VelaAiService,
    onExitAllowed: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val velaColors = LocalVelaColors.current

    var focusState by remember { mutableStateOf(LocalFocusStore.refreshState(context)) }
    val isListening by voiceEngine.listening.collectAsStateWithLifecycle()
    val isSpeaking by voiceEngine.speaking.collectAsStateWithLifecycle()
    val partialText by voiceEngine.partialText.collectAsStateWithLifecycle()
    var aiReply by remember { mutableStateOf("") }
    var aiBusy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (isActive) {
            if (LocalFocusStore.isAccessLocked(context)) {
                voiceEngine.stopSpeaking()
                onExitAllowed()
                break
            }
            focusState = LocalFocusStore.refreshState(context)
            delay(1000L)
        }
    }

    val voiceGender = remember { LocalFocusStore.getVoiceGender(context) }

    fun handleSpokenCommand(spoken: String) {
        val aiPolicy = LocalFocusStore.getAiRuntimePolicy(context)
        if (!aiPolicy.allowed) {
            aiReply = aiPolicy.reason.ifBlank { "AI Helper is currently paused or daily limit reached." }
            return
        }

        aiBusy = true
        aiReply = ""
        scope.launch {
            if (!aiPolicy.isOwner) {
                val uid = Firebase.auth.currentUser?.uid
                if (uid == null) {
                    aiBusy = false
                    aiReply = "Sign in to Vela Focus to use AI Helper."
                    return@launch
                }
                val repo = VelaRepository(context)
                val inc = repo.incrementTodayAiUsage(uid)
                if (inc.isFailure) {
                    aiBusy = false
                    aiReply = "Could not verify your daily AI quota. Check your connection."
                    return@launch
                }
                val remaining = (aiPolicy.remainingToday - 1).coerceAtLeast(0)
                LocalFocusStore.setAiRuntimePolicy(
                    context,
                    aiPolicy.copy(
                        allowed = remaining > 0,
                        remainingToday = remaining,
                        reason = if (remaining <= 0) "Daily AI limit reached. Resets tomorrow." else aiPolicy.reason
                    )
                )
            }

            var speechSessionId = voiceEngine.beginStreamingSpeech(
                gender = voiceGender,
                allowCloudNeural = aiPolicy.useCloudNeuralVoice
            )
            try {
                val summary = if (focusState.active) {
                    "Lock Screen Focus View, ${FocusTimerService.formatHms(focusState.remainingSeconds)} left"
                } else {
                    "No active timer"
                }
                val resp = aiService.askCompanionStreaming(
                    userPrompt = spoken,
                    memories = emptyList(),
                    tasks = emptyList(),
                    recentMessages = emptyList(),
                    activeFocusSummary = summary,
                    forceLiteModel = aiPolicy.useLiteModel,
                    onPartialText = { partial ->
                        aiReply = partial
                    },
                    onSentenceReady = { sentence ->
                        voiceEngine.enqueueSentence(sentence, speechSessionId)
                    },
                    onStreamReset = {
                        aiReply = ""
                        speechSessionId = voiceEngine.beginStreamingSpeech(
                            gender = voiceGender,
                            allowCloudNeural = aiPolicy.useCloudNeuralVoice
                        )
                    }
                )
                aiReply = resp.replyText
                voiceEngine.finishStreamingSpeech(speechSessionId)

                when (resp.actionType) {
                    AiActionType.CALL -> PhoneActionsHelper.openCall(context, resp.targetContact, false)
                    AiActionType.SMS -> PhoneActionsHelper.openSms(context, resp.targetContact, resp.messageBody, false)
                    AiActionType.WHATSAPP -> PhoneActionsHelper.openWhatsApp(context, resp.targetContact, resp.messageBody, false)
                    AiActionType.EMAIL -> PhoneActionsHelper.openEmail(context, resp.targetContact, resp.messageSubject, resp.messageBody, false)
                    AiActionType.WEB_SEARCH -> PhoneActionsHelper.openWebSearch(context, resp.searchQuery, false)
                    else -> Unit
                }
            } catch (e: Exception) {
                voiceEngine.stopSpeaking()
                aiReply = e.localizedMessage ?: "Could not reach Vela AI right now."
            } finally {
                aiBusy = false
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceEngine.startListening { spoken -> handleSpokenCommand(spoken) }
        }
    }

    val accent = if (focusState.mode == FocusMode.STUDY) velaColors.studyAccent else velaColors.workAccent

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070C18))
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_vela_hero_1797078790614),
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .alpha(0.32f),
            contentScale = ContentScale.Crop
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x44070C18), Color(0xEE070C18), Color(0xFF070C18))
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top bar: Always-accessible Back button + Strict/Focus status pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF152036),
                    border = BorderStroke(1.dp, Color(0xFF283757)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onExitAllowed)
                        .testTag("close_lock_view_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Vela Focus",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Back",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (focusState.strictEnforced) velaColors.strictContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        1.dp,
                        if (focusState.strictEnforced) velaColors.strictAccent else accent.copy(alpha = 0.5f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (focusState.strictEnforced) Icons.Filled.Lock else Icons.Filled.Shield,
                            contentDescription = null,
                            tint = if (focusState.strictEnforced) velaColors.strictAccent else accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (focusState.strictEnforced) "Strict Mode" else "Focus Shield",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White
                        )
                    }
                }
            }

            // Center: Blocked App Notice + Giant Live Countdown Timer + Hands-Free Voice AI Button
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                AnimatedVisibility(visible = blockedAppName.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = velaColors.strictContainer.copy(alpha = 0.7f),
                        modifier = Modifier.padding(bottom = 14.dp)
                    ) {
                        Text(
                            text = "Stay focused — $blockedAppName is blocked until time ends.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }

                Text(
                    text = if (focusState.active) focusState.label.ifBlank { focusState.mode.label } else "Focus Complete",
                    style = MaterialTheme.typography.titleLarge,
                    color = accent
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = FocusOverlayManager.formatCleanCountdown(focusState.remainingSeconds),
                    style = VelaLockTimerStyle,
                    color = Color.White,
                    modifier = Modifier.testTag("lock_screen_timer_text")
                )
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { if (focusState.active) focusState.progress else 1f },
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(8.dp)),
                    color = accent,
                    trackColor = Color(0xFF1B2742)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (focusState.strictEnforced) {
                        "Strict Mode stays active in the background even if you go back."
                    } else {
                        "Blocked apps stay paused until the timer finishes."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF9FB0CE),
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(26.dp))

                // Hands-Free Lock Screen Voice AI Orb
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .background(
                            if (isListening || isSpeaking) velaColors.strictAccent else accent
                        )
                        .clickable {
                            if (isListening) {
                                voiceEngine.stopListening()
                            } else if (isSpeaking) {
                                voiceEngine.stopSpeaking()
                            } else if (PermissionsHelper.hasMicrophonePermission(context)) {
                                voiceEngine.startListening { spoken -> handleSpokenCommand(spoken) }
                            } else {
                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        .testTag("lock_screen_voice_ai_btn"),
                    contentAlignment = Alignment.Center
                ) {
                    if (aiBusy && aiReply.isBlank()) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = Color(0xFF032336),
                            strokeWidth = 3.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (isListening || isSpeaking) Icons.Filled.Stop else Icons.Filled.Mic,
                            contentDescription = "Ask Vela Voice AI",
                            tint = Color(0xFF032336),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = when {
                        isListening -> if (partialText.isBlank()) "Listening..." else partialText
                        isSpeaking -> "Speaking • Tap to stop"
                        aiBusy -> if (aiReply.isBlank()) "Vela AI is thinking..." else "Streaming reply..."
                        else -> "Tap for Hands-Free Vela AI"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                AnimatedVisibility(visible = aiReply.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF111A2E),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                    ) {
                        Text(
                            text = aiReply,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            // Bottom Always-Open Emergency Dock
            AlwaysOpenEmergencyDock(
                context = context,
                title = "Always-Open Emergency Dock"
            )
        }
    }
}
