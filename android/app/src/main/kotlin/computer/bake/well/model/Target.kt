package computer.bake.well.model

import computer.bake.well.text.nestOf

data class Target(val host: Host, val path: String) {
    private val nest by lazy { nestOf(path) }

    operator fun contains(other: Target) = other.host == host && other.path.startsWith(nest)
}
