package squareup.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp

internal val LocalNavigationVisible = staticCompositionLocalOf { false }

@Composable
internal fun Screen(
    title: String? = null,
    top: (@Composable ColumnScope.() -> Unit)? = null,
    actions: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val bottomInset = if (LocalNavigationVisible.current) Modifier
    else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val actionLimit = maxHeight * 0.62f
        Column(
            Modifier.fillMaxSize().then(if (actions == null) bottomInset else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (title != null || top != null) {
                Column(
                    Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(Gap)
                ) {
                    if (title != null) Heading(title)
                    top?.invoke(this)
                }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                val viewportHeight = maxHeight
                Layout(
                    modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).heightIn(min = viewportHeight),
                    content = {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(Gap),
                            content = content
                        )
                    }
                ) { measurables, constraints ->
                    val body = measurables.single().measure(constraints.copy(minHeight = 0))
                    val height = maxOf(constraints.minHeight, body.height)
                    val freeSpace = height - body.height
                    val offset = if (freeSpace >= 48.dp.roundToPx()) freeSpace / 2 else 0
                    layout(body.width, height) { body.placeRelative(0, offset) }
                }
            }

            if (actions != null) {
                Box(
                    Modifier.fillMaxWidth().background(LocalPalette.current.bar).then(bottomInset),
                    contentAlignment = Alignment.Center
                ) {
                    CompositionLocalProvider(LocalContentColor provides BarText, LocalFooterActions provides true) {
                        Column(
                            Modifier.widthIn(max = 680.dp).fillMaxWidth().heightIn(max = actionLimit)
                                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(Gap),
                            content = actions
                        )
                    }
                }
            }
        }
    }
}
