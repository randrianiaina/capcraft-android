package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** One spoken command at a time, through the phone's own speech recognition. Used from the main thread. */
class AiVoice(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null

    /**
     * Listens in [language] ("fr-FR", or empty for the phone's). [heard] gets the words as they come,
     * then once more, final; [failed] a sentence when there are none.
     */
    fun listen(language: String, heard: (text: String, final: Boolean) -> Unit, failed: (String) -> Unit) {
        stop()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return failed(AiText.noVoice)
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        fun end(tell: () -> Unit) {
            // a session cancelled or replaced has no more to say
            if (recognizer !== r) return
            stop()
            tell()
        }
        var last = ""
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(results: Bundle?) {
                val words = words(results)
                if (recognizer === r && words.isNotBlank()) {
                    last = words
                    heard(words, false)
                }
            }
            override fun onResults(results: Bundle?) = end {
                val words = words(results).ifBlank { last }
                if (words.isBlank()) failed(AiText.notHeard) else heard(words, true)
            }
            override fun onError(error: Int) = end {
                failed(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> AiText.notHeard
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> AiText.noMic
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> AiText.voiceNetwork
                        // ERROR_LANGUAGE_NOT_SUPPORTED and ERROR_LANGUAGE_UNAVAILABLE, named from Android 12 on
                        12, 13 -> AiText.voiceLanguage
                        else -> AiText.voiceFailed
                    },
                )
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.ifBlank { Locale.getDefault().toLanguageTag() })
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1),
        )
    }

    /** Ends the listening: what was heard so far comes as the final words. */
    fun finish() { recognizer?.stopListening() }

    /** Drops the listening, words and all. */
    fun stop() {
        val r = recognizer ?: return
        recognizer = null
        r.cancel()
        r.destroy()
    }

    private fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
}
