package org.sleepycoffee.deskclock.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Что подсвечивает обучение. Элементы экрана сообщают свои границы через [tourTarget]. */
enum class TourTarget { TIME, MIC, CLAUDE, MUSIC, ALARM }

/** Что нужно сделать на подсвеченном месте, чтобы шаг засчитался. */
enum class TourAction(val hint: String) {
    NEXT(""),
    TAP("Нажми на подсвеченное"),
    LONG_PRESS("Нажми и подержи палец"),
    SWIPE("Смахни вбок"),
}

data class TourStep(
    val target: TourTarget?,
    val action: TourAction,
    val title: String,
    val text: String,
    val button: String = "Дальше",
)

object Tour {
    /**
     * Шаги. Жесты перехватывает слой обучения: микрофон не пишет, музыка не переключается,
     * меню не открывается — человек пробует без последствий.
     */
    fun steps(paired: Boolean): List<TourStep> = listOf(
        TourStep(
            null, TourAction.NEXT, "Это часы DeskClock",
            "За минуту покажу, где что. Пробуй жесты прямо здесь — в обучении ничего не запишется и не отправится.",
            button = "Начать",
        ),
        TourStep(
            TourTarget.TIME, TourAction.LONG_PRESS, "Меню — на времени",
            "Подержи палец на часах. Там подключение компьютера, домашний экран, настройки телефона и это обучение.",
        ),
        TourStep(
            TourTarget.MIC, TourAction.TAP, "Голосовая заметка",
            "Нажми микрофон и говори, нажми ещё раз — заметка уйдёт на компьютер в «Голосовые заметки».",
        ),
        TourStep(
            TourTarget.CLAUDE, TourAction.SWIPE, "Claude Code и гифка",
            "Здесь статус Claude Code и кнопки «Да / Нет» на его вопросы. Смахни карточку — откроется гифка с компьютера.",
        ),
        TourStep(
            TourTarget.MUSIC, TourAction.TAP, "Музыка с компьютера",
            "То, что играет на компьютере: назад, пауза, вперёд. Нажми любую кнопку.",
        ),
        TourStep(
            TourTarget.ALARM, TourAction.SWIPE, "Будильник с рассветом",
            "Смахни карточку влево — время, дни, рассвет за 15 минут и мелодия.",
        ),
        if (paired) {
            TourStep(null, TourAction.NEXT, "Готово", "Повторить обучение — долгое нажатие на время → «Как пользоваться».", "Пользоваться")
        } else {
            TourStep(
                null, TourAction.NEXT, "Осталось подключить компьютер",
                "Запусти DeskClock на Маке или Windows — дальше выберешь его в списке и сверишь код.",
                "Подключить компьютер",
            )
        },
    )
}

/** Границы подсвечиваемых элементов в координатах корня окна. */
class TourTargets {
    val rects = mutableStateMapOf<TourTarget, Rect>()
}

val LocalTourTargets = compositionLocalOf<TourTargets?> { null }

@Composable
fun Modifier.tourTarget(target: TourTarget): Modifier {
    val targets = LocalTourTargets.current ?: return this
    return onGloballyPositioned { targets.rects[target] = it.boundsInRoot() }
}

/** Затемнение с окном над целью, пульсирующая рамка и подсказка рядом. */
@Composable
fun TourOverlay(step: TourStep, index: Int, total: Int, targets: TourTargets, onNext: () -> Unit, onSkip: () -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var done by remember(index) { mutableStateOf(false) }
    val hole = step.target?.let { targets.rects[it] }?.translate(-origin)?.inflate(HOLE_PAD_PX)
    val pulse by rememberInfiniteTransition(label = "tour").animateFloat(0f, 1f, infiniteRepeatable(tween(1200)), label = "pulse")

    BackHandler { onSkip() }
    LaunchedEffect(done) {
        if (done) {
            delay(SUCCESS_MS)
            onNext()
        }
    }
    val complete = { if (!done) done = true }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(index, hole) {
                if (hole == null || step.action == TourAction.NEXT) {
                    detectTapGestures { }
                    return@pointerInput
                }
                when (step.action) {
                    TourAction.TAP -> detectTapGestures(onTap = { if (it in hole) complete() })
                    TourAction.LONG_PRESS -> detectTapGestures(onLongPress = { if (it in hole) complete() })
                    TourAction.SWIPE -> {
                        var dragged = 0f
                        var inside = false
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragged = 0f
                                inside = it in hole
                            },
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                dragged += amount
                                if (inside && abs(dragged) > SWIPE_PX) complete()
                            },
                        )
                    }
                    TourAction.NEXT -> Unit
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(Color.Black.copy(alpha = DIM))
            if (hole != null) {
                val corner = CornerRadius(HOLE_CORNER_PX, HOLE_CORNER_PX)
                drawRoundRect(Color.Black, hole.topLeft, hole.size, corner, blendMode = BlendMode.Clear)
                val ring = hole.inflate(pulse * RING_GROW_PX)
                val color = if (done) Palette.green else Palette.amber
                drawRoundRect(color.copy(alpha = 1f - pulse * 0.8f), ring.topLeft, ring.size, corner, style = Stroke(RING_PX))
            }
        }
        Bubble(step, index, total, hole, done, onNext, onSkip)
    }
}

@Composable
private fun Bubble(step: TourStep, index: Int, total: Int, hole: Rect?, done: Boolean, onNext: () -> Unit, onSkip: () -> Unit) {
    val density = LocalDensity.current
    val width = BUBBLE_WIDTH.dp
    val widthPx = with(density) { width.toPx() }
    var heightPx by remember { mutableStateOf(0f) }
    var canvas by remember { mutableStateOf(Rect.Zero) }
    // Подсказка встаёт справа от цели, если там есть место, иначе слева; без цели — по центру.
    val position = when {
        canvas == Rect.Zero -> IntOffset.Zero
        hole == null -> IntOffset(((canvas.width - widthPx) / 2).roundToInt(), ((canvas.height - heightPx) / 2).roundToInt())
        else -> {
            val gap = with(density) { 16.dp.toPx() }
            val right = hole.right + gap
            val left = hole.left - gap - widthPx
            // Не влезает ни с одной стороны (широкая карточка Claude) — к краю, где места больше:
            // подсказка закроет край цели, но смахнуть остаётся где.
            val x = when {
                right + widthPx <= canvas.width - gap -> right
                left >= gap -> left
                canvas.width - hole.right > hole.left -> canvas.width - gap - widthPx
                else -> gap
            }
            val y = (hole.center.y - heightPx / 2).coerceIn(gap, (canvas.height - heightPx - gap).coerceAtLeast(gap))
            IntOffset(x.roundToInt(), y.roundToInt())
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { canvas = Rect(Offset.Zero, it.size.let { s -> androidx.compose.ui.geometry.Size(s.width.toFloat(), s.height.toFloat()) }) }) {
        Column(
            Modifier
                .offset { position }
                .width(width)
                .onGloballyPositioned { heightPx = it.size.height.toFloat() }
                .clip(CardShape)
                .background(Palette.card)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label("${index + 1} из $total", 11.sp, color = Palette.muted, mono = true)
            Label(step.title, 20.sp, weight = FontWeight.Bold, maxLines = 2)
            Label(step.text, 14.sp, color = Palette.muted, maxLines = 5)
            // Что сделать — своей строкой, кнопки — своей: иначе длинная подсказка сжимает «Пропустить».
            when {
                done -> Label("Получилось", 14.sp, weight = FontWeight.SemiBold, color = Palette.green)
                step.action != TourAction.NEXT -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(Palette.amber))
                    Label(step.action.hint, 14.sp, Modifier.padding(start = 8.dp), weight = FontWeight.SemiBold, color = Palette.amber)
                }
                else -> Unit
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                if (index < total - 1) TourButton("Пропустить", Palette.line, Palette.muted, onSkip)
                if (step.action == TourAction.NEXT) {
                    Spacer(Modifier.width(8.dp))
                    TourButton(step.button, Palette.ink, Palette.ground, onNext)
                }
            }
        }
    }
}

@Composable
private fun TourButton(text: String, background: Color, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Label(text, 14.sp, weight = FontWeight.SemiBold, color = color)
    }
}

private const val DIM = 0.72f
private const val HOLE_PAD_PX = 10f
private const val HOLE_CORNER_PX = 28f
private const val RING_GROW_PX = 14f
private const val RING_PX = 4f
private const val SWIPE_PX = 60f
private const val SUCCESS_MS = 700L
private const val BUBBLE_WIDTH = 300
