package computer.bake.well.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val HeadingInset =
    GlassTopAppBarDefaults.HorizontalPadding + GlassTopAppBarDefaults.ButtonSize + 8.dp

// Without a status bar above it, sets the buttons as far from the top as from the sides.
private val TopInset =
    GlassTopAppBarDefaults.HorizontalPadding -
        (TopAppBarDefaults.CollapsedHeight - GlassTopAppBarDefaults.ButtonSize) / 2

@Composable
fun TopBar(
    backdrop: Backdrop,
    scrolled: Boolean,
    inset: Boolean = false,
    navigation: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    heading: @Composable () -> Unit,
) {
    val top = Modifier.padding(top = if (inset) TopInset else 0.dp)
    Box {
        GlassTopAppBar(
            title = "",
            isContentScrolled = scrolled,
            expandable = false,
            progressiveBlur = true,
            backdrop = backdrop,
            contentModifier = top,
            navigationIcon = navigation,
            actions = actions,
        )
        Box(
            top.fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.displayCutout
                        .union(WindowInsets.navigationBars)
                        .only(WindowInsetsSides.Horizontal)
                        .union(WindowInsets.systemBars.only(WindowInsetsSides.Top))
                )
                .height(TopAppBarDefaults.CollapsedHeight)
                .padding(horizontal = HeadingInset),
            contentAlignment = Alignment.Center,
        ) {
            heading()
        }
    }
}

@Composable
internal fun TopBand(backdrop: Backdrop, shown: Boolean, modifier: Modifier) {
    val behind = MiuixTheme.colorScheme.backdrop
    val shade = remember(behind) { GlassTopAppBarDefaults.bandBrush(behind) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(100, easing = LinearEasing))
    Box(
        modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .progressiveTextureBlur(
                backdrop,
                RectangleShape,
                blurRadius = 12f,
                enabled = alpha > 0f,
            )
            .background(shade)
    )
}

@Composable
fun Heading(
    title: String,
    subtitle: String = "",
    size: TextUnit = MiuixTheme.textStyles.title3.fontSize,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            color = MiuixTheme.colorScheme.onSurface,
            fontSize = size,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotEmpty()) {
            Text(
                subtitle,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
