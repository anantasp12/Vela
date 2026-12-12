package com.example.ai

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.data.VoiceGender
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice as GeminiVoice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private const val VOICE_TAG = "VelaVoiceEngine"
private const val GEMINI_TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val FEMALE_GEMINI_VOICE = "Sulafat"
private const val MALE_GEMINI_VOICE = "Achird"

private data class PcmChunk(
    val bytes: ByteArray,
    val sampleRateHz: Int
)

private data class QueuedSentenceAudio(
    val sentence: String,
    val chunks: Channel<PcmChunk>,
    val synthesisSucceeded: CompletableDeferred<Boolean>
)

@OptIn(PublicPreviewAPI::class)
class VelaVoiceEngine(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var selectedGender: VoiceGender = VoiceGender.FEMALE

    private val sessionCounter = AtomicLong(0L)
    private var activeSessionId: Long = 0L
    private var activeSessionJob: Job? = null
    private var sentenceChannel: Channel<String>? = null
    private val utteranceWaiters = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    private val femaleTtsModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = GEMINI_TTS_MODEL,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(voice = GeminiVoice(FEMALE_GEMINI_VOICE))
            }
        )
    }

    private val maleTtsModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = GEMINI_TTS_MODEL,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
                speechConfig = SpeechConfig(voice = GeminiVoice(MALE_GEMINI_VOICE))
            }
        )
    }

    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    init {
        tts = TextToSpeech(appContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                tts?.language = Locale.US
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _speaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        utteranceId?.let { utteranceWaiters.remove(it)?.complete(Unit) }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        utteranceId?.let { utteranceWaiters.remove(it)?.complete(Unit) }
                    }
                })
                applyDeviceFallbackVoice(selectedGender)
            }
        }
    }

    fun setVoiceGender(gender: VoiceGender) {
        selectedGender = gender
        if (ttsReady) {
            applyDeviceFallbackVoice(gender)
        }
    }

    /**
     * Starts a pipelined sentence-by-sentence speech session.
     * When [allowCloudNeural] is true (Owner / VIP), uses Gemini Neural TTS sequentially with
     * single-voice session locking. When false (standard friends), uses free on-device Android TTS
     * with zero cloud AI credit usage.
     */
    fun beginStreamingSpeech(
        gender: VoiceGender = selectedGender,
        allowCloudNeural: Boolean = true
    ): Long {
        selectedGender = gender
        stopSpeaking()

        val mySessionId = sessionCounter.incrementAndGet()
        activeSessionId = mySessionId

        val incomingSentences = Channel<String>(Channel.UNLIMITED)
        sentenceChannel = incomingSentences

        if (!allowCloudNeural) {
            activeSessionJob = voiceScope.launch {
                try {
                    for (sentence in incomingSentences) {
                        if (!isActive || activeSessionId != mySessionId) break
                        speakSentenceWithDeviceFallback(sentence, gender)
                    }
                } finally {
                    if (activeSessionId == mySessionId) {
                        _speaking.value = false
                    }
                }
            }
            return mySessionId
        }

        // Capacity 3 lets the sequential producer stay ahead of AudioTrack playback without bursting
        val readyAudioQueue = Channel<QueuedSentenceAudio>(capacity = 3)

        activeSessionJob = voiceScope.launch {
            val producerJob = launch {
                try {
                    for (sentence in incomingSentences) {
                        if (!isActive || activeSessionId != mySessionId) break
                        val chunkChannel = Channel<PcmChunk>(Channel.UNLIMITED)
                        val synthesisDone = CompletableDeferred<Boolean>()
                        val item = QueuedSentenceAudio(sentence, chunkChannel, synthesisDone)

                        // Hand off to playback queue immediately so Sentence 1 plays on its very first PCM chunk
                        readyAudioQueue.send(item)

                        // Synthesize sequentially (one request at a time) so we never trigger concurrent 429s
                        var wroteAny = false
                        try {
                            wroteAny = synthesizeSentenceWithRetry(sentence, gender, chunkChannel)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(VOICE_TAG, "Gemini neural TTS failed for sentence after retry", e)
                        } finally {
                            synthesisDone.complete(wroteAny)
                            chunkChannel.close()
                        }
                    }
                } finally {
                    readyAudioQueue.close()
                }
            }

            var sharedTrack: AudioTrack? = null
            var sharedSampleRate = 0
            var usedNeuralVoiceInSession = false

            try {
                for (item in readyAudioQueue) {
                    if (!isActive || activeSessionId != mySessionId) break
                    var playedPcm = false

                    for (chunk in item.chunks) {
                        if (!isActive || activeSessionId != mySessionId) break
                        if (sharedTrack == null || sharedSampleRate != chunk.sampleRateHz) {
                            releaseAudioTrack(sharedTrack)
                            sharedSampleRate = chunk.sampleRateHz
                            sharedTrack = createPcmAudioTrack(sharedSampleRate)
                            activeAudioTrack = sharedTrack
                            sharedTrack?.play()
                        }
                        if (!_speaking.value) {
                            _speaking.value = true
                        }
                        var offset = 0
                        while (offset < chunk.bytes.size && isActive && activeSessionId == mySessionId) {
                            val written = sharedTrack?.write(
                                chunk.bytes,
                                offset,
                                chunk.bytes.size - offset,
                                AudioTrack.WRITE_BLOCKING
                            ) ?: break
                            if (written <= 0) break
                            offset += written
                            playedPcm = true
                            usedNeuralVoiceInSession = true
                        }
                    }

                    val succeeded = item.synthesisSucceeded.await()
                    // Lock single-voice consistency: only fall back to device TTS if the neural engine
                    // hasn't spoken yet in this reply (e.g., completely offline), never mid-reply!
                    if (!playedPcm && !succeeded && !usedNeuralVoiceInSession && isActive && activeSessionId == mySessionId) {
                        speakSentenceWithDeviceFallback(item.sentence, gender)
                    }
                }
            } finally {
                producerJob.cancel()
                releaseAudioTrack(sharedTrack)
                if (activeSessionId == mySessionId) {
                    _speaking.value = false
                }
            }
        }
        return mySessionId
    }

    fun enqueueSentence(sentence: String, sessionId: Long = activeSessionId) {
        if (sessionId != activeSessionId) return
        val clean = VelaAiService.stripMarkdownSymbols(sentence)
        if (clean.isBlank()) return
        if (!_speaking.value) {
            _speaking.value = true
        }
        sentenceChannel?.trySend(clean)
    }

    fun finishStreamingSpeech(sessionId: Long = activeSessionId) {
        if (sessionId != activeSessionId) return
        sentenceChannel?.close()
    }

    /**
     * Speaks a complete message using either cloud neural voice or free on-device voice.
     */
    fun speak(
        text: String,
        gender: VoiceGender = selectedGender,
        allowCloudNeural: Boolean = true
    ) {
        val clean = VelaAiService.stripMarkdownSymbols(text)
        if (clean.isBlank()) return
        val rawSentences = clean
            .split(Regex("(?<=[.!?])\\s+|\\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (rawSentences.isEmpty()) return

        val merged = mutableListOf<String>()
        var buffer = StringBuilder()
        for (part in rawSentences) {
            if (buffer.isNotEmpty()) buffer.append(" ")
            buffer.append(part)
            if (buffer.length >= 32) {
                merged.add(buffer.toString())
                buffer = StringBuilder()
            }
        }
        if (buffer.isNotEmpty()) {
            if (merged.isNotEmpty() && buffer.length < 24) {
                merged[merged.lastIndex] = "${merged.last()} $buffer"
            } else {
                merged.add(buffer.toString())
            }
        }

        val sid = beginStreamingSpeech(gender = gender, allowCloudNeural = allowCloudNeural)
        merged.forEach { enqueueSentence(it, sid) }
        finishStreamingSpeech(sid)
    }

    private suspend fun synthesizeSentenceWithRetry(
        sentence: String,
        gender: VoiceGender,
        outChannel: Channel<PcmChunk>
    ): Boolean {
        for (attempt in 0..1) {
            try {
                val ok = synthesizeSentenceChunks(sentence, gender, outChannel)
                if (ok) return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 1) throw e
                Log.w(VOICE_TAG, "Transient Gemini TTS error on attempt 1, retrying shortly", e)
            }
            if (attempt == 0) {
                delay(280L)
            }
        }
        return false
    }

    private suspend fun synthesizeSentenceChunks(
        sentence: String,
        gender: VoiceGender,
        outChannel: Channel<PcmChunk>
    ): Boolean {
        val model = if (gender == VoiceGender.FEMALE) femaleTtsModel else maleTtsModel
        val stylePrompt = if (gender == VoiceGender.FEMALE) {
            "Read aloud warmly in a friendly, natural, encouraging female voice:\n$sentence"
        } else {
            "Read aloud warmly in a friendly, calm, approachable male voice:\n$sentence"
        }

        var emittedAny = false
        withTimeout(14_000L) {
            model.generateContentStream(stylePrompt).collect { chunk ->
                if (!currentCoroutineContext().isActive) return@collect
                val parts = chunk.candidates.firstOrNull()?.content?.parts.orEmpty()
                for (part in parts) {
                    if (part is InlineDataPart && part.mimeType.startsWith("audio/", ignoreCase = true)) {
                        val rawBytes = part.inlineData
                        if (rawBytes.isEmpty()) continue

                        // Strip 44-byte RIFF/WAV header if present so raw PCM plays cleanly without clicks
                        val hasWavHeader = rawBytes.size > 44 &&
                            rawBytes[0] == 'R'.code.toByte() &&
                            rawBytes[1] == 'I'.code.toByte() &&
                            rawBytes[2] == 'F'.code.toByte() &&
                            rawBytes[3] == 'F'.code.toByte()
                        val pcmBytes = if (hasWavHeader) {
                            rawBytes.copyOfRange(44, rawBytes.size)
                        } else {
                            rawBytes
                        }
                        if (pcmBytes.isEmpty()) continue

                        val sampleRate = parseSampleRate(part.mimeType)
                        outChannel.send(PcmChunk(pcmBytes, sampleRate))
                        emittedAny = true
                    }
                }
            }
        }
        return emittedAny
    }

    private suspend fun speakSentenceWithDeviceFallback(sentence: String, gender: VoiceGender) {
        if (!ttsReady) return
        applyDeviceFallbackVoice(gender)
        _speaking.value = true
        val utteranceId = "fb_${UUID.randomUUID()}"
        val done = CompletableDeferred<Unit>()
        utteranceWaiters[utteranceId] = done
        val result = tts?.speak(sentence, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result == TextToSpeech.SUCCESS) {
            runCatching { withTimeout(15_000L) { done.await() } }
        }
        utteranceWaiters.remove(utteranceId)
    }

    private fun parseSampleRate(mimeType: String): Int {
        val match = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE).find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(16000, 48000) ?: 24000
    }

    private fun createPcmAudioTrack(sampleRateHz: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRateHz)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun releaseAudioTrack(track: AudioTrack?) {
        if (track == null) return
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
                track.flush()
                track.stop()
            }
            track.release()
        }
        if (activeAudioTrack === track) {
            activeAudioTrack = null
        }
    }

    private fun applyDeviceFallbackVoice(gender: VoiceGender) {
        val engine = tts ?: return
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        val englishVoices = voices.filter { voice ->
            voice.locale.language.equals("en", ignoreCase = true)
        }

        val femaleHints = listOf(
            "tpf", "sfg", "iob", "sfb", "tpc", "gba", "gbc", "aua", "auc", "end",
            "female", "woman", "aria", "jenny", "samantha", "karen"
        )
        val maleHints = listOf(
            "iom", "iol", "tpd", "sfd", "gbb", "gbd", "aub", "aud", "ene",
            "male", "man", "guy", "davis", "daniel", "alex"
        )

        fun voiceScore(voice: Voice, preferFemale: Boolean): Int {
            val name = voice.name.lowercase()
            var score = voice.quality
            if (name.contains("network") || name.contains("neural") || name.contains("wavenet")) {
                score += 180
            }
            if (voice.locale.country.equals("US", ignoreCase = true) ||
                voice.locale.country.equals("GB", ignoreCase = true)
            ) {
                score += 40
            }
            val matchesFemale = femaleHints.any { name.contains(it) }
            val matchesMale = maleHints.any { name.contains(it) } && !name.contains("female")
            if (preferFemale && matchesFemale) score += 400
            if (!preferFemale && matchesMale) score += 400
            if (preferFemale && matchesMale) score -= 300
            if (!preferFemale && matchesFemale) score -= 300
            return score
        }

        val preferFemale = gender == VoiceGender.FEMALE
        val chosen = englishVoices.maxByOrNull { voiceScore(it, preferFemale) }

        if (chosen != null) {
            runCatching { engine.voice = chosen }
        }

        val chosenName = chosen?.name?.lowercase().orEmpty()
        val matchedTrueMale = !preferFemale && maleHints.any { chosenName.contains(it) } && !chosenName.contains("female")

        if (preferFemale) {
            engine.setPitch(1.03f)
            engine.setSpeechRate(0.96f)
        } else {
            engine.setPitch(if (matchedTrueMale) 0.98f else 0.91f)
            engine.setSpeechRate(0.95f)
        }
    }

    fun stopSpeaking() {
        activeSessionId = sessionCounter.incrementAndGet()
        sentenceChannel?.close()
        sentenceChannel = null
        activeSessionJob?.cancel()
        activeSessionJob = null
        releaseAudioTrack(activeAudioTrack)
        utteranceWaiters.values.forEach { it.complete(Unit) }
        utteranceWaiters.clear()
        runCatching { tts?.stop() }
        _speaking.value = false
    }

    fun startListening(onResult: (String) -> Unit) {
        mainHandler.post {
            stopSpeaking()
            _voiceError.value = null
            _partialText.value = ""

            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                _voiceError.value = "Voice input is unavailable on this device. Type your message instead."
                return@post
            }

            runCatching {
                speechRecognizer?.destroy()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = recognizer

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _listening.value = true
                    }

                    override fun onBeginningOfSpeech() {
                        _listening.value = true
                    }

                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        _listening.value = false
                    }

                    override fun onError(error: Int) {
                        _listening.value = false
                        val message = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "Did not catch that. Tap mic to try again."
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out. Tap mic to speak."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow microphone permission to speak."
                            else -> "Voice input paused. You can tap mic or type."
                        }
                        _voiceError.value = message
                    }

                    override fun onResults(results: Bundle?) {
                        _listening.value = false
                        val spoken = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        _partialText.value = ""
                        if (spoken.isNotBlank()) {
                            onResult(spoken)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        if (partial.isNotBlank()) {
                            _partialText.value = partial
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                }
                recognizer.startListening(intent)
                _listening.value = true
            }.onFailure {
                _listening.value = false
                _voiceError.value = "Could not start voice listener."
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            _listening.value = false
        }
    }

    fun clearError() {
        _voiceError.value = null
    }

    fun release() {
        stopSpeaking()
        voiceScope.cancel()
        mainHandler.post {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}
