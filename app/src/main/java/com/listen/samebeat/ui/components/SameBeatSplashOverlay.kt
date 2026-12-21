package com.listen.samebeat.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listen.samebeat.R
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Fast, OLED-native Midnight Aurora opening transition (~900ms total).
 * Hands off seamlessly from Android 12+ SplashScreen and provides the same
 * polished launch experience on Android 8.1 through Android 15+.
 */
@Composable
fun SameBeatSplashOverlay(
    onFinished: () -> Unit
) {
    val logoScale = remember { Animatable(0.84f) }
    val logoAlpha = remember { Animatable(0f) }
    val glowScale = remember { Animatable(0.76f) }
    val glowAlpha = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val titleOffsetY = remember { Animatable(12f) }
    val overlayAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        // Phase 1: Woven-ring scale-in + radial aurora pulse
        val logoJob = launch {
            logoAlpha.animateTo(1f, animationSpec = tween(240, easing = FastOutSlowInEasing))
        }
        val scaleJob = launch {
            logoScale.animateTo(1f, animationSpec = tween(420, easing = FastOutSlowInEasing))
        }
        val glowJob = launch {
            launch {
                glowAlpha.animateTo(0.48f, animationSpec = tween(380, easing = FastOutSlowInEasing))
                glowAlpha.animateTo(0.24f, animationSpec = tween(300, easing = FastOutSlowInEasing))
            }
            glowScale.animateTo(1.14f, animationSpec = tween(680, easing = FastOutSlowInEasing))
        }

        // Phase 2: Crisp wordmark rise & fade-in
        delay(130L)
        val titleJob = launch {
            launch {
                titleAlpha.animateTo(1f, animationSpec = tween(300, easing = FastOutSlowInEasing))
            }
            titleOffsetY.animateTo(0f, animationSpec = tween(300, easing = FastOutSlowInEasing))
        }

        logoJob.join()
        scaleJob.join()
        titleJob.join()
        glowJob.join()

        // Brief settle, then fade cleanly straight into Home (~900ms total)
        delay(80L)
        overlayAlpha.animateTo(0f, animationSpec = tween(210, easing = FastOutSlowInEasing))
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(overlayAlpha.value)
            .background(SameBeatColors.Background),
        contentAlignment = Alignment.Center
    ) {
        // Subtle radial Midnight Aurora glow pulse behind the woven-ring mark
        Box(
            modifier = Modifier
                .size(240.dp)
                .scale(glowScale.value)
                .alpha(glowAlpha.value)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            SameBeatColors.AuroraCyan.copy(alpha = 0.55f),
                            SameBeatColors.AuroraEmerald.copy(alpha = 0.28f),
                            SameBeatColors.AuroraLavender.copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.samebeat_logo),
                contentDescription = "SameBeat",
                modifier = Modifier
                    .size(104.dp)
                    .scale(logoScale.value)
                    .alpha(logoAlpha.value)
                    .clip(RoundedCornerShape(26.dp))
            )

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "SameBeat",
                color = SameBeatColors.PrimaryText,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .offset(y = titleOffsetY.value.dp)
                    .alpha(titleAlpha.value)
            )

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(2.5.dp)
                    .alpha(titleAlpha.value * 0.9f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SameBeatColors.AuroraGradient)
            )
        }
    }
}
