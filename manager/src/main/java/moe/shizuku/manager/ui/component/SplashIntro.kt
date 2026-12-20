package moe.shizuku.manager.ui.component

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
 * Brief animated intro over the already-composed UI, continuing the system
 * splash: the full Shizaki logo (docs/logo.svg geometry, regenerated as
 * splash_logo with transparent padding so nothing is cropped) floats in
 * with a sheen sweep and a soft blink-like settle, mirroring the SVG's
 * badgeFloat / sheenSweep / eyeBlink. It never blocks input longer than
 * 300 ms in total and is skipped when animations are off (reduced motion).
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
            progress.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
        }
        delay(200)
        fade.animateTo(0f, tween(100, easing = FastOutSlowInEasing))
        visible = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade.value }
            .background(if (dark) Color(0xFF0D1117) else Color(0xFFFFF8F5)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(168.dp)
                    .graphicsLayer {
                        val p = progress.value
                        val scale = 0.86f + 0.14f * p
                        scaleX = scale
                        // Soft blink-like dip near the end of the settle.
                        val blink = if (p in 0.72f..0.9f) {
                            1f - 0.05f * kotlin.math.sin((p - 0.72f) / 0.18f * Math.PI).toFloat()
                        } else 1f
                        scaleY = scale * blink
                        // Gentle float up then settle, like badgeFloat.
                        translationY = -10f * p * (1f - p) * 4f
                        alpha = p
                    },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.splash_logo),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
                // Sheen sweep clipped to the badge circle (badge is 88% of
                // the padded logo asset), like sheenSweep in the SVG.
                Box(
                    Modifier
                        .size(148.dp)
                        .clip(CircleShape)
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = (progress.value * 2.2f - 1.1f) * size.width
                                rotationZ = 18f
                            }
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = 0.28f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.app_name),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = if (dark) Color.White else Color(0xFF1C1B1F),
                modifier = Modifier.graphicsLayer { alpha = progress.value }
            )
        }
    }
}
