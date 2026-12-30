package computer.bake.well.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.bake.well.chat.Feed
import computer.bake.well.composer.ComposerState

@Stable
class Tab internal constructor(sessions: List<Session>) {
    internal constructor(session: Session) : this(listOf(session))

    private class Visit(val session: Session) {
        val feed = Feed()
    }

    private var visits by mutableStateOf(sessions.map(::Visit))

    internal val sessions
        get() = visits.map { it.session }

    internal val current
        get() = visits.last().session

    internal val feed
        get() = visits.last().feed

    val chat
        get() = current.destination as? Chat

    val draft
        get() = current.destination as? Draft

    val target
        get() = current.target

    val composer
        get() = (draft?.origin?.current ?: current).composer

    internal val canGoBack
        get() = visits.size > 1

    internal fun follow(session: Session) {
        visits += Visit(session)
    }

    internal fun replace(session: Session) {
        visits = listOf(Visit(session))
    }

    internal fun back() {
        visits = visits.dropLast(1)
    }

    internal fun forget(gone: (Session) -> Boolean): Boolean {
        val left =
            buildList<Visit> {
                for (visit in visits) {
                    if (!gone(visit.session) && visit.session !== lastOrNull()?.session) add(visit)
                }
            }
        if (left.isEmpty()) return true
        visits = left
        return false
    }
}

@Stable
internal class Session(well: Well, destination: Destination, text: String = "") {
    var destination by mutableStateOf(destination)
        internal set

    val composer = ComposerState(well, text)

    val target
        get() = (destination as? Chat)?.let { Target(it.host, it.path) }
}
