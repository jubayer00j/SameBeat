package com.listen.samebeat.ui.components

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.listen.samebeat.ui.theme.SameBeatColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class LiveLogoState {
    IDLE,
    BUFFERING,
    PLAYING
}

/**
 * Reusable pure-Compose Midnight Aurora woven double-waveform ring logo.
 *
 * - IDLE / Paused: calm breathing scale (0.97f..1.02f), soft ambient glow, slow ~18s rotation.
 * - BUFFERING: faster ~2.2s shimmer rotation with pulsing aurora glow.
 * - PLAYING: rhythmic ~0.8s wave pulse + layered outward-expanding aurora halo rings,
 *   settling smoothly back to IDLE when paused.
 * - Lifecycle-aware (pauses animations automatically in background) and respects Android's
 *   reduced-motion / animator duration scale (`ANIMATOR_DURATION_SCALE == 0f`).
 */
@Composable
fun LiveSameBeatLogo(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    isPlaying: Boolean = false,
    isBuffering: Boolean = false,
    showHaloRings: Boolean = true
) {
    val logoState = when {
        isBuffering -> LiveLogoState.BUFFERING
        isPlaying -> LiveLogoState.PLAYING
        else -> LiveLogoState.IDLE
    }
    LiveSameBeatLogo(
        state = logoState,
        size = size,
        showHaloRings = showHaloRings,
        modifier = modifier
    )
}

@Composable
fun LiveSameBeatLogo(
    state: LiveLogoState,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    showHaloRings: Boolean = true
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val animationsEnabled = remember(context) { isSystemAnimatorEnabled(context) }
    var isForeground by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isForeground = true
                Lifecycle.Event.ON_PAUSE -> isForeground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shouldAnimate = animationsEnabled && isForeground

    // Smoothly blend playing intensity (0f -> 1f) so pausing settles gracefully back to idle
    val playingIntensity by animateFloatAsState(
        targetValue = if (state == LiveLogoState.PLAYING && shouldAnimate) 1f else 0f,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "playingIntensity"
    )
    val bufferingIntensity by animateFloatAsState(
        targetValue = if (state == LiveLogoState.BUFFERING && shouldAnimate) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "bufferingIntensity"
    )

    if (!shouldAnimate) {
        // Static crisp woven-ring logo (reduced motion or backgrounded)
        StaticWovenAuroraRing(
            size = size,
            glowAlpha = if (state == LiveLogoState.PLAYING) 0.42f else 0.28f,
            modifier = modifier
        )
        return
    }

    val infiniteTransition = rememberInfiniteTransition(label = "liveSameBeatLogo")

    // Slow ambient rotation (~18s per loop) for idle/playing
    val slowRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 18_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "slowRotation"
    )

    // Faster shimmer rotation (~2.2s per loop) when buffering
    val bufferRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "bufferRotation"
    )

    // Calm idle breathing scale (0.97f -> 1.02f)
    val idleBreathScale by infiniteTransition.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.02f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3_200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "idleBreath"
    )

    // Rhythmic ~0.8s wave/heartbeat pulse for PLAYING state
    val beatPulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "beatPulse"
    )

    // Layered outward-expanding halo rings during PLAYING state (staggered 0f..1f)
    val haloProgressA by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "haloA"
    )
    val haloProgressB = (haloProgressA + 0.5f) % 1f

    // Reusable Path instances to avoid per-frame allocations inside Canvas
    val pathA = remember { Path() }
    val pathB = remember { Path() }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        // Outward-expanding aurora halo rings when PLAYING
        if (showHaloRings && playingIntensity > 0.01f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(this.size.width / 2f, this.size.height / 2f)
                val baseRadius = this.size.minDimension * 0.34f
                val maxExpand = this.size.minDimension * 0.16f

                drawHaloRing(
                    center = center,
                    radius = baseRadius + maxExpand * haloProgressA,
                    alpha = (1f - haloProgressA) * 0.42f * playingIntensity,
                    strokeWidth = (this.size.minDimension * 0.032f).coerceAtLeast(1.1f),
                    color = SameBeatColors.AuroraCyan
                )
                drawHaloRing(
                    center = center,
                    radius = baseRadius + maxExpand * haloProgressB,
                    alpha = (1f - haloProgressB) * 0.34f * playingIntensity,
                    strokeWidth = (this.size.minDimension * 0.026f).coerceAtLeast(1.0f),
                    color = SameBeatColors.AuroraLavender
                )
            }
        }

        // Main rotating + breathing woven double-waveform ring
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val activeScale = idleBreathScale +
                        (playingIntensity * (0.045f * beatPulse)) +
                        (bufferingIntensity * (0.025f * beatPulse))
                    scaleX = activeScale
                    scaleY = activeScale
                    rotationZ = if (state == LiveLogoState.BUFFERING) bufferRotation else slowRotation
                }
        ) {
            val dynamicWaveAmp = 0.055f + (playingIntensity * 0.032f * beatPulse) + (bufferingIntensity * 0.015f)
            val dynamicGlowAlpha = 0.28f + (playingIntensity * 0.20f * beatPulse) + (bufferingIntensity * 0.22f * beatPulse)
            val phaseShift = if (playingIntensity > 0.01f) beatPulse * 0.45f else 0f

            drawWovenAuroraRing(
                pathA = pathA,
                pathB = pathB,
                waveAmplitudeFraction = dynamicWaveAmp,
                glowAlpha = dynamicGlowAlpha,
                phaseShiftRad = phaseShift
            )
        }
    }
}

@Composable
private fun StaticWovenAuroraRing(
    size: Dp,
    glowAlpha: Float,
    modifier: Modifier = Modifier
) {
    val pathA = remember { Path() }
    val pathB = remember { Path() }
    Canvas(modifier = modifier.size(size)) {
        drawWovenAuroraRing(
            pathA = pathA,
            pathB = pathB,
            waveAmplitudeFraction = 0.055f,
            glowAlpha = glowAlpha,
            phaseShiftRad = 0f
        )
    }
}

private fun DrawScope.drawHaloRing(
    center: Offset,
    radius: Float,
    alpha: Float,
    strokeWidth: Float,
    color: Color
) {
    if (alpha <= 0.01f) return
    drawCircle(
        color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
        radius = radius,
        center = center,
        style = Stroke(width = strokeWidth)
    )
}

private fun DrawScope.drawWovenAuroraRing(
    pathA: Path,
    pathB: Path,
    waveAmplitudeFraction: Float,
    glowAlpha: Float,
    phaseShiftRad: Float
) {
    val minDim = size.minDimension
    if (minDim <= 0f) return
    val cx = size.width / 2f
    val cy = size.height / 2f
    val center = Offset(cx, cy)
    val baseRadius = minDim * 0.34f
    val waveAmp = minDim * waveAmplitudeFraction
    val strokeW = (minDim * 0.085f).coerceAtLeast(1.8f)

    // Soft ambient radial aurora glow behind the woven ring
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                SameBeatColors.AuroraCyan.copy(alpha = glowAlpha),
                SameBeatColors.AuroraEmerald.copy(alpha = glowAlpha * 0.55f),
                SameBeatColors.AuroraLavender.copy(alpha = glowAlpha * 0.25f),
                Color.Transparent
            ),
            center = center,
            radius = minDim * 0.50f
        ),
        radius = minDim * 0.50f,
        center = center
    )

    // Build two counter-phase braided waveform rings (3-lobe smooth harmonic weave)
    buildWaveformRingPath(
        path = pathA,
        cx = cx,
        cy = cy,
        baseRadius = baseRadius,
        amplitude = waveAmp,
        lobes = 3,
        phaseRad = phaseShiftRad
    )
    buildWaveformRingPath(
        path = pathB,
        cx = cx,
        cy = cy,
        baseRadius = baseRadius,
        amplitude = waveAmp,
        lobes = 3,
        phaseRad = (PI / 3.0).toFloat() - phaseShiftRad
    )

    val sweepBrushA = Brush.sweepGradient(
        colors = listOf(
            SameBeatColors.AuroraCyan,
            SameBeatColors.AuroraEmerald,
            SameBeatColors.AuroraLavender,
            SameBeatColors.AuroraCyan
        ),
        center = center
    )
    val sweepBrushB = Brush.sweepGradient(
        colors = listOf(
            SameBeatColors.AuroraLavender,
            SameBeatColors.AuroraCyan,
            SameBeatColors.AuroraEmerald,
            SameBeatColors.AuroraLavender
        ),
        center = center
    )

    val softGlowStroke = Stroke(width = strokeW * 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val mainStroke = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)

    // Soft bloom pass + crisp woven ribbon A
    drawPath(path = pathA, brush = sweepBrushA, alpha = 0.26f, style = softGlowStroke)
    drawPath(path = pathA, brush = sweepBrushA, alpha = 0.96f, style = mainStroke)

    // Soft bloom pass + crisp woven ribbon B
    drawPath(path = pathB, brush = sweepBrushB, alpha = 0.24f, style = softGlowStroke)
    drawPath(path = pathB, brush = sweepBrushB, alpha = 0.92f, style = mainStroke)
}

private fun buildWaveformRingPath(
    path: Path,
    cx: Float,
    cy: Float,
    baseRadius: Float,
    amplitude: Float,
    lobes: Int,
    phaseRad: Float
) {
    path.reset()
    val steps = 60
    val twoPi = (2.0 * PI).toFloat()
    for (i in 0..steps) {
        val theta = (i.toFloat() / steps.toFloat()) * twoPi
        val r = baseRadius + amplitude * sin(lobes * theta + phaseRad)
        val x = cx + r * cos(theta)
        val y = cy + r * sin(theta)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
}

internal fun isSystemAnimatorEnabled(context: Context): Boolean {
    return runCatching {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        scale > 0f
    }.getOrDefault(true)
}
