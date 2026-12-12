package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.VelaVoiceEngine
import com.example.data.ChatMessage
import com.example.data.ChatRole
import com.example.data.MemoryNote
import com.example.data.MemoryTag
import com.example.data.VoiceGender
import com.example.system.PermissionsHelper
import com.example.ui.theme.LocalVelaColors
import com.example.viewmodel.SyncState
import com.example.viewmodel.VelaViewModel

@Composable
fun AiHelperScreen(
    viewModel: VelaViewModel,
    voiceEngine: VelaVoiceEngine
) {
    val context = LocalContext.current
    val chatSync by viewModel.chatState.collectAsStateWithLifecycle()
    val memoriesSync by viewModel.memoriesState.collectAsStateWithLifecycle()
    val profileSync by viewModel.profileState.collectAsStateWithLifecycle()
    val aiThinking by viewModel.aiThinking.collectAsStateWithLifecycle()
    val streamingReply by viewModel.streamingAiReply.collectAsStateWithLifecycle()
    val aiError by viewModel.aiError.collectAsStateWithLifecycle()
    val aiQuota by viewModel.aiQuotaStatus.collectAsStateWithLifecycle()
    val pendingContactAction by viewModel.pendingContactAction.collectAsStateWithLifecycle()
    val autoSpeak by viewModel.autoSpeakReplies.collectAsStateWithLifecycle()
    val isListening by voiceEngine.listening.collectAsStateWithLifecycle()
    val isSpeaking by voiceEngine.speaking.collectAsStateWithLifecycle()
    val partialText by voiceEngine.partialText.collectAsStateWithLifecycle()
    val voiceError by voiceEngine.voiceError.collectAsStateWithLifecycle()

    val profile = (profileSync as? SyncState.Ready)?.data
    val voiceGender = VoiceGender.fromRaw(profile?.voiceGender)
    val messages = ((chatSync as? SyncState.Ready)?.data ?: emptyList()).filter { !it.archived }
    val memories = ((memoriesSync as? SyncState.Ready)?.data ?: emptyList()).filter { !it.archived }

    var inputText by remember { mutableStateOf("") }
    var showMemoryDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    fun submitPrompt(prompt: String) {
        viewModel.sendToVelaAi(
            prompt = prompt,
            onBeginSpeechStream = {
                voiceEngine.beginStreamingSpeech(
                    gender = voiceGender,
                    allowCloudNeural = aiQuota.useCloudNeuralVoice
                )
            },
            onEnqueueSpeechSentence = { sentence, sid -> voiceEngine.enqueueSentence(sentence, sid) },
            onFinishSpeechStream = { sid -> voiceEngine.finishStreamingSpeech(sid) },
            onCancelSpeechStream = { voiceEngine.stopSpeaking() }
        )
    }

    LaunchedEffect(voiceGender) {
        voiceEngine.setVoiceGender(voiceGender)
    }

    LaunchedEffect(messages.size, streamingReply.isNotBlank(), isImeVisible) {
        val totalItems = messages.size + if (streamingReply.isNotBlank() || aiThinking) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceEngine.startListening { spoken ->
                submitPrompt(spoken)
            }
        }
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.retryPendingContactAction()
        } else {
            viewModel.showBanner("Allow Contacts access so Vela AI can find saved numbers by name.")
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "micPulse")
    val micScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "micScale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Header with Male/Female voice switcher + Memory Notes chip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Vela AI Helper",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Study doubts, timers, tasks & phone actions",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            val next = if (voiceGender == VoiceGender.FEMALE) VoiceGender.MALE else VoiceGender.FEMALE
                            viewModel.updateVoiceGender(next)
                            val greeting = if (next == VoiceGender.FEMALE) {
                                "Hey! Switched to my warm female voice. What are we working on?"
                            } else {
                                "Hey there! Switched to my friendly male voice. How can I help?"
                            }
                            voiceEngine.speak(greeting, next, allowCloudNeural = aiQuota.useCloudNeuralVoice)
                        }
                        .testTag("toggle_voice_gender_chip")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.RecordVoiceOver,
                            contentDescription = "Voice gender",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(voiceGender.label, style = MaterialTheme.typography.labelMedium)
                    }
                }

                IconButton(
                    onClick = {
                        if (isSpeaking) voiceEngine.stopSpeaking()
                        viewModel.toggleAutoSpeak(!autoSpeak)
                    },
                    modifier = Modifier.testTag("toggle_autospeak_btn")
                ) {
                    Icon(
                        imageVector = if (autoSpeak) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = if (autoSpeak) "Voice replies on" else "Voice replies muted",
                        tint = if (autoSpeak) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = { showMemoryDialog = true },
                    modifier = Modifier.testTag("open_memories_btn")
                ) {
                    Icon(
                        Icons.Filled.BookmarkBorder,
                        contentDescription = "Routine Memory Notes",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Live AI Quota & Voice Engine Status Pill
        Surface(
            color = if (aiQuota.allowed) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ai_quota_status_banner")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val quotaLabel = when {
                    aiQuota.isOwner -> "Owner Unlimited • Cloud Neural Voice"
                    !aiQuota.allowed -> aiQuota.reason.ifBlank { "AI Helper is currently paused." }
                    else -> {
                        val voiceLabel = if (aiQuota.useCloudNeuralVoice) "Cloud Voice" else "Device Voice"
                        val modelLabel = if (aiQuota.useLiteModel) "Fast Lite" else "Full"
                        "${aiQuota.remainingToday}/${aiQuota.dailyLimit ?: 0} left today • $modelLabel • $voiceLabel"
                    }
                }
                Text(
                    text = quotaLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (aiQuota.allowed) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Quick Action Suggestions
        val quickPrompts = listOf(
            "Start 45m Study Time",
            "Add task Revise Science notes",
            "Explain photosynthesis simply",
            "Remember I study at 6 AM daily",
            "Search Pomodoro tips on web"
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(quickPrompts) { prompt ->
                AssistChip(
                    onClick = { submitPrompt(prompt) },
                    enabled = aiQuota.allowed && !aiThinking,
                    label = { Text(prompt, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Error notices (transparent error visibility)
        AnimatedVisibility(visible = aiError != null || voiceError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = aiError ?: voiceError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        viewModel.clearAiError()
                        voiceEngine.clearError()
                    }) {
                        Text("OK")
                    }
                }
            }
        }

        // Conversation List
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Tap the mic or ask anything",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Ask study questions, start a timer by voice, save routine notes, or say send WhatsApp, call, SMS, email, or search the web.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    ChatBubbleItem(
                        message = msg,
                        onReplay = {
                            voiceEngine.speak(
                                text = msg.text,
                                gender = voiceGender,
                                allowCloudNeural = aiQuota.useCloudNeuralVoice
                            )
                        }
                    )
                }
            }

            if (streamingReply.isNotBlank()) {
                item(key = "streaming_ai_reply") {
                    StreamingAiBubble(
                        text = streamingReply,
                        isSpeaking = isSpeaking,
                        onStopSpeaking = { voiceEngine.stopSpeaking() }
                    )
                }
            } else if (aiThinking) {
                item(key = "ai_thinking_indicator") {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Vela AI is thinking...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Compact live speaking pill with instant Stop action
        AnimatedVisibility(visible = isSpeaking && streamingReply.isBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { voiceEngine.stopSpeaking() }
                    .testTag("stop_ai_speaking_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Vela AI is speaking (${voiceGender.label} voice)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Text(
                        text = "Stop",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Live speech partial transcript pill
        AnimatedVisibility(visible = isListening) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Text(
                    text = if (partialText.isBlank()) "Listening... speak now" else partialText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }

        // Inline Contacts Permission Card when user asks AI to call/SMS/WhatsApp someone by name
        val contactReq = pendingContactAction
        AnimatedVisibility(visible = contactReq != null) {
            if (contactReq != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Contacts,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Find ${contactReq.targetName} in Contacts",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "Allow Contacts so Vela AI can ${contactReq.kind.label.lowercase()} the right number.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = { viewModel.dismissPendingContactAction() },
                            contentPadding = PaddingValues(horizontal = 6.dp)
                        ) {
                            Text("Later")
                        }
                        Button(
                            onClick = {
                                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("allow_contacts_action_btn")
                        ) {
                            Text("Allow")
                        }
                    }
                }
            }
        }

        // Bottom Input Bar + Pulsing Hands-Free Mic Button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .scale(if (isListening) micScale else 1f)
                    .clip(CircleShape)
                    .background(
                        when {
                            !aiQuota.allowed -> MaterialTheme.colorScheme.surfaceVariant
                            isListening -> LocalVelaColors.current.strictAccent
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                    .clickable(enabled = aiQuota.allowed || isListening) {
                        if (isListening) {
                            voiceEngine.stopListening()
                        } else if (PermissionsHelper.hasMicrophonePermission(context)) {
                            voiceEngine.startListening { spoken ->
                                submitPrompt(spoken)
                            }
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    .testTag("ai_voice_mic_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isListening) Icons.Filled.Stop else Icons.Filled.Mic,
                    contentDescription = if (isListening) "Stop listening" else "Speak to Vela AI",
                    tint = if (aiQuota.allowed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                enabled = aiQuota.allowed,
                placeholder = {
                    Text(
                        if (aiQuota.allowed) "Ask Vela AI..."
                        else "AI limit reached or paused"
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        val text = inputText.trim()
                        if (text.isNotEmpty() && !aiThinking && aiQuota.allowed) {
                            inputText = ""
                            submitPrompt(text)
                        }
                    }
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_prompt_input")
            )

            IconButton(
                onClick = {
                    val text = inputText.trim()
                    if (text.isNotEmpty()) {
                        inputText = ""
                        submitPrompt(text)
                    }
                },
                enabled = aiQuota.allowed && inputText.trim().isNotEmpty() && !aiThinking,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .testTag("ai_send_button")
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Send message",
                    tint = if (aiQuota.allowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showMemoryDialog) {
        MemoryNotesDialog(
            memories = memories,
            onDismiss = { showMemoryDialog = false },
            onAdd = { note, tag -> viewModel.addMemory(note, tag) },
            onArchive = { mem -> viewModel.archiveMemory(mem, true) }
        )
    }
}

@Composable
private fun StreamingAiBubble(
    text: String,
    isSpeaking: Boolean,
    onStopSpeaking: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 6.dp,
                bottomEnd = 20.dp
            ),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .testTag("streaming_ai_bubble")
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isSpeaking) "Streaming & speaking..." else "Streaming live...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (isSpeaking) {
                        TextButton(
                            onClick = onStopSpeaking,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Stop Voice", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleItem(
    message: ChatMessage,
    onReplay: () -> Unit
) {
    val isUser = ChatRole.fromRaw(message.role) == ChatRole.USER
    val velaColors = LocalVelaColors.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (isUser) 20.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 20.dp
            ),
            color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            border = if (isUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(0.88f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                )
                if (!isUser) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (message.actionSummary.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = velaColors.safeContainer.copy(alpha = 0.7f)
                            ) {
                                Text(
                                    text = message.actionSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = velaColors.safeAccent,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }
                        IconButton(
                            onClick = onReplay,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "Speak reply",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryNotesDialog(
    memories: List<MemoryNote>,
    onDismiss: () -> Unit,
    onAdd: (String, MemoryTag) -> Unit,
    onArchive: (MemoryNote) -> Unit
) {
    var content by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf(MemoryTag.ROUTINE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Routine & AI Memory Notes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Vela AI reads these notes to personalize study help and daily planning. Notes are archive-only and never deleted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it.take(400) },
                    label = { Text("Add routine or goal note") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MemoryTag.entries.forEach { t ->
                        FilterChip(
                            selected = tag == t,
                            onClick = { tag = t },
                            label = { Text(t.label) }
                        )
                    }
                }
                Button(
                    onClick = {
                        onAdd(content, tag)
                        content = ""
                    },
                    enabled = content.trim().isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save Note")
                }
                if (memories.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        memories.take(5).forEach { mem ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = MemoryTag.fromRaw(mem.tag).label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(mem.content, style = MaterialTheme.typography.bodySmall)
                                    }
                                    IconButton(onClick = { onArchive(mem) }) {
                                        Icon(
                                            Icons.Filled.Archive,
                                            contentDescription = "Archive memory",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}
