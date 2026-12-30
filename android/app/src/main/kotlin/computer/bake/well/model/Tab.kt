package computer.bake.well.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import computer.bake.well.chat.Feed
import computer.bake.well.composer.ComposerState

@Stable
class Tab internal constructor(visits: List<Visit>) {
    internal var visits by mutableStateOf(visits)

    internal val current
        get() = visits.last()

    val chat
        get() = current.destination as? Chat

    val draft
        get() = current.destination as? Draft

    val target
        get() = current.target

    val composer
        get() = current.composer

    internal val previous
        get() = visits.getOrNull(visits.size - 2)
}

@Stable
internal class Visit(well: Well, destination: Destination, text: String = "") {
    var destination by mutableStateOf(destination)
        internal set

    internal val feed = Feed()

    val composer = ComposerState(well, this, text)

    val target
        get() = (destination as? Chat)?.let { Target(it.host, it.path) }
}
