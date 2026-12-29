package app.clingy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.launch

private val CatFur = Color(0xFF1D1A1C)
private val DogFur = Color(0xFFFFF4E4)
private val CatLash = Color(0xFFFFF3DE)
private val DogLash = Color(0xFF241E1C)
private val CoralHeart = Color(0xFFF35439)

private data class EyeSpec(
    val cx: Float,
    val cy: Float,
    val rx: Float,
    val ry: Float,
    val degrees: Float,
    val cat: Boolean
)

// Normalized eye centers inside hug_duo.png (540x512, crop of assets/hug.png 216..1296 x 0..1024).
private val CatEyes = listOf(
    EyeSpec(cx = 0.312f, cy = 0.362f, rx = 0.068f, ry = 0.030f, degrees = -7f, cat = true),
    EyeSpec(cx = 0.456f, cy = 0.344f, rx = 0.052f, ry = 0.030f, degrees = -8f, cat = true)
)

private val DogEyes = listOf(
    EyeSpec(cx = 0.586f, cy = 0.335f, rx = 0.060f, ry = 0.031f, degrees = 14f, cat = false),
    EyeSpec(cx = 0.716f, cy = 0.358f, rx = 0.062f, ry = 0.032f, degrees = 12f, cat = false)
)

private fun blinkAmount(timeMs: Long, offsetMs: Long): Float {
    val phase = ((timeMs + offsetMs) % 7100L).toFloat()
    val distance = min(abs(phase - 1750f), abs(phase - 5120f))
    return (1f - distance / 115f).coerceIn(0f, 1f)
}

@Composable
fun DuoScene(
    modifier: Modifier = Modifier,
    onHug: () -> Unit = {}
) {
    val reducedMotion = rememberReducedMotion()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    val hugProgress = remember { Animatable(0f) }

    LaunchedEffect(lifecycle, reducedMotion) {
        if (reducedMotion) {
            elapsedMs = 0L
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val startNanos = withFrameNanos { it }
            while (true) {
                withFrameNanos { now ->
                    elapsedMs = (now - startNanos) / 1_000_000L
                }
            }
        }
    }

    val hugWave = sin(PI * hugProgress.value.toDouble()).toFloat().let { it * it }
    val breathWave = if (reducedMotion) 0f else (1f - cos(elapsedMs / 1000.0 * PI * 0.5)).toFloat() * 0.5f
    val catBlink = if (reducedMotion) 0f else maxOf(blinkAmount(elapsedMs, 0L), hugWave)
    val dogBlink = if (reducedMotion) 0f else maxOf(blinkAmount(elapsedMs, 620L), hugWave)

    val squeezeX = 1f - 0.045f * hugWave
    val squeezeY = 1f + 0.012f * breathWave + 0.032f * hugWave
    val bobY = -2.2f * breathWave - 5.5f * hugWave
    val tilt = if (reducedMotion) 0f else sin(elapsedMs / 1600.0).toFloat() * 0.8f

    val tapDesc = stringResource(R.string.hug_action_desc)
    Box(
        modifier = modifier
            .aspectRatio(540f / 512f)
            .pressScale(interactionSource, reducedMotion = reducedMotion, targetScale = 0.96f)
            .semantics { contentDescription = tapDesc }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onHug()
                if (!reducedMotion) {
                    scope.launch {
                        hugProgress.snapTo(0f)
                        hugProgress.animateTo(1f, animationSpec = tween(durationMillis = 1200))
                    }
                }
            }
            .graphicsLayer {
                scaleX = squeezeX
                scaleY = squeezeY
                translationY = bobY
                rotationZ = tilt
            }
    ) {
        Image(
            painter = painterResource(R.drawable.hug_duo),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        if (!reducedMotion && (catBlink > 0.01f || dogBlink > 0.01f || hugWave > 0.01f)) {
            Canvas(Modifier.fillMaxSize()) {
                if (catBlink > 0.01f) CatEyes.forEach { drawEyelid(it, catBlink) }
                if (dogBlink > 0.01f) DogEyes.forEach { drawEyelid(it, dogBlink) }
                if (hugWave > 0.02f) drawFloatingHeart(hugWave)
            }
        }
    }
}

private fun DrawScope.drawEyelid(eye: EyeSpec, amount: Float) {
    val cx = eye.cx * size.width
    val cy = eye.cy * size.height
    val rx = eye.rx * size.width
    val ry = eye.ry * size.height
    val fur = if (eye.cat) CatFur else DogFur
    val lash = if (eye.cat) CatLash else DogLash

    rotate(degrees = eye.degrees, pivot = Offset(cx, cy)) {
        val coverHeight = (ry * 2.15f) * amount.coerceIn(0f, 1f)
        drawOval(
            color = fur,
            topLeft = Offset(cx - rx * 1.06f, cy - ry * 1.08f),
            size = Size(rx * 2.12f, coverHeight)
        )
        if (amount > 0.58f) {
            val strokePath = Path().apply {
                moveTo(cx - rx * 0.78f, cy + ry * 0.1f)
                quadraticTo(cx, cy + ry * 0.95f, cx + rx * 0.78f, cy + ry * 0.05f)
            }
            drawPath(
                path = strokePath,
                color = lash,
                style = Stroke(width = size.width * 0.011f, cap = StrokeCap.Round)
            )
        }
    }
}

private fun DrawScope.drawFloatingHeart(wave: Float) {
    val cx = size.width * 0.54f
    val cy = size.height * (0.09f - 0.07f * wave)
    val s = size.width * (0.030f + 0.025f * wave)
    val alpha = (wave * 1.3f).coerceIn(0f, 1f)
    translate(left = cx, top = cy) {
        val heart = Path().apply {
            moveTo(0f, s * 0.9f)
            cubicTo(-s * 1.4f, -s * 0.1f, -s * 0.8f, -s * 1.25f, 0f, -s * 0.35f)
            cubicTo(s * 0.8f, -s * 1.25f, s * 1.4f, -s * 0.1f, 0f, s * 0.9f)
            close()
        }
        drawPath(heart, color = CoralHeart.copy(alpha = alpha * 0.85f))
    }
}
