package computer.bake.well.dictation

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import computer.bake.well.R
import computer.bake.well.net.WellException
import computer.bake.well.net.reason
import java.io.File
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object Speech {
    init {
        val tuned =
            Build.SUPPORTED_ABIS.first() == "arm64-v8a" &&
                runCatching {
                        File("/proc/cpuinfo").useLines { lines ->
                            val flags = lines.first { it.startsWith("Features") }.split(' ')
                            "asimddp" in flags && "asimdhp" in flags && "fphp" in flags
                        }
                    }
                    .getOrDefault(false)
        System.loadLibrary(if (tuned) "dictation_dotprod" else "dictation")
    }

    external fun languages(path: String): Array<String>?

    external fun open(path: String): Long

    external fun begin(session: Long, language: String): Boolean

    external fun decode(session: Long, samples: FloatArray, count: Int): ByteArray

    external fun cancel(session: Long)

    external fun close(session: Long)
}

private const val RATE = 16_000
private const val FRAME = RATE / 50

internal class Transcriber(private val scope: CoroutineScope) {
    private val lock = Mutex()
    private var loaded: File? = null
    private var session = 0L
    private var expiry: Job? = null

    private fun close() {
        if (session != 0L) Speech.close(session)
        session = 0L
        loaded = null
    }

    suspend fun listen(
        file: File,
        language: String,
        released: Deferred<*>,
        dictation: Dictation,
    ): String =
        withContext(Dispatchers.Default) {
            lock.withLock {
                expiry?.cancel()
                try {
                    coroutineScope {
                        val frames = Channel<FloatArray>(50 * 15)
                        launch(Dispatchers.IO) {
                            try {
                                dictation.record(released, frames)
                            } finally {
                                frames.close()
                            }
                        }
                        if (file != loaded) {
                            close()
                            session = Speech.open(file.absolutePath)
                            loaded = file
                        }
                        val streaming = Speech.begin(session, language)
                        val abort =
                            launch(Dispatchers.Unconfined) {
                                try {
                                    awaitCancellation()
                                } finally {
                                    Speech.cancel(session)
                                }
                            }
                        try {
                            Decoder(session, dictation.partial).listen(frames, released, streaming)
                        } finally {
                            withContext(NonCancellable) { abort.cancelAndJoin() }
                        }
                    }
                } catch (e: IllegalStateException) {
                    close()
                    currentCoroutineContext().ensureActive()
                    throw WellException(R.string.dictation_failed, e.reason)
                } catch (_: LinkageError) {
                    throw WellException(R.string.dictation_unavailable)
                } finally {
                    expiry =
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            val self = coroutineContext[Job]
                            try {
                                delay(30_000)
                            } finally {
                                withContext(NonCancellable + Dispatchers.Default) {
                                    lock.withLock { if (expiry === self) close() }
                                }
                            }
                        }
                }
            }
        }
}

private class Decoder(private val session: Long, private val partial: MutableStateFlow<String>) {
    private val audio = FloatArray(RATE * 30)
    private var size = 0
    private var committed = ""

    private fun decode(samples: Int = size): String =
        Speech.decode(session, audio, samples).decodeToString().trim()

    private fun append(text: String): String =
        when {
            text.isEmpty() -> committed
            committed.isEmpty() -> text
            text.first() in '\u3040'..'\u9fff' -> committed + text
            else -> "$committed $text"
        }

    suspend fun listen(
        frames: ReceiveChannel<FloatArray>,
        released: Deferred<*>,
        streaming: Boolean,
    ): String {
        if (streaming) return stream(frames)
        var preview = RATE
        var frame = frames.receiveCatching().getOrNull()
        while (frame != null) {
            currentCoroutineContext().ensureActive()
            if (size + frame.size > audio.size) {
                val end = splitPoint()
                committed = transcribe(end)
                partial.value = committed
                audio.copyInto(audio, 0, end, size)
                size -= end
                preview = size + RATE
            }
            frame.copyInto(audio, size)
            size += frame.size
            frame = frames.tryReceive().getOrNull()
            if (frame == null) {
                if (!released.isCompleted && size >= preview) {
                    try {
                        partial.value = transcribe(size)
                    } catch (_: IllegalStateException) {
                        currentCoroutineContext().ensureActive()
                    }
                    preview = size + RATE
                }
                frame = frames.receiveCatching().getOrNull()
            }
        }
        currentCoroutineContext().ensureActive()
        return transcribe(size)
    }

    private fun transcribe(count: Int): String {
        if (count < FRAME || (0 until count).all { audio[it] == 0f }) return committed
        return append(decode(count))
    }

    private fun splitPoint(): Int {
        val window = RATE / 10
        val candidates = (size - 5 * RATE)..(size - RATE) step window
        val start = candidates.minBy { from ->
            var energy = 0f
            for (i in from until from + window) energy += audio[i] * audio[i]
            energy
        }
        return start + window / 2
    }

    private suspend fun stream(frames: ReceiveChannel<FloatArray>): String {
        for (frame in frames) {
            currentCoroutineContext().ensureActive()
            frame.copyInto(audio, size)
            size += frame.size
            if (size >= RATE / 5) {
                partial.value = decode()
                size = 0
            }
        }
        if (size > 0) decode()
        return decode(0)
    }
}

private fun FloatArray.rms(): Float {
    var energy = 0f
    for (sample in this) energy += sample * sample
    return sqrt(energy / size)
}

@SuppressLint("MissingPermission")
private suspend fun Dictation.record(released: Deferred<*>, frames: Channel<FloatArray>) {
    val format =
        AudioFormat.Builder()
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .build()
    val mic =
        try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(format)
                .setBufferSizeInBytes(RATE * Float.SIZE_BYTES / 4)
                .build()
        } catch (_: RuntimeException) {
            throw WellException(R.string.microphone_unavailable)
        }
    try {
        mic.startRecording()
        if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING)
            throw WellException(R.string.microphone_unavailable)
        while (!released.isCompleted) {
            currentCoroutineContext().ensureActive()
            val frame = FloatArray(FRAME)
            val count = mic.read(frame, 0, FRAME, AudioRecord.READ_BLOCKING)
            if (count <= 0) throw WellException(R.string.microphone_stopped)
            val samples = if (count == FRAME) frame else frame.copyOf(count)
            level.value = (samples.rms() * 10f).coerceAtMost(1f)
            if (!frames.trySend(samples).isSuccess) throw WellException(R.string.model_too_slow)
        }
    } finally {
        mic.release()
    }
}
