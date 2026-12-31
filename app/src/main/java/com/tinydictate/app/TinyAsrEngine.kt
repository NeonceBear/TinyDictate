package com.tinydictate.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class TinyAsrEngine private constructor(private val appContext: Context) {

    interface Listener {
        fun onStateChanged(recording: Boolean, lang: String) {}
        fun onPartial(text: String) {}
        fun onCommit(text: String) {}
        fun onEndOfTurn() {}
        fun onFinished(fullText: String) {}
        fun onError(message: String) {}
    }

    private class SessionState(
        val id: Long,
        val lang: String,
        val listener: Listener,
        val active: AtomicBoolean = AtomicBoolean(true)
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "TinyASR-Worker").apply { priority = Thread.MAX_PRIORITY }
    }

    private val sessionSeq = AtomicLong(0L)

    @Volatile
    private var currentSession: SessionState? = null

    // Guarded strictly by worker thread
    private var loadedLang: String? = null
    private var modelPtr: Long = 0L

    fun isListening(): Boolean = currentSession?.active?.get() == true

    @SuppressLint("MissingPermission")
    fun startListening(lang: String, listener: Listener, autoStopOnEou: Boolean = true) {
        val normalizedLang = if (lang == DictationPrefs.LANG_HI) DictationPrefs.LANG_HI else DictationPrefs.LANG_EN

        // Cancel any previous session cleanly (preemption / rapid double-tap safety)
        val prev = currentSession
        val myId = sessionSeq.incrementAndGet()
        val state = SessionState(id = myId, lang = normalizedLang, listener = listener)
        currentSession = state

        if (prev != null) {
            prev.active.set(false)
            mainHandler.post { prev.listener.onStateChanged(false, prev.lang) }
        }

        mainHandler.post {
            if (isCurrent(state)) {
                listener.onStateChanged(true, normalizedLang)
            }
        }

        worker.execute {
            if (!state.active.get() || sessionSeq.get() != state.id) {
                return@execute
            }

            var sessionPtr = 0L
            var recorder: AudioRecord? = null
            val committedBuilder = StringBuilder()

            try {
                ModelManager.ensureModelsExtracted(appContext)
                ensureModelLoaded(normalizedLang)

                if (!state.active.get() || sessionSeq.get() != state.id) {
                    return@execute
                }

                sessionPtr = TinyAsrNative.nativeSessionNew(
                    modelPtr = modelPtr,
                    lang = normalizedLang,
                    beam = 4,
                    lowCpu = false
                )
                if (sessionPtr == 0L) {
                    throw RuntimeException("Could not start TinyASR session for '$normalizedLang'")
                }

                val sampleRate = 16000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val bufferBytes = maxOf(minBuf, sampleRate * 2 / 4) // >= 250ms buffer

                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )

                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw RuntimeException("Microphone initialization failed")
                }

                recorder.startRecording()

                // Feed ~100 ms chunks (1600 samples at 16 kHz)
                val chunkSamples = 1600
                val pcmShort = ShortArray(chunkSamples)
                val pcmFloat = FloatArray(chunkSamples)

                while (state.active.get() && sessionSeq.get() == state.id) {
                    val read = recorder.read(pcmShort, 0, chunkSamples)
                    if (read > 0) {
                        for (i in 0 until read) {
                            pcmFloat[i] = pcmShort[i] / 32768.0f
                        }
                        val json = TinyAsrNative.nativeSessionPush(sessionPtr, pcmFloat, read)
                        if (!json.isNullOrEmpty()) {
                            val sawEou = handleEventsJson(json, committedBuilder, state)
                            if (autoStopOnEou && sawEou) {
                                state.active.set(false)
                                mainHandler.post {
                                    if (sessionSeq.get() == state.id) {
                                        state.listener.onEndOfTurn()
                                    }
                                }
                                break
                            }
                        }
                    } else if (read < 0) {
                        Log.w(TAG, "AudioRecord read error: $read")
                        break
                    }
                }

                // Flush remaining audio with final full-context pass if this session wasn't preempted
                if (sessionSeq.get() == state.id) {
                    val finishJson = TinyAsrNative.nativeSessionFinish(sessionPtr)
                    if (!finishJson.isNullOrEmpty()) {
                        handleEventsJson(finishJson, committedBuilder, state)
                    }
                    val full = committedBuilder.toString().trim()
                    mainHandler.post {
                        if (sessionSeq.get() == state.id) {
                            state.listener.onFinished(full)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Dictation error", t)
                val msg = t.message ?: "Offline speech recognition error"
                mainHandler.post {
                    if (sessionSeq.get() == state.id) {
                        state.listener.onError(msg)
                    }
                }
            } finally {
                state.active.set(false)
                try {
                    recorder?.stop()
                } catch (_: Throwable) {
                }
                try {
                    recorder?.release()
                } catch (_: Throwable) {
                }
                if (sessionPtr != 0L) {
                    TinyAsrNative.nativeSessionFree(sessionPtr)
                }
                // Only clear currentSession / emit idle if we are STILL the active generation
                if (currentSession === state) {
                    currentSession = null
                    mainHandler.post { state.listener.onStateChanged(false, normalizedLang) }
                }
            }
        }
    }

    fun stopListening() {
        currentSession?.active?.set(false)
    }

    fun preloadModel(lang: String, onDone: ((Result<Unit>) -> Unit)? = null) {
        val normalizedLang = if (lang == DictationPrefs.LANG_HI) DictationPrefs.LANG_HI else DictationPrefs.LANG_EN
        worker.execute {
            try {
                ModelManager.ensureModelsExtracted(appContext)
                ensureModelLoaded(normalizedLang)
                onDone?.let { cb -> mainHandler.post { cb(Result.success(Unit)) } }
            } catch (t: Throwable) {
                onDone?.let { cb -> mainHandler.post { cb(Result.failure(t)) } }
            }
        }
    }

    private fun isCurrent(state: SessionState): Boolean {
        return sessionSeq.get() == state.id && state.active.get()
    }

    private fun ensureModelLoaded(lang: String) {
        if (modelPtr != 0L && loadedLang == lang) {
            return
        }
        if (modelPtr != 0L) {
            TinyAsrNative.nativeFreeModel(modelPtr)
            modelPtr = 0L
            loadedLang = null
        }

        val asrFile = ModelManager.asrPathFor(appContext, lang)
        val vadFile = ModelManager.vadPath(appContext)
        if (!asrFile.exists() || !vadFile.exists()) {
            throw RuntimeException("Model files missing for '$lang'. Open TinyDictate once to finish setup.")
        }

        val ptr = TinyAsrNative.nativeLoadModel(asrFile.absolutePath, vadFile.absolutePath)
        if (ptr == 0L) {
            throw RuntimeException("Failed to load TinyASR model for '$lang'")
        }
        modelPtr = ptr
        loadedLang = lang
    }

    /**
     * Returns true if a strong end-of-turn (EOU p > 0.5) event was observed.
     */
    private fun handleEventsJson(
        json: String,
        committedBuilder: StringBuilder,
        state: SessionState
    ): Boolean {
        var endOfTurn = false
        try {
            val events = JSONArray(json)
            for (i in 0 until events.length()) {
                val ev = events.getJSONObject(i)
                when (ev.optString("type")) {
                    "commit" -> {
                        val text = extractWordsText(ev.optJSONArray("words"))
                        if (text.isNotEmpty()) {
                            appendWithSpace(committedBuilder, text)
                            mainHandler.post {
                                if (sessionSeq.get() == state.id) {
                                    state.listener.onCommit(text)
                                }
                            }
                        }
                    }
                    "replace" -> {
                        val text = extractWordsText(ev.optJSONArray("words"))
                        if (text.isNotEmpty()) {
                            committedBuilder.clear()
                            committedBuilder.append(text)
                            mainHandler.post {
                                if (sessionSeq.get() == state.id) {
                                    state.listener.onPartial(text)
                                }
                            }
                        }
                    }
                    "partial" -> {
                        val open = extractWordsText(ev.optJSONArray("open"))
                        val tail = extractWordsText(ev.optJSONArray("tail"))
                        val combined = listOf(open, tail)
                            .filter { it.isNotEmpty() }
                            .joinToString(" ")
                        if (combined.isNotEmpty()) {
                            mainHandler.post {
                                if (isCurrent(state)) {
                                    state.listener.onPartial(combined)
                                }
                            }
                        }
                    }
                    "eou" -> {
                        val p = ev.optDouble("p", 0.0)
                        if (p > 0.5) {
                            endOfTurn = true
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to parse TinyASR JSON event", t)
        }
        return endOfTurn
    }

    private fun extractWordsText(words: JSONArray?): String {
        if (words == null || words.length() == 0) return ""
        val sb = StringBuilder()
        for (i in 0 until words.length()) {
            val obj = words.optJSONObject(i) ?: continue
            val token = obj.optString("text")
            if (token.isEmpty()) continue
            val join = obj.optBoolean("join", false)
            if (sb.isNotEmpty() && !join && !token.startsWith(" ") && !sb.endsWith("\n")) {
                sb.append(' ')
            }
            sb.append(token)
        }
        return sb.toString().trim()
    }

    private fun appendWithSpace(target: StringBuilder, text: String) {
        if (target.isNotEmpty() && !target.endsWith(" ") && !target.endsWith("\n")) {
            target.append(' ')
        }
        target.append(text)
    }

    companion object {
        private const val TAG = "TinyAsrEngine"

        @Volatile
        private var instance: TinyAsrEngine? = null

        fun getInstance(context: Context): TinyAsrEngine {
            return instance ?: synchronized(this) {
                instance ?: TinyAsrEngine(context.applicationContext).also { instance = it }
            }
        }
    }
}
