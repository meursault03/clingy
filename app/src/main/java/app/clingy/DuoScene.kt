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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Exact palette sampled from app/src/main/res/drawable-nodpi/hug_duo.png (540x512).
object DuoPalette {
    val CatFur = Color(0xFF1C1815)
    val DogFur = Color(0xFFFBE4C5)
    val CatLash = Color(0xFFFCEAD2)
    val DogLash = Color(0xFF1B1613)
    val CoralHeart = Color(0xFFEF351C)
    val ScarfRed = Color(0xFFF23A21)
}

// Clean grain-matched fur source rectangles inside hug_duo.png (540x512).
private val CatFurPatchOffset = IntOffset(185, 125)
private val DogFurPatchOffset = IntOffset(330, 115)
private val FurPatchSize = IntSize(44, 30)

private data class EyeSpec(
    val cx: Float,
    val cy: Float,
    val rx: Float,
    val ry: Float,
    val degrees: Float,
    val cat: Boolean
)

// Normalized eye centers inside hug_duo.png (540x512).
private val CatEyes = listOf(
    EyeSpec(cx = 0.312f, cy = 0.362f, rx = 0.068f, ry = 0.030f, degrees = -7f, cat = true),
    EyeSpec(cx = 0.456f, cy = 0.344f, rx = 0.052f, ry = 0.030f, degrees = -8f, cat = true)
)

private val DogEyes = listOf(
    EyeSpec(cx = 0.586f, cy = 0.335f, rx = 0.060f, ry = 0.031f, degrees = 14f, cat = false),
    EyeSpec(cx = 0.716f, cy = 0.358f, rx = 0.062f, ry = 0.032f, degrees = 12f, cat = false)
)

private suspend fun runBlink(anim: Animatable<Float, *>) {
    anim.animateTo(1f, animationSpec = tween(durationMillis = 95))
    delay(35L)
    anim.animateTo(0f, animationSpec = tween(durationMillis = 125))
}

@Composable
fun DuoScene(
    modifier: Modifier = Modifier,
    onHug: () -> Unit = {},
    blinkOverride: Float? = null
) {
    val reducedMotion = rememberReducedMotion()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val duoBitmap = ImageBitmap.imageResource(R.drawable.hug_duo)

    val catBlink = remember { Animatable(0f) }
    val dogBlink = remember { Animatable(0f) }
    val hugLid = remember { Animatable(0f) }
    val heartProgress = remember { Animatable(0f) }
    var hugJob by remember { mutableStateOf<Job?>(null) }

    // Event-driven irregular blinking: zero frame work during static pauses.
    // Automatically suspended when lifecycle leaves RESUMED or when reduced motion is enabled.
    LaunchedEffect(lifecycle, reducedMotion, blinkOverride) {
        if (reducedMotion || blinkOverride != null) {
            catBlink.snapTo(0f)
            dogBlink.snapTo(0f)
            hugLid.snapTo(0f)
            heartProgress.snapTo(0f)
            return@LaunchedEffect
        }
        try {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                coroutineScope {
                    launch {
                        // Independent irregular cat blink rhythm with occasional double-blink.
                        delay(Random.nextLong(900L, 2100L))
                        while (true) {
                            runBlink(catBlink)
                            if (Random.nextFloat() < 0.22f) {
                                delay(220L)
                                runBlink(catBlink)
                            }
                            delay(Random.nextLong(2600L, 6400L))
                        }
                    }
                    launch {
                        // Independent staggered dog blink rhythm so the pair never blinks mechanically together.
                        delay(Random.nextLong(1700L, 3400L))
                        while (true) {
                            runBlink(dogBlink)
                            if (Random.nextFloat() < 0.18f) {
                                delay(240L)
                                runBlink(dogBlink)
                            }
                            delay(Random.nextLong(3000L, 6800L))
                        }
                    }
                }
            }
        } finally {
            catBlink.snapTo(0f)
            dogBlink.snapTo(0f)
            hugLid.snapTo(0f)
            heartProgress.snapTo(0f)
        }
    }

    val effectiveCatBlink = blinkOverride?.coerceIn(0f, 1f) ?: if (reducedMotion) 0f else maxOf(catBlink.value, hugLid.value)
    val effectiveDogBlink = blinkOverride?.coerceIn(0f, 1f) ?: if (reducedMotion) 0f else maxOf(dogBlink.value, hugLid.value)
    val heartWave = if (reducedMotion || blinkOverride != null) 0f else heartProgress.value

    val tapDesc = stringResource(R.string.hug_action_desc)
    Box(
        modifier = modifier
            .aspectRatio(540f / 512f)
            .pressScale(interactionSource, reducedMotion = reducedMotion, targetScale = 0.97f)
            .semantics { contentDescription = tapDesc }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onHug()
                if (!reducedMotion) {
                    hugJob?.cancel()
                    hugJob = scope.launch {
                        hugLid.snapTo(0f)
                        heartProgress.snapTo(0f)
                        coroutineScope {
                            launch {
                                hugLid.animateTo(1f, tween(130))
                                delay(430L)
                                hugLid.animateTo(0f, tween(210))
                            }
                            launch {
                                heartProgress.animateTo(1f, tween(980))
                                heartProgress.snapTo(0f)
                            }
                        }
                    }
                }
            }
    ) {
        // Static restrained pose: zero whole-image squeezing, floating, or rocking.
        // Preserves all 4 cat whiskers and mouthless expression from hug_duo.png.
        Image(
            painter = painterResource(R.drawable.hug_duo),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        if ((blinkOverride != null || !reducedMotion) && (effectiveCatBlink > 0.01f || effectiveDogBlink > 0.01f || heartWave > 0.01f)) {
            Canvas(Modifier.fillMaxSize()) {
                if (effectiveCatBlink > 0.01f) {
                    CatEyes.forEach { drawTexturedEyelid(duoBitmap, it, effectiveCatBlink) }
                }
                if (effectiveDogBlink > 0.01f) {
                    DogEyes.forEach { drawTexturedEyelid(duoBitmap, it, effectiveDogBlink) }
                }
                if (heartWave > 0.01f && heartWave < 0.99f) {
                    drawRestrainedHeart(heartWave)
                }
            }
        }
    }
}

private fun DrawScope.drawTexturedEyelid(
    duoBitmap: ImageBitmap,
    eye: EyeSpec,
    amount: Float
) {
    val cx = eye.cx * size.width
    val cy = eye.cy * size.height
    val rx = eye.rx * size.width
    val ry = eye.ry * size.height
    val clamped = amount.coerceIn(0f, 1f)
    val coverHeight = (ry * 2.15f) * clamped
    val left = cx - rx * 1.08f
    val top = cy - ry * 1.10f
    val width = rx * 2.16f
    val patchOffset = if (eye.cat) CatFurPatchOffset else DogFurPatchOffset
    val fallback = if (eye.cat) DuoPalette.CatFur else DuoPalette.DogFur
    val lash = if (eye.cat) DuoPalette.CatLash else DuoPalette.DogLash

    rotate(degrees = eye.degrees, pivot = Offset(cx, cy)) {
        val clip = Path().apply {
            addOval(Rect(offset = Offset(left, top), size = Size(width, coverHeight)))
        }
        clipPath(clip) {
            drawRect(color = fallback, topLeft = Offset(left, top), size = Size(width, coverHeight))
            drawImage(
                image = duoBitmap,
                srcOffset = patchOffset,
                srcSize = FurPatchSize,
                dstOffset = IntOffset(left.toInt(), top.toInt()),
                dstSize = IntSize(width.toInt().coerceAtLeast(1), (ry * 2.2f).toInt().coerceAtLeast(1))
            )
        }
        if (clamped > 0.58f) {
            val strokePath = Path().apply {
                moveTo(cx - rx * 0.78f, cy + ry * 0.08f)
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

private fun DrawScope.drawRestrainedHeart(progress: Float) {
    // Gentle rise and smooth fade-in/out using triangle-like bell curve.
    val visibility = when {
        progress < 0.2f -> progress / 0.2f
        progress > 0.7f -> (1f - progress) / 0.3f
        else -> 1f
    }.coerceIn(0f, 1f)
    val cx = size.width * 0.54f
    val cy = size.height * (0.11f - 0.07f * progress)
    val s = size.width * (0.032f + 0.016f * visibility)
    translate(left = cx, top = cy) {
        val heart = Path().apply {
            moveTo(0f, s * 0.9f)
            cubicTo(-s * 1.4f, -s * 0.1f, -s * 0.8f, -s * 1.25f, 0f, -s * 0.35f)
            cubicTo(s * 0.8f, -s * 1.25f, s * 1.4f, -s * 0.1f, 0f, s * 0.9f)
            close()
        }
        drawPath(heart, color = DuoPalette.CoralHeart.copy(alpha = visibility * 0.9f))
    }
}
