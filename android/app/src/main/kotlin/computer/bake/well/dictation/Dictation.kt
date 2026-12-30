package computer.bake.well.dictation

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LifecycleEventObserver
import computer.bake.well.R
import computer.bake.well.net.WellException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull

// Must be constructed with the activity: registerForActivityResult requires it during creation.
class Dictation(private val activity: ComponentActivity) {
    var permitted by mutableStateOf(false)
        private set

    var listening by mutableStateOf(false)
        private set

    private val permission =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            permitted = it
        }

    init {
        activity.lifecycle.addObserver(
            LifecycleEventObserver { _, _ ->
                permitted =
                    activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
            }
        )
    }

    fun askPermission() = permission.launch(Manifest.permission.RECORD_AUDIO)

    val level = MutableStateFlow(0f)
    val partial = MutableStateFlow("")

    suspend fun listen(released: Deferred<*>): String {
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            throw WellException(R.string.no_recognizer)
        }
        val heard = CompletableDeferred<String>()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(activity)
        val binding = bindWhileVisible()
        listening = true
        try {
            recognizer.setRecognitionListener(Listener(heard))
            recognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 300_000)
            )
            released.await()
            if (!heard.isCompleted) recognizer.stopListening()
            return withTimeoutOrNull(60_000) { heard.await() }
                ?: throw WellException(R.string.recognition_timeout)
        } finally {
            listening = false
            recognizer.destroy()
            if (binding != null) activity.unbindService(binding)
            level.value = 0f
            partial.value = ""
        }
    }

    // The system brokers SpeechRecognizer, so its binding doesn't carry our activity's priority
    // while the service finishes decoding after the mic closes.
    private fun bindWhileVisible(): ServiceConnection? {
        val component =
            Settings.Secure.getString(activity.contentResolver, "voice_recognition_service")
                ?.let(ComponentName::unflattenFromString) ?: return null
        val intent = Intent(RecognitionService.SERVICE_INTERFACE).setComponent(component)
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) = Unit

                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
        val flags =
            Context.BIND_AUTO_CREATE or Context.BIND_ADJUST_WITH_ACTIVITY or Context.BIND_IMPORTANT
        return try {
            connection.also { activity.bindService(intent, it, flags) }
        } catch (_: SecurityException) {
            null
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
            heard.complete(best(results).orEmpty())
        }

        override fun onError(error: Int) {
            if (error in Silent && partial.value.isEmpty()) heard.complete("")
            else heard.completeExceptionally(WellException(R.string.recognition_failed, error))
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
