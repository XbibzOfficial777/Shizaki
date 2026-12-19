package moe.shizuku.manager.ui.component

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.shizuku.manager.R

/**
 * Brief animated intro over the already-composed UI.
 *
 * The content underneath is composed and usable immediately; this overlay
 * only plays a ~450 ms icon scale/fade inside a liquid-glass bubble and
 * then removes itself. It never blocks input longer than that, and it is
 * skipped entirely when the system animator duration scale is 0
 * (reduced motion / animations off).
 */
@Composable
internal fun SplashIntro() {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
    var visible by remember { mutableStateOf(!reducedMotion) }
    if (!visible) return

    val dark = isSystemInDarkTheme()
    val progress = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        launch {
            progress.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        }
        delay(300)
        fade.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        visible = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade.value }
            .background(if (dark) Color(0xFF141114) else Color(0xFFFFF8F5)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(112.dp)
                    .graphicsLayer {
                        val scale = 0.82f + 0.18f * progress.value
                        scaleX = scale
                        scaleY = scale
                        // Gentle float, mirroring docs/logo.svg.
                        translationY = -8f * progress.value * (1f - progress.value) * 4f
                        alpha = progress.value
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = if (dark) 0.14f else 0.55f),
                                Color(0xFFD81F3E).copy(alpha = 0.18f)
                            )
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.8f),
                                Color(0xFFD81F3E).copy(alpha = 0.35f)
                            )
                        ),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                // Sheen sweep across the bubble, mirroring docs/logo.svg.
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = (progress.value * 2f - 1f) * size.width
                            rotationZ = 18f
                        }
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.35f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Image(
                    painter = painterResource(R.mipmap.ic_launcher),
                    contentDescription = null,
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape)
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.app_name),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = if (dark) Color.White else Color(0xFF1C1B1F),
                modifier = Modifier.graphicsLayer { alpha = progress.value }
            )
        }
    }
}
