package computer.bake.well.composer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.bake.well.model.Destination
import computer.bake.well.net.Effect
import computer.bake.well.net.Server
import computer.bake.well.net.WellException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Stable
internal class Invocation(private val server: Server) {
    enum class View {
        Pending,
        Shown,
        Dismissed,
    }

    private val started = CompletableDeferred<String?>()

    var view by mutableStateOf(View.Pending)
        private set

    var output by mutableStateOf("")
        private set

    var stopping by mutableStateOf(false)
        private set

    suspend fun run(destination: Destination, text: String): Effect = coroutineScope {
        val reveal = launch {
            delay(1_000)
            view = View.Shown
        }
        try {
            val id = server.startCommand(destination.dir, destination.session, text)
            started.complete(id)
            server.command(id) { output = it }
        } finally {
            started.complete(null)
            reveal.cancel()
        }
    }

    fun dismiss() {
        view = View.Dismissed
    }

    suspend fun stop() {
        if (stopping) return
        stopping = true
        try {
            started.await()?.let { server.cancel(it) }
        } catch (e: WellException) {
            stopping = false
            throw e
        }
    }
}
