package moe.shizuku.manager.ui.component

import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.ui.theme.LocalAmoledTheme
import moe.shizuku.manager.ui.theme.LocalLiquidGlass

/**
 * Performance-first Liquid Glass surface treatment.
 *
 * No backdrop sampling, RenderEffect blur or AGSL anywhere: recording the pager into a
 * GraphicsLayer and blurring it per frame was the main jank source on mid-range GPUs.
 * The glass read comes from cheap, cached drawing only: a layered translucent gradient
 * (white specular top, crimson-tinted depth), a diagonal sheen and a hairline rim.
 * Everything is remembered / drawWithCache, so scrolling allocates nothing per frame.
 */
@Composable
fun Modifier.liquidGlass(shape: Shape): Modifier {
    val colors = MaterialTheme.colorScheme
    // Plain style: an opaque surface with a hairline outline, no sheen or rim light.
    if (!LocalLiquidGlass.current) {
        return this.border(1.dp, colors.outlineVariant, shape)
    }
    val amoled = LocalAmoledTheme.current
    val rim = remember(colors, amoled) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (amoled) 0.60f else 0.85f),
            0.45f to colors.outlineVariant.copy(alpha = 0.35f),
            1f to colors.outlineVariant.copy(alpha = if (amoled) 0.9f else 0.55f)
        )
    }
    return this
        .border(1.dp, rim, shape)
        .drawWithCache {
            val fill = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.20f),
                0.38f to lerp(colors.surfaceContainerHigh, colors.primary, 0.07f)
                    .copy(alpha = 0.72f),
                1f to colors.surfaceContainer.copy(alpha = 0.88f)
            )
            val sheen = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.20f),
                    Color.White.copy(alpha = 0.04f),
                    Color.Transparent
                ),
                start = Offset.Zero,
                end = Offset(size.width * 0.7f, size.height)
            )
            onDrawBehind {
                drawRect(brush = fill)
                drawRect(brush = sheen)
            }
            onDrawWithContent {
                drawContent()
                // Specular line along the top edge, like light catching curved glass.
                drawLine(
                    color = Color.White.copy(alpha = 0.45f),
                    start = Offset(size.width * 0.08f, 1.5f),
                    end = Offset(size.width * 0.92f, 1.5f),
                    strokeWidth = 2f
                )
            }
        }
}

/** Base tint under the glass gradient; kept fairly opaque so text contrast holds. */
@Composable
fun liquidGlassContainerColor(): Color {
    val colors = MaterialTheme.colorScheme
    if (!LocalLiquidGlass.current) return colors.surfaceContainer
    return remember(colors) {
        lerp(colors.surfaceContainerHigh, colors.primary, 0.05f).copy(alpha = 0.90f)
    }
}
