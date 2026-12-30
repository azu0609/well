package computer.bake.well.chat

import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import computer.bake.well.R
import computer.bake.well.composer.ComposerState
import computer.bake.well.design.Readable
import computer.bake.well.home.HomeSlide
import computer.bake.well.model.Chat
import computer.bake.well.model.Move
import computer.bake.well.model.Pending
import computer.bake.well.model.Target
import computer.bake.well.model.Well
import computer.bake.well.model.move
import computer.bake.well.platform.decodeImage
import computer.bake.well.text.phrase
import computer.bake.well.widget.Offstage
import computer.bake.well.widget.rememberWidgets
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixOverscrollEffect

internal class Feed {
    val list = LazyListState()
    var follow by mutableStateOf(true)
    val overscroll = MiuixOverscrollEffect()
    val expanded = mutableStateMapOf<String, Boolean>()

    suspend fun plunge(fling: FlingBehavior, decay: DecayAnimationSpec<Float>, speed: Float) {
        val reach = decay.calculateTargetValue(0f, speed) / 2
        var ahead = 0f
        list.scroll { ahead = scrollBy(reach) }
        if (list.canScrollForward) list.scrollToItem(list.layoutInfo.totalItemsCount - 1)
        // Run the fling around the overscroll: MiuixOverscrollEffect would brake it mid-fling.
        var left = 0f
        list.scroll {
            scrollBy(-ahead)
            left = with(fling) { performFling(speed) }
        }
        overscroll.applyToFling(Velocity(0f, -left)) { Velocity.Zero }
    }
}

@Composable
internal fun Messages(
    well: Well,
    chat: Chat,
    composer: ComposerState,
    feed: Feed,
    padding: PaddingValues,
    go: (Move) -> Unit,
    slide: HomeSlide?,
) {
    val pull =
        if (slide == null) null
        else {
            val scope = rememberCoroutineScope()
            val haptics = LocalHapticFeedback.current
            val density = LocalDensity.current
            slide.departure
                ?: remember(chat, slide, density) {
                    with(density) {
                        PullToNew(
                            scope,
                            threshold = 120.dp.toPx(),
                            travel = 360.dp.toPx(),
                            speed = 1600.dp.toPx(),
                            onArmed = { armed ->
                                if (armed) {
                                    haptics.performHapticFeedback(
                                        HapticFeedbackType.GestureThresholdActivate
                                    )
                                }
                            },
                            onRelease = { speed ->
                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                slide.rise(this, speed)
                            },
                        )
                    }
                }
        }
    val list = feed.list
    val widgets = rememberWidgets(chat)
    LaunchedEffect(list) {
        launch {
            snapshotFlow { list.isScrollInProgress && list.canScrollForward }
                .collect { away -> if (away) feed.follow = false }
        }
        launch {
            snapshotFlow { list.isScrollInProgress }
                .collect { scrolling -> if (!scrolling) feed.follow = !list.canScrollForward }
        }
        snapshotFlow { feed.follow && !list.isScrollInProgress && list.canScrollForward }
            .collect { behind ->
                if (behind) list.requestScrollToItem(list.layoutInfo.totalItemsCount - 1)
            }
    }
    val actions =
        Actions(
            session = chat.path,
            image =
                remember(chat, chat.host.address) {
                    { link -> chat.host.server.image(chat.path, link)?.let { decodeImage(it) } }
                },
            widgets = widgets,
            covered = padding::calculateBottomPadding,
            expanded = feed.expanded,
            onExpand = { feed.follow = false },
            onOpen = { well.open(chat.host, it) },
            onOpenInTab = { path ->
                if (well.isOpen(Target(chat.host, path))) null
                else ({ well.open(chat.host, path, newTab = true) })
            },
            onCopy = well.platform::copy,
            onEdit = { said -> well.launch { go(chat.host.move(chat.path, said.end, chat.dir)) } },
            onBranch = { reply ->
                val end = reply.end ?: return@Actions
                well.launch { go(chat.host.move(chat.path, end, chat.dir)) }
            },
            onRecall = { pending ->
                well.launch {
                    val text = chat.recall(pending.entry)
                    if (text == null) well.toast(phrase(R.string.already_taken))
                    else composer.append(text)
                }
            },
        )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rows = if (chat.queued.isEmpty()) chat.rows else chat.rows + chat.queued.map(::Pending)
        val error = chat.error?.takeIf { !chat.connected }
        val end = rows.size + 1
        SideEffect {
            if (
                feed.follow &&
                    !list.isScrollInProgress &&
                    list.layoutInfo.totalItemsCount != end + 1
            )
                list.requestScrollToItem(end)
        }

        val sides = 8.dp + ((maxWidth - Readable) / 2).coerceAtLeast(0.dp)
        Offstage(widgets, Modifier.fillMaxSize())
        LazyColumn(
            state = list,
            overscrollEffect = feed.overscroll,
            modifier =
                Modifier.fillMaxSize()
                    .background(MiuixTheme.colorScheme.surface)
                    .then(
                        if (pull == null) Modifier
                        else
                            pull.modifier.graphicsLayer {
                                val gone = (pull.flight / pull.travel).coerceIn(0f, 1f)
                                translationY = -(pull.offset + pull.flight)
                                alpha = 1f - gone
                                scaleX = 1f - 0.06f * gone
                                scaleY = scaleX
                            }
                    ),
            contentPadding =
                PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 8.dp,
                    start = sides,
                    end = sides,
                ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(
                rows,
                key = { _, row -> row.key },
                contentType = { _, row -> row::class },
            ) { i, row ->
                RowView(row, tail = side(rows.getOrNull(i + 1)) != side(row), actions)
            }
            item(key = "error") {
                if (error != null) {
                    Text(
                        error.read(),
                        Modifier.padding(16.dp),
                        color = MiuixTheme.colorScheme.error,
                        style = MiuixTheme.textStyles.footnote1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            item(key = "end") { Spacer(Modifier.height(1.dp)) }
        }
        if (pull != null)
            PullIndicator(
                pull,
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = padding.calculateBottomPadding() + 16.dp),
            )
    }
}
