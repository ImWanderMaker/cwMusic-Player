package kr.ai.cw.music.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.*

// Original 24-unit symbols. Tint is resolved at composition time, including custom accents.
internal enum class Mark(val data: String, val filled: Boolean = false) {
    Home("M3 10 L12 2 L21 10 V21 H15 V14 H9 V21 H3 Z"),
    Search("M18 10 A8 8 0 1 1 2 10 A8 8 0 1 1 18 10 M16 16 L22 22"),
    Library("M3 3 V21 M8 3 V21 M13 3 V21 M16 3 L21 21"),
    Playlist("M2 5 H17 M2 10 H13 M2 15 H10 M18 9 V18 A3 3 0 1 1 15 15 H18 M18 9 L22 10"),
    Download("M9 2 H15 C19.5 2 22 4.5 22 9 V15 C22 19.5 19.5 22 15 22 H9 C4.5 22 2 19.5 2 15 V9 C2 4.5 4.5 2 9 2 Z M12 7 V16 M8.5 12.5 L12 16 L15.5 12.5"),
    SavedArrow("M12 5 V18 M6 12 L12 18 L18 12"),
    Clear("M6 6 L18 18 M18 6 L6 18"),
    Song("M8 17 V5 L21 2 V14 M8 17 A3.2 3.2 0 1 1 5 14 H8 M21 14 A3.2 3.2 0 1 1 18 11 H21"),
    Artist("M17 7 A5 5 0 1 1 7 7 A5 5 0 1 1 17 7 M3 21 C3 12 21 12 21 21"),
    Artists("M13 8 A4 4 0 1 1 5 8 A4 4 0 1 1 13 8 M2 20 C2 13 16 13 16 20 M16 4 Q23 8 16 12 M18 15 Q22 16 22 20"),
    Record("M22 12 A10 10 0 1 1 2 12 A10 10 0 1 1 22 12 M15 12 A3 3 0 1 1 9 12 A3 3 0 1 1 15 12 M6 11 Q7 7 11 6 M18 13 Q17 17 13 18"),
    Genre("M3 4 H11 L22 15 L14 23 L3 12 Z M7 8 L8 9"),
    Calendar("M3 5 H21 V21 H3 Z M3 10 H21 M8 3 V7 M16 3 V7 M8 15 H9 M14 15 H15"),
    Heart("M12 21 L3 12 C-2 4 7 0 12 6 C17 0 26 4 21 12 Z"),
    Clock("M22 12 A10 10 0 1 1 2 12 A10 10 0 1 1 22 12 M12 6 V12 L16 15"),
    Star("M12 2 L15 9 L22 9 L17 14 L18 21 L12 17 L6 21 L7 14 L2 9 L9 9 Z"),
    Next("M4 4 L17 12 L4 20 Z M17 4 H20 V20 H17 Z",true),
    Previous("M20 4 L7 12 L20 20 Z M4 4 H7 V20 H4 Z",true),
    Play("M6 3 L21 12 L6 21 Z",true),
    Pause("M5 4 H10 V20 H5 Z M14 4 H19 V20 H14 Z",true),
    Shuffle("M2 6 H5 C11 6 12 18 18 18 H22 M19 15 L22 18 L19 21 M2 18 H5 Q8 18 10 15 M14 9 Q16 6 18 6 H22 M19 3 L22 6 L19 9"),
    Repeat("M3 12 V9 Q3 6 6 6 H20 M17 3 L20 6 L17 9 M21 12 V15 Q21 18 18 18 H4 M7 15 L4 18 L7 21"),
    Queue("M2 5 H22 M2 12 H13 M2 19 H13 M17 10 L22 14 L17 18 Z"),
    Volume("M2 9 H6 L12 4 V20 L6 15 H2 Z M16 8 Q20 12 16 16 M19 5 Q26 12 19 19"),
    Down("M4 9 L12 17 L20 9"),
    Right("M9 5 L16 12 L9 19"),
    Offline("M3 3 L21 21 M8 8 C4 8 2 10 2 13 C2 16 4 18 7 18 H14 M10 5 C14 3 18 6 18 10 C22 10 23 14 21 16"),
    More("M12 4 V4.4 M12 12 V12.4 M12 19.6 V20"),
    Plus("M4 12 H20 M12 4 V20"),
    Gear("M10 2 H14 L15 5 L18 5 L21 8 L19 11 V13 L21 16 L18 19 H15 L14 22 H10 L9 19 H6 L3 16 L5 13 V11 L3 8 L6 5 H9 Z M15.5 12 A3.5 3.5 0 1 1 8.5 12 A3.5 3.5 0 1 1 15.5 12"),
    Back("M21 12 H3 M11 4 L3 12 L11 20"),
    FontLess("M2 19 L8 5 L14 19 M4 14 H12 M15 10 H22"),
    FontMore("M2 19 L8 5 L14 19 M4 14 H12 M15 10 H22 M18.5 6.5 V13.5"),
    Earlier("M11 7 L5 12 L11 17 M19 7 L13 12 L19 17 M2 5 V19"),
    Later("M5 7 L11 12 L5 17 M13 7 L19 12 L13 17 M22 5 V19"),
    Expand("M3 9 V3 H9 M15 3 H21 V9 M21 15 V21 H15 M9 21 H3 V15"),
    Collapse("M3 9 H9 V3 M15 3 V9 H21 M21 15 H15 V21 M9 21 V15 H3"),
    Refresh("M21 10 A9 9 0 1 0 20 16 M21 4 V10 H15"),
    Hide("M3 3 L21 21 M10 5 Q17 3 22 12 L19 16 M5 8 L2 12 Q8 21 16 18 M9 10 Q8 16 14 15"),
    Sort("M3 5 H14 M3 11 H11 M3 17 H8 M18 4 V20 M14 16 L18 20 L22 16"),
    Group("M3 3 H10 V10 H3 Z M14 3 H21 V10 H14 Z M3 14 H10 V21 H3 Z M14 14 H21 V21 H14 Z"),
    Alert("M12 3 L22 21 H2 Z M12 10 V14 M12 17 V17.2")
}

@Composable
internal fun Glyph(
    mark: Mark, label: String? = null, color: Color = LocalContentColor.current,
    size: Dp = 23.dp, modifier: Modifier = Modifier, solid: Boolean = false,
) {
    val path = remember(mark) { PathParser().parsePathString(mark.data).toPath() }
    val paint: DrawScope.() -> Unit = {
        scale(this.size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = if (solid || mark.filled) Fill else
                Stroke(if (mark == Mark.More) 3f else 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    val bounds = modifier.size(size)
    if (label == null) Canvas(bounds, onDraw = paint)
    else Canvas(bounds, contentDescription = label, onDraw = paint)
}

@Composable
internal fun DeckButton(
    mark: Mark, label: String, active: Boolean = false, enabled: Boolean = true,
    big: Boolean = false, badge: String? = null, loading: Boolean = false, click: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        !enabled -> colors.onSurface.copy(alpha = .38f)
        big -> colors.onPrimary
        active -> colors.primary
        else -> colors.onSurface
    }
    IconButton(
        onClick = click, enabled = enabled,
        modifier = if (big) Modifier.size(58.dp).background(colors.primary, CircleShape) else Modifier,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (loading) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(if (big) 38.dp else 28.dp), color = tint, strokeWidth = 2.dp,
                )
                Glyph(Mark.Pause, label, tint, if (big) 22.dp else 16.dp)
            } else {
                Glyph(mark, label, tint, if (big) 28.dp else 23.dp, solid = mark == Mark.Heart && active)
            }
            if (badge != null) Text(badge, color = tint, style = MaterialTheme.typography.labelSmall)
        }
    }
}

// A fixed light source over the rotating label. Cache the radial and angular
// shaders independently of the playhead so position updates do not rebuild them.
@Composable
internal fun VinylSurface(modifier: Modifier = Modifier) {
    Box(modifier.shadow(9.dp, CircleShape, clip = false).drawWithCache {
        val r = size.minDimension / 2f
        val stops = (0..180).map { i ->
            val theta = (i * 2.0 - 46.0) * PI / 180.0
            val a = abs(cos(theta))
            val b = abs(sin(theta + .18))
            val light = (22 * a.pow(8) + 78 * a.pow(78) + 46 * b.pow(26)).toInt()
            Color(11 + light, 11 + light, 16 + light)
        }
        val sheen = Brush.sweepGradient(stops)
        val falloff = Brush.radialGradient(
            0f to Color.Black, .455f to Color.Black, .50f to Color(0x77000000),
            .72f to Color(0x18000000), .93f to Color.Transparent,
            .988f to Color(0x88000000), 1f to Color(0xFF09090B), radius = r,
        )
        onDrawBehind {
            drawCircle(sheen, r)
            for (i in 0..108) {
                val alpha = if (i % 23 == 0) .30f else .06f + ((i * 37) % 17) * .007f
                val groove = r * (.974f - i * .00465f)
                drawCircle(Color.Black.copy(alpha = alpha), groove, style = Stroke(r * .0025f))
                drawCircle(Color.White.copy(alpha = .028f), groove - r * .002f, style = Stroke(r * .0013f))
            }
            drawCircle(falloff, r)
            drawCircle(Color.White.copy(alpha = .18f), r * .993f, style = Stroke(r * .004f))
            drawCircle(Color(0xFF08080A), r * .465f)
            drawCircle(Color.White.copy(alpha = .11f), r * .46f, style = Stroke(r * .003f))
        }
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeckSlider(
    value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
    Slider(
        value = value, onValueChange = onValueChange, modifier = modifier,
        onValueChangeFinished = onValueChangeFinished,
        thumb = { Box(Modifier.size(13.dp).background(accent, CircleShape)) },
        track = {
            Box(Modifier.fillMaxWidth().height(2.dp).background(inactive, CircleShape)) {
                Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(2.dp).background(accent, CircleShape))
            }
        },
    )
}
