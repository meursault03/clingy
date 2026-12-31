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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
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
private val CatFurPatchOffset = IntOffset(180, 134)
private val DogFurPatchOffset = IntOffset(335, 111)
private val FurPatchSize = IntSize(54, 29)

// Trace the ink, including the tilted upper edges, in the original 540 × 512 artwork.
private class Eye(
    val left: Float, val top: Float, val right: Float, val end: Float, val depth: Float,
    val cat: Boolean, val outline: Path
)

private val eyes = listOf(
    Eye(132f, 180f, 203f, 168f, 26f, true, Path().apply {
        moveTo(127f, 178f)
        lineTo(208f, 165f)
        cubicTo(211f, 201f, 130f, 217f, 127f, 178f)
        close()
    }),
    Eye(222f, 166f, 276f, 155f, 21f, true, Path().apply {
        moveTo(217f, 163f)
        lineTo(280f, 152f)
        cubicTo(288f, 185f, 222f, 199f, 217f, 163f)
        close()
    }),
    Eye(293f, 149f, 342f, 162f, 20f, false, Path().apply {
        moveTo(289f, 141f)
        quadraticTo(318f, 145f, 350f, 158f)
        cubicTo(353f, 195f, 270f, 182f, 289f, 141f)
        close()
    }),
    Eye(362f, 166f, 418f, 181f, 21f, false, Path().apply {
        moveTo(358f, 158f)
        quadraticTo(393f, 164f, 426f, 176f)
        cubicTo(431f, 218f, 336f, 198f, 358f, 158f)
        close()
    })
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
    val lidPath = remember { Path() }
    val coverPath = remember { Path() }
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
    val lifecycleState by lifecycle.currentStateAsState()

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
                catBlink.snapTo(0f)
                dogBlink.snapTo(0f)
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
            bitmap = duoBitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        // Observe animated values only in the draw phase.
        Canvas(Modifier.fillMaxSize()) {
            if (blinkOverride == null && (reducedMotion || lifecycleState != Lifecycle.State.RESUMED)) return@Canvas
            val cat = blinkOverride ?: maxOf(catBlink.value, hugLid.value)
            val dog = blinkOverride ?: maxOf(dogBlink.value, hugLid.value)
            if (cat > 0f || dog > 0f) {
                scale(size.width / 540f, size.height / 512f, pivot = Offset.Zero) {
                    eyes.forEach { eye ->
                        val amount = if (eye.cat) cat else dog
                        if (amount > 0f) drawTexturedEyelid(duoBitmap, eye, amount.coerceAtMost(1f), lidPath, coverPath)
                    }
                }
            }
            val wave = heartProgress.value
            if (wave > 0.01f && wave < 0.99f) drawRestrainedHeart(wave)
        }
    }
}

private fun DrawScope.drawTexturedEyelid(
    bitmap: ImageBitmap, eye: Eye, amount: Float, lid: Path, cover: Path
) {
    val center = (eye.left + eye.right) / 2f
    val y = eye.top + 6f * amount
    val end = eye.end + 6f * amount
    val bend = (y + end) / 2f + eye.depth * amount
    val extra = 24f * amount * amount * amount
    cover.apply {
        reset()
        moveTo(eye.left - 10f, 130f)
        lineTo(eye.right + 10f, 130f)
        lineTo(eye.right + 10f, end + extra)
        quadraticTo(center, bend + extra, eye.left - 10f, y + extra)
        close()
    }
    clipPath(eye.outline) {
        clipPath(cover) {
            drawImage(
                image = bitmap,
                srcOffset = if (eye.cat) CatFurPatchOffset else DogFurPatchOffset,
                srcSize = FurPatchSize,
                dstOffset = IntOffset(eye.left.toInt() - 10, 138),
                dstSize = IntSize((eye.right - eye.left).toInt() + 20, 68)
            )
        }
    }
    lid.apply {
        reset()
        moveTo(eye.left, y)
        quadraticTo(center, bend, eye.right, end)
    }
    drawPath(
        lid, if (eye.cat) DuoPalette.CatLash else DuoPalette.DogLash,
        alpha = amount, style = Stroke(width = 5f, cap = StrokeCap.Round)
    )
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
