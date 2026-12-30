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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listen.samebeat.R
import com.listen.samebeat.data.model.SameBeatUiStyle
import com.listen.samebeat.ui.theme.LocalSameBeatTheme
import com.listen.samebeat.ui.theme.sameBeatAppBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Per-UI animated opening splash (~850–900ms total) matching the active [SameBeatUiStyle]:
 *  - Minimal Pro: pure #080808 matte black + crisp scale/fade of exact white interlocking logo.
 *  - Liquid Glass: deep slate-navy ambient glowing mesh + translucent frosted glass loop shimmer.
 *  - Midnight Aurora: #0A0F1D deep midnight navy + cyan-to-violet glowing aurora loop.
 *
 * Respects Android reduced-motion (`ANIMATOR_DURATION_SCALE == 0f`).
 */
@Composable
fun SameBeatSplashOverlay(
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val tokens = LocalSameBeatTheme.current
    val animationsEnabled = remember(context) { isSystemAnimatorEnabled(context) }

    val logoScale = remember { Animatable(if (animationsEnabled) 0.84f else 1f) }
    val logoAlpha = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val glowScale = remember { Animatable(0.76f) }
    val glowAlpha = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val titleOffsetY = remember { Animatable(if (animationsEnabled) 10f else 0f) }
    val overlayAlpha = remember { Animatable(1f) }

    LaunchedEffect(animationsEnabled, tokens.style) {
        if (!animationsEnabled) {
            delay(180L)
            onFinished()
            return@LaunchedEffect
        }

        val logoJob = launch {
            logoAlpha.animateTo(1f, animationSpec = tween(240, easing = FastOutSlowInEasing))
        }
        val scaleJob = launch {
            logoScale.animateTo(1f, animationSpec = tween(380, easing = FastOutSlowInEasing))
        }
        val glowJob = launch {
            if (tokens.style != SameBeatUiStyle.MINIMAL_PRO) {
                launch {
                    glowAlpha.animateTo(0.48f, animationSpec = tween(360, easing = FastOutSlowInEasing))
                    glowAlpha.animateTo(0.22f, animationSpec = tween(280, easing = FastOutSlowInEasing))
                }
                glowScale.animateTo(1.16f, animationSpec = tween(640, easing = FastOutSlowInEasing))
            }
        }

        delay(120L)
        val titleJob = launch {
            launch {
                titleAlpha.animateTo(1f, animationSpec = tween(280, easing = FastOutSlowInEasing))
            }
            titleOffsetY.animateTo(0f, animationSpec = tween(280, easing = FastOutSlowInEasing))
        }

        logoJob.join()
        scaleJob.join()
        titleJob.join()
        glowJob.join()

        delay(80L)
        overlayAlpha.animateTo(0f, animationSpec = tween(200, easing = FastOutSlowInEasing))
        onFinished()
    }

    val backdropModifier = when (tokens.style) {
        SameBeatUiStyle.MINIMAL_PRO -> Modifier.background(Color(0xFF080808))
        SameBeatUiStyle.LIQUID_GLASS -> Modifier.sameBeatAppBackdrop(tokens)
        SameBeatUiStyle.MIDNIGHT_AURORA -> Modifier.background(Color(0xFF0A0F1D))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(overlayAlpha.value)
            .then(backdropModifier),
        contentAlignment = Alignment.Center
    ) {
        when (tokens.style) {
            SameBeatUiStyle.MINIMAL_PRO -> {
                // Pure #080808 matte black — zero glow, zero gradient
            }

            SameBeatUiStyle.LIQUID_GLASS -> {
                Box(
                    modifier = Modifier
                        .size(260.dp)
                        .scale(glowScale.value)
                        .alpha(glowAlpha.value)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF38BDF8).copy(alpha = 0.50f),
                                    Color(0xFF2DD4BF).copy(alpha = 0.24f),
                                    Color(0xFFC4B5FD).copy(alpha = 0.16f),
                                    Color.Transparent
                                )
                            )
                        )
                )
            }

            SameBeatUiStyle.MIDNIGHT_AURORA -> {
                Box(
                    modifier = Modifier
                        .size(252.dp)
                        .scale(glowScale.value)
                        .alpha(glowAlpha.value)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF22D3EE).copy(alpha = 0.52f),
                                    Color(0xFF10B981).copy(alpha = 0.26f),
                                    Color(0xFFA78BFA).copy(alpha = 0.20f),
                                    Color.Transparent
                                )
                            )
                        )
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (tokens.style == SameBeatUiStyle.MINIMAL_PRO) {
                Image(
                    painter = painterResource(id = R.drawable.samebeat_minimal_logo),
                    contentDescription = "SameBeat",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(104.dp)
                        .scale(logoScale.value)
                        .alpha(logoAlpha.value)
                )
            } else {
                LiveSameBeatLogo(
                    state = LiveLogoState.PLAYING,
                    size = 112.dp,
                    showHaloRings = tokens.style == SameBeatUiStyle.MIDNIGHT_AURORA,
                    modifier = Modifier
                        .scale(logoScale.value)
                        .alpha(logoAlpha.value)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "SameBeat",
                color = if (tokens.style == SameBeatUiStyle.MINIMAL_PRO) Color.White else tokens.primaryText,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .offset(y = titleOffsetY.value.dp)
                    .alpha(titleAlpha.value)
            )

            if (tokens.style != SameBeatUiStyle.MINIMAL_PRO) {
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .width(44.dp)
                        .height(2.5.dp)
                        .alpha(titleAlpha.value * 0.9f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(tokens.auroraGradient)
                )
            }
        }
    }
}
