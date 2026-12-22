package computer.bake.well.dictation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import computer.bake.well.net.WellException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull

class Dictation(
    private val context: Context,
    val models: DictationModels,
    scope: CoroutineScope,
    private val permit: suspend () -> Boolean,
) {
    private val transcriber = Transcriber(scope)
    val level = MutableStateFlow(0f)
    val partial = MutableStateFlow("")

    suspend fun listen(released: Deferred<*>): String {
        if (!permit() || released.isCompleted) return ""
        try {
            val model = models.selected
            if (model == null) return androidSpeech(released)
            return transcriber.listen(models.file(model), models.language, released, this)
        } finally {
            level.value = 0f
            partial.value = ""
        }
    }

    private suspend fun androidSpeech(released: Deferred<*>): String {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            throw WellException(
                "No speech recognizer. Download a dictation model in Settings → Dictation."
            )
        }
        val heard = CompletableDeferred<String>()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        try {
            recognizer.setRecognitionListener(Listener(heard))
            recognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .apply {
                        if (models.language.isNotEmpty())
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, models.language)
                    }
            )
            released.await()
            recognizer.stopListening()
            return withTimeoutOrNull(4_000) { heard.await() } ?: partial.value
        } finally {
            recognizer.destroy()
        }
    }

    private inner class Listener(private val heard: CompletableDeferred<String>) :
        RecognitionListener {
        override fun onRmsChanged(rmsdB: Float) {
            level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onPartialResults(results: Bundle) {
            best(results)?.let { partial.value = it }
        }

        override fun onResults(results: Bundle) {
            heard.complete(best(results) ?: partial.value)
        }

        override fun onError(error: Int) {
            if (partial.value.isNotEmpty() || error in Silent) heard.complete(partial.value)
            else heard.completeExceptionally(WellException("Speech recognition failed ($error)"))
        }

        private fun best(results: Bundle) =
            results
                .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.takeIf { it.isNotBlank() }

        override fun onReadyForSpeech(params: Bundle?) = Unit

        override fun onBeginningOfSpeech() = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}

private val Silent = setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
