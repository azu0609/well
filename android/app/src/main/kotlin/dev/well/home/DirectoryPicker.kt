package dev.well.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.well.Host
import dev.well.Well
import dev.well.baseName
import dev.well.design.Sheet
import dev.well.design.Solar
import dev.well.net.WellException
import dev.well.parentOf
import dev.well.tilde
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Where a new session goes: any directory on `host`, gone into a level at a time from `start`.
@Composable
fun DirectoryPicker(
    show: Boolean,
    well: Well,
    host: Host,
    start: String,
    opener: FocusRequester,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Kept till the sheet's out of sight, so it doesn't change on its way out.
    var closed by remember { mutableIntStateOf(0) }
    // The way down to `start`, for going back up past it too.
    val stack =
        remember(closed, start) {
            val down = generateSequence(start.trimEnd('/') + "/", ::up).toList().asReversed()
            navBackStackOf(*down.map(::Dir).toTypedArray())
        }
    val at = (stack.last() as Dir).path
    // What's in each directory, and in its parent, for going back to it to show that.
    val listed = remember(closed, host) { mutableStateMapOf<String, List<String>>() }
    LaunchedEffect(show, at, listed) {
        if (!show) return@LaunchedEffect
        for (dir in listOfNotNull(at, up(at))) {
            if (dir in listed) continue
            listed[dir] =
                try {
                    host.server.mentions("/", dir).map(::unquoted)
                } catch (e: WellException) {
                    if (dir == at) well.toast(e.message)
                    emptyList()
                }
        }
    }
    fun use(dir: String) = well.launch {
        val picked = dir.trimEnd('/').ifEmpty { "/" }
        host.server.mentions(picked, "./")
        onPick(picked)
        onDismiss()
    }
    Sheet(
        show,
        tilde(at.trimEnd('/').ifEmpty { "/" }),
        opener,
        onDismiss,
        onBack = if (stack.size > 1) ({ stack.removeLastOrNull() }) else null,
        bottomAction = {
            GlassDialogButton(
                onClick = { use(at) },
                Modifier.fillMaxWidth(),
                role = GlassDialogButtonRole.Primary,
            ) {
                Text("Use", style = MiuixTheme.textStyles.button)
            }
        },
        onDismissFinished = { closed++ },
    ) { viewport ->
        // A fresh stack gets fresh pages: miuix-nav clears the window's focus when a stack's top
        // changes, which would take it from whatever has it once the sheet's gone.
        key(stack) {
            Pages(stack, viewport) {
                entry<Dir> { dir ->
                    Page(active = dir == stack.last()) {
                        Entries(listed[dir.path]) { stack += Dir(it) }
                    }
                }
            }
        }
    }
}

private data class Dir(val path: String) : NavKey

@Composable
private fun Entries(inside: List<String>?, onOpen: (String) -> Unit) {
    when {
        inside == null ->
            Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
                InfiniteProgressIndicator()
            }
        inside.isEmpty() ->
            Text(
                "Nothing in here",
                Modifier.padding(horizontal = 12.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        else ->
            GlassCard(Modifier.fillMaxWidth()) {
                inside.forEach { path ->
                    if (path.endsWith('/')) {
                        ArrowPreference(
                            title = baseName(path),
                            startAction = { EntryIcon(Solar.Folder2BoldDuotone) },
                            onClick = { onOpen(path) },
                        )
                    } else {
                        BasicComponent(
                            title = baseName(path),
                            startAction = { EntryIcon(Solar.FileTextBoldDuotone) },
                        )
                    }
                }
            }
    }
}

@Composable
private fun EntryIcon(icon: ImageVector) {
    Icon(icon, null, Modifier.size(24.dp), tint = MiuixTheme.colorScheme.primary)
}

// The directory above `dir`, but for the roots mentions start from.
private fun up(dir: String): String? =
    dir.takeUnless { it == "/" || it == "~/" }?.let { parentOf(it).trimEnd('/') + "/" }

// Paths with whitespace, " or \ in them come quoted, a directory's quote left open for more typing.
private fun unquoted(offer: String): String {
    if (!offer.startsWith('"')) return offer
    val path = StringBuilder()
    val chars = offer.drop(1).iterator()
    while (chars.hasNext()) {
        when (val c = chars.next()) {
            '"' -> break
            '\\' -> if (chars.hasNext()) path.append(chars.next())
            else -> path.append(c)
        }
    }
    return path.toString()
}
