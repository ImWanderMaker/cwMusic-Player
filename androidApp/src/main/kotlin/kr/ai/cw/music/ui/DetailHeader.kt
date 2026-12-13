package kr.ai.cw.music.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kr.ai.cw.music.R
import kotlin.math.roundToInt

@Composable
internal fun PlayerBackButton(onClick: () -> Unit) {
    DeckButton(Mark.Back, stringResource(R.string.a11y_nav_back), active = true, click = onClick)
}

// Consume the first part of an upward gesture in the header, then let the
// list scroll. On the way back, expand only after the list reaches its start.
internal class DetailHeader(private val expanded: Dp, private val rangePx: Float) :
    NestedScrollConnection {
    private var progress by mutableFloatStateOf(0f)
    val artwork: Dp get() = androidx.compose.ui.unit.lerp(expanded, 48.dp, progress)

    @Composable
    fun titleStyle(): TextStyle = androidx.compose.ui.text.lerp(
        MaterialTheme.typography.titleLarge, MaterialTheme.typography.titleMedium, progress,
    )

    private fun consume(dy: Float): Offset {
        val old = progress
        progress = (old - dy / rangePx).coerceIn(0f, 1f)
        return Offset(0f, (old - progress) * rangePx)
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0f) consume(available.y) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.y > 0f) consume(available.y) else Offset.Zero

    @Composable
    fun Secondary(content: @Composable () -> Unit) {
        if (progress >= 1f) return
        androidx.compose.foundation.layout.Column(
            Modifier.clipToBounds().layout { measurable, constraints ->
                val child = measurable.measure(constraints.copy(minHeight = 0))
                layout(child.width, (child.height * (1f - progress)).roundToInt()) {
                    child.placeRelative(0, 0)
                }
            }.graphicsLayer { alpha = 1f - progress },
        ) { content() }
    }
}

@Composable
internal fun rememberDetailHeader(id: String, expanded: Dp): DetailHeader {
    val range = with(LocalDensity.current) { (expanded - 48.dp + 16.dp).toPx() }
    return remember(id, range) { DetailHeader(expanded, range) }
}
