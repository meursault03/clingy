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
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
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
    blinkOverride: Float? = null,
    sleeping: Boolean = false,
    reaction: GestureEvent? = null,
    onReactionConsumed: (UUID) -> Unit = {}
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
    val reactionProgress = remember { Animatable(0f) }
    var activeReactionKind by remember { mutableStateOf<GestureKind?>(null) }
    var hugJob by remember { mutableStateOf<Job?>(null) }
    val lifecycleState by lifecycle.currentStateAsState()

    // Event-driven irregular blinking: zero frame work during static pauses.
    // Automatically suspended when lifecycle leaves RESUMED or when reduced motion is enabled.
    LaunchedEffect(lifecycle, reducedMotion, blinkOverride, sleeping) {
        if (reducedMotion || blinkOverride != null || sleeping) {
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

    // Play incoming partner gesture reaction once, then consume it so it never replays on reconnect.
    LaunchedEffect(reaction?.id, reducedMotion, lifecycle) {
        val current = reaction ?: return@LaunchedEffect
        if (reducedMotion) {
            activeReactionKind = null
            reactionProgress.snapTo(0f)
            onReactionConsumed(current.id)
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            activeReactionKind = current.kind
            reactionProgress.snapTo(0f)
            try {
                when (current.kind) {
                    GestureKind.HUG -> coroutineScope {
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
                    GestureKind.GOODNIGHT -> {
                        hugLid.animateTo(1f, tween(650))
                        delay(300L)
                    }
                    GestureKind.POKE -> {
                        reactionProgress.animateTo(1f, tween(900))
                    }
                    GestureKind.SURPRISE -> {
                        reactionProgress.animateTo(1f, tween(1150))
                    }
                    GestureKind.CHEER -> {
                        reactionProgress.animateTo(1f, tween(1100))
                    }
                }
            } finally {
                activeReactionKind = null
                reactionProgress.snapTo(0f)
                if (current.kind != GestureKind.GOODNIGHT) {
                    hugLid.snapTo(0f)
                }
                onReactionConsumed(current.id)
            }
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
            val sleepAmount = if (sleeping && blinkOverride == null) 1f else 0f
            val allowAnimated = blinkOverride != null || (!reducedMotion && lifecycleState == Lifecycle.State.RESUMED)
            val cat = when {
                blinkOverride != null -> blinkOverride
                sleepAmount > 0f -> sleepAmount
                allowAnimated -> maxOf(catBlink.value, hugLid.value)
                else -> 0f
            }
            val dog = when {
                blinkOverride != null -> blinkOverride
                sleepAmount > 0f -> sleepAmount
                allowAnimated -> maxOf(dogBlink.value, hugLid.value)
                else -> 0f
            }
            if (cat > 0f || dog > 0f) {
                scale(size.width / 540f, size.height / 512f, pivot = Offset.Zero) {
                    eyes.forEach { eye ->
                        val amount = if (eye.cat) cat else dog
                        if (amount > 0f) drawTexturedEyelid(duoBitmap, eye, amount.coerceAtMost(1f), lidPath, coverPath)
                    }
                }
            }
            if (sleepAmount > 0f) {
                drawSleepMarks()
            }
            if (allowAnimated) {
                val wave = heartProgress.value
                if (wave > 0.01f && wave < 0.99f) drawRestrainedHeart(wave)
                val rp = reactionProgress.value
                val kind = activeReactionKind
                if (kind != null && rp > 0.01f && rp < 0.99f) {
                    when (kind) {
                        GestureKind.POKE -> drawPokeRipples(rp)
                        GestureKind.SURPRISE -> drawSurpriseSparkles(rp)
                        GestureKind.CHEER -> drawCheerSparkles(rp)
                        else -> Unit
                    }
                }
            }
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

private fun DrawScope.drawSleepMarks() {
    val stroke = Stroke(width = size.width * 0.014f, cap = StrokeCap.Round)
    val ink = DuoPalette.DogLash.copy(alpha = 0.72f)
    fun drawZ(cx: Float, cy: Float, r: Float) {
        val path = Path().apply {
            moveTo(cx - r, cy - r)
            lineTo(cx + r, cy - r)
            lineTo(cx - r, cy + r)
            lineTo(cx + r, cy + r)
        }
        drawPath(path, color = ink, style = stroke)
    }
    drawZ(size.width * 0.74f, size.height * 0.19f, size.width * 0.028f)
    drawZ(size.width * 0.84f, size.height * 0.10f, size.width * 0.036f)
}

private fun DrawScope.drawPokeRipples(progress: Float) {
    val cx = size.width * 0.67f
    val cy = size.height * 0.28f
    val alpha = (1f - progress).coerceIn(0f, 1f) * 0.9f
    val r1 = size.width * (0.04f + 0.11f * progress)
    val r2 = size.width * (0.02f + 0.08f * progress)
    drawCircle(
        color = DuoPalette.CoralHeart.copy(alpha = alpha),
        radius = r1,
        center = Offset(cx, cy),
        style = Stroke(width = size.width * 0.016f)
    )
    drawCircle(
        color = Honey.copy(alpha = alpha * 0.85f),
        radius = r2,
        center = Offset(cx, cy),
        style = Stroke(width = size.width * 0.012f)
    )
}

private fun DrawScope.drawSurpriseSparkles(progress: Float) {
    val visibility = when {
        progress < 0.2f -> progress / 0.2f
        progress > 0.7f -> (1f - progress) / 0.3f
        else -> 1f
    }.coerceIn(0f, 1f)
    val cx = size.width * 0.50f
    val cy = size.height * (0.17f - 0.06f * progress)
    val spread = size.width * (0.06f + 0.10f * progress)
    val colors = listOf(DuoPalette.CoralHeart, DuoPalette.DogLash, Color(0xFF536CC8))
    for (i in 0 until 6) {
        val angle = (i * 60.0 + 15.0) * PI / 180.0
        val px = cx + (cos(angle) * spread).toFloat()
        val py = cy + (sin(angle) * spread * 0.55f).toFloat()
        drawCircle(
            color = colors[i % colors.size].copy(alpha = visibility * 0.9f),
            radius = size.width * 0.018f,
            center = Offset(px, py)
        )
    }
}

private fun DrawScope.drawCheerSparkles(progress: Float) {
    val visibility = when {
        progress < 0.2f -> progress / 0.2f
        progress > 0.65f -> (1f - progress) / 0.35f
        else -> 1f
    }.coerceIn(0f, 1f)
    val cx = size.width * 0.52f
    val cy = size.height * (0.12f - 0.06f * progress)
    val burst = size.width * (0.04f + 0.14f * progress)
    val rayWidth = size.width * 0.015f
    for (i in 0 until 8) {
        val angle = (i * 45.0) * PI / 180.0
        val inner = burst * 0.45f
        val start = Offset(cx + (cos(angle) * inner).toFloat(), cy + (sin(angle) * inner * 0.65f).toFloat())
        val end = Offset(cx + (cos(angle) * burst).toFloat(), cy + (sin(angle) * burst * 0.65f).toFloat())
        val c = if (i % 2 == 0) DuoPalette.CoralHeart else Color(0xFF536CC8)
        drawLine(
            color = c.copy(alpha = visibility * 0.9f),
            start = start,
            end = end,
            strokeWidth = rayWidth,
            cap = StrokeCap.Round
        )
    }
}
