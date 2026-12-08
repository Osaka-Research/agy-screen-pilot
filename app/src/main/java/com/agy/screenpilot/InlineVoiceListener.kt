package com.agy.screenpilot

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.lang.reflect.Proxy

class InlineVoiceListener(
    private val context: Context,
    private val onStateChange: (listening: Boolean, status: String) -> Unit,
    private val onPartialText: (String) -> Unit,
    private val onFinalText: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    @Volatile
    var isListening: Boolean = false
        private set

    fun toggle() {
        main.post {
            if (isListening) {
                stopInternal("Voice stopped.")
            } else {
                startInternal()
            }
        }
    }

    fun cancel() {
        main.post {
            if (isListening) stopInternal("")
            destroyRecognizer()
        }
    }

    private fun startInternal() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            onStateChange(false, "Grant Microphone permission in Agy Screen Pilot app first.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStateChange(false, "Speech recognition service unavailable on this device.")
            return
        }

        destroyRecognizer()
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        val proxy = Proxy.newProxyInstance(
            RecognitionListener::class.java.classLoader,
            arrayOf(RecognitionListener::class.java)
        ) { _, method, args ->
            handleCallback(method.name, args)
            null
        } as RecognitionListener

        sr.setRecognitionListener(proxy)
        recognizer = sr
        isListening = true
        onStateChange(true, "Listening… speak now")

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            sr.startListening(intent)
        } catch (e: Exception) {
            isListening = false
            destroyRecognizer()
            onStateChange(false, "Mic failed: ${e.message ?: "error"}")
        }
    }

    private fun handleCallback(name: String, args: Array<Any?>?) {
        when (name) {
            "onReadyForSpeech" -> onStateChange(true, "Listening…")
            "onEndOfSpeech" -> onStateChange(true, "Processing voice…")
            "onPartialResults" -> {
                val bundle = args?.firstOrNull() as? Bundle
                val text = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) onPartialText(text)
            }
            "onResults" -> {
                val bundle = args?.firstOrNull() as? Bundle
                val text = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                isListening = false
                destroyRecognizer()
                if (text.isNotEmpty()) {
                    onStateChange(false, "Heard: $text")
                    onFinalText(text)
                } else {
                    onStateChange(false, "Didn't catch that. Tap Voice to retry.")
                }
            }
            "onError" -> {
                val code = (args?.firstOrNull() as? Int) ?: -1
                isListening = false
                destroyRecognizer()
                val msg = when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech heard. Try again."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Voice timed out."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Grant Microphone permission in app."
                    SpeechRecognizer.ERROR_AUDIO -> "Microphone busy or blocked."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice network error."
                    else -> "Voice error ($code)."
                }
                onStateChange(false, msg)
            }
        }
    }

    private fun stopInternal(msg: String) {
        isListening = false
        try { recognizer?.stopListening() } catch (_: Exception) {}
        destroyRecognizer()
        if (msg.isNotEmpty()) onStateChange(false, msg)
    }

    private fun destroyRecognizer() {
        val sr = recognizer ?: return
        recognizer = null
        try { sr.cancel() } catch (_: Exception) {}
        try { sr.destroy() } catch (_: Exception) {}
    }
}
