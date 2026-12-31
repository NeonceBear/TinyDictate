package com.tinydictate.app

import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Android System Voice Input Service backed by TinyASR.
 * Select "TinyDictate (Offline)" in Settings -> Voice Input so any keyboard or app
 * that delegates to Android's RecognitionService uses offline TinyASR.
 */
class TinyRecognitionService : RecognitionService() {

    private lateinit var engine: TinyAsrEngine
    private val accumulated = StringBuilder()
    private var activeCallback: Callback? = null

    override fun onCreate() {
        super.onCreate()
        engine = TinyAsrEngine.getInstance(this)
    }

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        if (listener == null) return
        activeCallback = listener
        accumulated.clear()

        val requestedLang = recognizerIntent?.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)
        val lang = when {
            requestedLang?.startsWith("hi", ignoreCase = true) == true -> DictationPrefs.LANG_HI
            requestedLang?.startsWith("en", ignoreCase = true) == true -> DictationPrefs.LANG_EN
            else -> DictationPrefs.getLanguage(this)
        }

        listener.readyForSpeech(Bundle())
        listener.beginningOfSpeech()

        engine.startListening(lang, object : TinyAsrEngine.Listener {
            override fun onPartial(text: String) {
                if (activeCallback !== listener) return
                val combined = buildCombined(text)
                val bundle = Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(combined))
                }
                listener.partialResults(bundle)
            }

            override fun onCommit(text: String) {
                if (activeCallback !== listener) return
                if (accumulated.isNotEmpty()) accumulated.append(' ')
                accumulated.append(text)
                val bundle = Bundle().apply {
                    putStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION,
                        arrayListOf(accumulated.toString())
                    )
                }
                listener.partialResults(bundle)
            }

            override fun onEndOfTurn() {
                if (activeCallback !== listener) return
                listener.endOfSpeech()
            }

            override fun onFinished(fullText: String) {
                if (activeCallback !== listener) return
                val finalOut = if (fullText.isNotEmpty()) fullText else accumulated.toString().trim()
                val bundle = Bundle().apply {
                    putStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION,
                        arrayListOf(finalOut)
                    )
                }
                listener.results(bundle)
                activeCallback = null
            }

            override fun onError(message: String) {
                if (activeCallback !== listener) return
                val code = if (message.contains("mic", ignoreCase = true)) {
                    SpeechRecognizer.ERROR_AUDIO
                } else {
                    SpeechRecognizer.ERROR_CLIENT
                }
                listener.error(code)
                activeCallback = null
            }
        })
    }

    override fun onStopListening(listener: Callback?) {
        engine.stopListening()
        listener?.endOfSpeech()
    }

    override fun onCancel(listener: Callback?) {
        engine.stopListening()
        activeCallback = null
    }

    private fun buildCombined(partial: String): String {
        if (accumulated.isEmpty()) return partial
        return "${accumulated.toString().trim()} $partial".trim()
    }
}
