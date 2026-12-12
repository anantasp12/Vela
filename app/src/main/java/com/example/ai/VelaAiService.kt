package com.example.ai

import android.util.Log
import com.example.data.ChatMessage
import com.example.data.FocusTask
import com.example.data.MemoryNote
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

enum class AiActionType {
    NONE,
    START_TIMER,
    ADD_TASK,
    COMPLETE_TASK,
    SAVE_MEMORY,
    WHATSAPP,
    SMS,
    CALL,
    EMAIL,
    WEB_SEARCH;

    companion object {
        fun fromRaw(raw: String?): AiActionType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

data class VelaAiResponse(
    val replyText: String,
    val actionType: AiActionType = AiActionType.NONE,
    val timerMinutes: Int = 0,
    val timerMode: String = "STUDY",
    val taskTitle: String = "",
    val memoryText: String = "",
    val memoryTag: String = "ROUTINE",
    val targetContact: String = "",
    val messageSubject: String = "",
    val messageBody: String = "",
    val searchQuery: String = ""
)

class VelaAiService {

    private val tag = "VelaAiService"
    private val primaryTimeoutMs = 25_000L
    private val fallbackTimeoutMs = 35_000L

    private val instructions = content {
        text(
            "You are Vela AI, a warm, genuinely friendly, encouraging personal study and work voice companion in the Vela Focus app. " +
                "Help solve study doubts thoroughly and clearly, remember routine notes, manage tasks, start timers, " +
                "and trigger phone actions like WhatsApp, SMS, phone calls, email drafts, and web searches. " +
                "Write your answer directly in natural, warm plain text the way a supportive friend talks out loud. " +
                "Use natural contractions like I'm, you've, and let's, and keep sentences clear and easy to listen to. " +
                "Never put markdown symbols such as asterisks, hashtags, backticks, underscores, or bullet dashes anywhere in your answer. " +
                "Start with your friendly answer immediately with no preamble. " +
                "ONLY if the user asks to perform an app or phone action, append ONE final line at the very end in this exact format: " +
                "[[ACTION:{\"actionType\":\"START_TIMER\",\"timerMinutes\":45,\"timerMode\":\"STUDY\"}]] " +
                "Valid actionType values: START_TIMER, ADD_TASK, COMPLETE_TASK, SAVE_MEMORY, WHATSAPP, SMS, CALL, EMAIL, WEB_SEARCH. " +
                "Optional JSON keys matching the action: timerMinutes (int), timerMode (STUDY or WORK), taskTitle (string), " +
                "memoryText (string), memoryTag (ROUTINE, STUDY, GOAL, or NOTE), " +
                "targetContact (for CALL, SMS, or WHATSAPP put the exact contact name like 'Mom' or 'Rahul', or the phone number; for EMAIL put the email address), " +
                "messageSubject (string), messageBody (exact message text to send), searchQuery (string). " +
                "For normal study questions or conversation, do not include any [[ACTION:...]] tag at all."
        )
    }

    private fun makeStreamConfig(level: ThinkingLevel, maxTokens: Int = 2048) = generationConfig {
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    // Deep study explanations and concept Q&A (Owner / full mode)
    private val deepStudyModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = makeStreamConfig(ThinkingLevel.LOW, maxTokens = 2048),
            systemInstruction = instructions
        )
    }

    // Ultra-fast model for quick voice commands and automatic failover
    private val fastModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = makeStreamConfig(ThinkingLevel.MINIMAL, maxTokens = 1280),
            systemInstruction = instructions
        )
    }

    // Credit-saver model for non-owner users: fast, lower-cost, concise output cap
    private val creditSaverLiteModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = makeStreamConfig(ThinkingLevel.MINIMAL, maxTokens = 768),
            systemInstruction = instructions
        )
    }

    suspend fun askCompanionStreaming(
        userPrompt: String,
        memories: List<MemoryNote>,
        tasks: List<FocusTask>,
        recentMessages: List<ChatMessage>,
        activeFocusSummary: String,
        forceLiteModel: Boolean = false,
        onPartialText: (String) -> Unit,
        onSentenceReady: (String) -> Unit,
        onStreamReset: () -> Unit = {}
    ): VelaAiResponse {
        val promptPayload = buildString {
            appendLine("Focus status: $activeFocusSummary")
            val activeNotes = memories.filter { !it.archived }.take(if (forceLiteModel) 3 else 6)
            if (activeNotes.isNotEmpty()) {
                appendLine("Saved routine notes:")
                activeNotes.forEach { appendLine("${it.tag}: ${it.content}") }
            }
            val openTasks = tasks.filter { !it.archived && !it.completed }.take(if (forceLiteModel) 3 else 6)
            if (openTasks.isNotEmpty()) {
                appendLine("Open tasks:")
                openTasks.forEach { appendLine("${it.category}: ${it.title}") }
            }
            val history = recentMessages.filter { !it.archived }.takeLast(if (forceLiteModel) 2 else 4)
            if (history.isNotEmpty()) {
                appendLine("Recent chat:")
                history.forEach { appendLine("${it.role}: ${it.text}") }
            }
            appendLine("User message: $userPrompt")
        }

        val quickCommand = isQuickUtilityCommand(userPrompt)
        val primary = when {
            forceLiteModel -> creditSaverLiteModel
            quickCommand -> fastModel
            else -> deepStudyModel
        }
        val fallback = when {
            forceLiteModel -> creditSaverLiteModel
            quickCommand -> deepStudyModel
            else -> fastModel
        }

        val rawFullText = executeWithFailover(
            primary = primary,
            fallback = fallback,
            onFallbackStart = onStreamReset
        ) { model ->
            val rawBuilder = StringBuilder()
            var emittedSentenceOffset = 0
            var lastVisibleText = ""

            model.generateContentStream(promptPayload).collect { chunk ->
                val delta = chunk.text
                if (delta.isNullOrEmpty()) return@collect
                rawBuilder.append(delta)

                val visibleRaw = extractSafeVisiblePrefix(rawBuilder.toString())
                val cleanVisible = stripMarkdownSymbols(visibleRaw)
                if (cleanVisible.isNotEmpty() && cleanVisible != lastVisibleText) {
                    lastVisibleText = cleanVisible
                    onPartialText(cleanVisible)

                    val extracted = extractCompletedSentences(cleanVisible, emittedSentenceOffset)
                    extracted.sentences.forEach { sentence ->
                        onSentenceReady(sentence)
                    }
                    emittedSentenceOffset = extracted.nextOffset
                }
            }

            val fullRaw = rawBuilder.toString()
            val finalClean = stripMarkdownSymbols(stripActionMarker(fullRaw))
            if (finalClean.isNotEmpty() && finalClean != lastVisibleText) {
                onPartialText(finalClean)
            }
            if (emittedSentenceOffset < finalClean.length) {
                val remaining = finalClean.substring(emittedSentenceOffset).trim()
                if (remaining.isNotEmpty()) {
                    onSentenceReady(remaining)
                }
            }
            fullRaw
        }

        val cleanReply = stripMarkdownSymbols(stripActionMarker(rawFullText))
            .ifBlank { "I'm ready to help with your study or work session." }

        return parseActionTag(rawFullText, cleanReply)
    }

    private fun isQuickUtilityCommand(prompt: String): Boolean {
        val lower = prompt.trim().lowercase()
        if (lower.length > 130) return false
        val deepIndicators = listOf(
            "explain", "why ", "how does", "how do", "what is", "difference between",
            "solve", "derive", "prove", "compare", "summarize", "concept", "formula",
            "history of", "meaning of", "teach me", "help me understand"
        )
        if (deepIndicators.any { lower.contains(it) }) return false

        val quickIndicators = listOf(
            "start ", "timer", "study time", "work time", "pomodoro", "minute",
            "add task", "new task", "complete task", "finish task", "done with",
            "remember ", "save note", "whatsapp", "send sms", "send message",
            "text ", "call ", "dial ", "email", "gmail", "search ", "google ",
            "hi", "hello", "hey", "good morning", "good evening", "thank"
        )
        return quickIndicators.any { lower.contains(it) }
    }

    private fun extractSafeVisiblePrefix(raw: String): String {
        val markerIdx = raw.indexOf(ACTION_PREFIX)
        if (markerIdx >= 0) {
            return raw.substring(0, markerIdx)
        }
        // Hold back a tiny trailing partial prefix of "[[ACTION:" so the user never sees it flicker
        val maxHold = (ACTION_PREFIX.length - 1).coerceAtMost(raw.length)
        for (len in maxHold downTo 1) {
            val tail = raw.substring(raw.length - len)
            if (ACTION_PREFIX.startsWith(tail)) {
                return raw.substring(0, raw.length - len)
            }
        }
        return raw
    }

    private fun stripActionMarker(raw: String): String {
        val markerIdx = raw.indexOf(ACTION_PREFIX)
        return if (markerIdx >= 0) raw.substring(0, markerIdx).trim() else raw.trim()
    }

    private data class SentenceExtraction(
        val sentences: List<String>,
        val nextOffset: Int
    )

    private fun extractCompletedSentences(text: String, startOffset: Int): SentenceExtraction {
        if (startOffset >= text.length) return SentenceExtraction(emptyList(), startOffset)
        val ready = mutableListOf<String>()
        var cursor = startOffset
        var i = startOffset

        while (i < text.length) {
            val ch = text[i]
            val isTerminalPunct = ch == '.' || ch == '!' || ch == '?'
            val isParagraphBreak = ch == '\n' && i + 1 < text.length && text[i + 1] == '\n'
            val followedBySpace = isTerminalPunct && i + 1 < text.length && text[i + 1].isWhitespace()

            if (followedBySpace || isParagraphBreak) {
                val endIdx = i + 1
                val candidate = text.substring(cursor, endIdx).trim()
                val minLen = if (ch == '!' || ch == '?') 8 else 22
                val looksLikeAbbrev = ch == '.' && isCommonAbbreviation(candidate)
                if (candidate.length >= minLen && !looksLikeAbbrev) {
                    ready.add(candidate)
                    cursor = endIdx
                    while (cursor < text.length && text[cursor].isWhitespace()) {
                        cursor++
                    }
                    i = cursor
                    continue
                }
            }
            i++
        }
        return SentenceExtraction(ready, cursor)
    }

    private fun isCommonAbbreviation(segment: String): Boolean {
        val lower = segment.lowercase()
        return lower.endsWith("dr.") ||
            lower.endsWith("mr.") ||
            lower.endsWith("ms.") ||
            lower.endsWith("mrs.") ||
            lower.endsWith("e.g.") ||
            lower.endsWith("i.e.") ||
            lower.endsWith("etc.") ||
            lower.endsWith("vs.")
    }

    private fun parseActionTag(rawFull: String, cleanReply: String): VelaAiResponse {
        val startIdx = rawFull.indexOf(ACTION_PREFIX)
        if (startIdx < 0) {
            return VelaAiResponse(replyText = cleanReply)
        }
        val jsonStart = startIdx + ACTION_PREFIX.length
        val endIdx = rawFull.indexOf("]]", jsonStart).takeIf { it > jsonStart } ?: rawFull.length
        val jsonCandidate = rawFull.substring(jsonStart, endIdx).trim()

        return runCatching {
            val obj = JSONObject(jsonCandidate)
            VelaAiResponse(
                replyText = cleanReply,
                actionType = AiActionType.fromRaw(obj.optString("actionType", "NONE")),
                timerMinutes = obj.optInt("timerMinutes", 0).coerceIn(0, 480),
                timerMode = obj.optString("timerMode", "STUDY"),
                taskTitle = stripMarkdownSymbols(obj.optString("taskTitle", "")),
                memoryText = stripMarkdownSymbols(obj.optString("memoryText", "")),
                memoryTag = obj.optString("memoryTag", "ROUTINE"),
                targetContact = obj.optString("targetContact", "").trim(),
                messageSubject = stripMarkdownSymbols(obj.optString("messageSubject", "")),
                messageBody = stripMarkdownSymbols(obj.optString("messageBody", "")),
                searchQuery = stripMarkdownSymbols(obj.optString("searchQuery", ""))
            )
        }.getOrElse { err ->
            Log.w(tag, "Could not parse trailing action tag: $jsonCandidate", err)
            VelaAiResponse(replyText = cleanReply)
        }
    }

    private suspend fun <T> executeWithFailover(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        onFallbackStart: () -> Unit,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(tag, "Primary model timed out, using fallback model", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!shouldFailover(e)) throw e
            Log.w(tag, "Primary model transient failure, using fallback model", e)
        }
        onFallbackStart()
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    private fun shouldFailover(error: Exception): Boolean {
        if (error is RequestTimeoutException || error is QuotaExceededException) return true
        if (error is ServerException) {
            val lower = error.message.orEmpty().lowercase()
            if ("app check" in lower || "400" in lower || "401" in lower || "403" in lower) {
                return false
            }
            return listOf("429", "503", "504", "unavailable", "overloaded", "quota", "rate limit", "deadline")
                .any { it in lower }
        }
        return false
    }

    companion object {
        private const val ACTION_PREFIX = "[[ACTION:"

        fun stripMarkdownSymbols(raw: String): String {
            return raw
                .replace("```", "")
                .replace("`", "")
                .replace("**", "")
                .replace("*", "")
                .replace("###", "")
                .replace("##", "")
                .replace("#", "")
                .replace("__", "")
                .replace(Regex("(?m)^\\s*[-•+]\\s+"), "")
                .replace(" - ", ", ")
                .replace(Regex("[ \\t]{2,}"), " ")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        }
    }
}
