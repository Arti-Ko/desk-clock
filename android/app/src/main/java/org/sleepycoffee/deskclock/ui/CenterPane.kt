package org.sleepycoffee.deskclock.ui

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.sleepycoffee.deskclock.link.Claude
import org.sleepycoffee.deskclock.link.LinkClient
import org.sleepycoffee.deskclock.media.GifRepo

/** Как показать Claude Code сейчас: всё, что зависит от состояния, собрано в одном месте. */
data class ClaudeView(
    val dot: Color,
    val pulse: Boolean,
    val title: String,
    val time: String,
    val lead: String,
    val file: String,
    val meta: String,
    val metaColor: Color,
    val footer: Footer,
    val requestId: String?,
    val border: Color,
    val catFast: Boolean,
) {
    enum class Footer { ANSWER, ANSWER_ON_MAC, WORKING, DONE, NONE }

    companion object {
        fun from(link: LinkClient.Status, claude: Claude?, macNow: Long): ClaudeView {
            val quiet = ClaudeView(
                dot = Palette.dim, pulse = false, title = "", time = "", lead = "", file = "", meta = "",
                metaColor = Palette.muted, footer = Footer.NONE, requestId = null, border = Palette.card, catFast = false,
            )
            if (link !is LinkClient.Status.Connected || claude == null) {
                val (file, meta) = when (link) {
                    LinkClient.Status.NotPaired -> "Часы не связаны с компьютером" to "долгое нажатие на время → «Подключить компьютер»"
                    LinkClient.Status.Denied -> "Компьютер не узнаёт часы" to "подключите заново: долгое нажатие на время"
                    is LinkClient.Status.Searching -> "Ищу DeskClock на компьютере" to "кабель, Wi-Fi, Bonjour · попытка ${link.attempt + 1}"
                    is LinkClient.Status.Connected -> "Жду первый снимок" to ""
                }
                return quiet.copy(dot = Palette.red, title = "Нет связи", lead = "Компьютер не на связи", file = file, meta = meta)
            }
            val since = claude.since?.let { macNow - it }
            return when (claude.state) {
                // Компьютер сам объясняет, почему статуса нет (Windows: Nod только для Мака).
                Claude.State.OFFLINE -> if (claude.message != null) {
                    quiet.copy(title = "Claude Code", lead = claude.message)
                } else {
                    quiet.copy(
                        title = "Nod не запущен", lead = "Без Nod запросы Claude Code сюда не придут",
                        file = "Открой Nod на Маке",
                    )
                }
                Claude.State.IDLE -> quiet.copy(
                    title = "Свободен", lead = "Claude Code ничего не делает", file = claude.project ?: "",
                )
                Claude.State.WORKING -> quiet.copy(
                    dot = Palette.blue, pulse = true, title = "Работает", time = since?.let(Format::duration) ?: "",
                    lead = "Проект", file = claude.project ?: "—", meta = "думает…",
                    footer = Footer.WORKING, catFast = true,
                )
                Claude.State.WAITING -> {
                    val request = claude.request
                    quiet.copy(
                        dot = Palette.amber, pulse = true, title = "Ждёт ответа", time = since?.let(Format::duration) ?: "",
                        lead = request?.title ?: "Claude ждёт ответа", file = request?.detail ?: "",
                        meta = claude.project ?: "",
                        footer = if (request?.canAnswer == true) Footer.ANSWER else Footer.ANSWER_ON_MAC,
                        requestId = request?.id, border = Palette.amber.copy(alpha = 0.45f),
                    )
                }
                Claude.State.DONE -> quiet.copy(
                    dot = Palette.green, title = "Готово", time = since?.let(Format::ago) ?: "",
                    lead = claude.project ?: "Claude Code", file = claude.message ?: "Ход закончен",
                    footer = Footer.DONE,
                )
            }
        }
    }
}

@Composable
fun CenterPane(
    view: ClaudeView,
    gif: GifRepo.GifFile?,
    answered: Boolean,
    onAnswer: (allow: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val flip: () -> Unit = { scope.launch { pager.animateScrollToPage(1 - pager.currentPage) } }
    Box(
        modifier
            .clip(CardShape)
            .background(Palette.card)
            .border(1.dp, view.border, CardShape),
    ) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            if (page == 0) {
                ClaudePage(view, answered, onAnswer, flip)
            } else {
                GifPage(gif, waiting = view.footer == ClaudeView.Footer.ANSWER || view.footer == ClaudeView.Footer.ANSWER_ON_MAC, flip)
            }
        }
    }
}

@Composable
private fun ClaudePage(view: ClaudeView, answered: Boolean, onAnswer: (Boolean) -> Unit, flip: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.terminal, 16.dp, Palette.ink)
            Label("Claude Code", 15.sp, Modifier.padding(start = 8.dp).weight(1f), weight = FontWeight.SemiBold)
            PageDots(selected = 0, onClick = flip)
        }
        Row(Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(view.dot, view.pulse)
            Label(view.title, 24.sp, Modifier.padding(start = 10.dp), weight = FontWeight.SemiBold)
            Label(view.time, 13.sp, Modifier.padding(start = 10.dp), color = Palette.muted)
        }
        Row(
            Modifier.weight(1f).fillMaxWidth().padding(end = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Palette.inner)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Label(view.lead, 13.sp, color = Palette.muted, maxLines = 2)
                Label(view.file, 15.sp, weight = FontWeight.SemiBold, mono = true, maxLines = 3)
                if (view.meta.isNotEmpty()) Label(view.meta, 12.sp, color = view.metaColor, mono = true)
            }
            PixelCat(pixel = 5.dp, body = Color(0xFFC9CED4), eye = Palette.card, nose = Palette.amber, fast = view.catFast)
        }
        Box(Modifier.height(48.dp).fillMaxWidth().padding(end = 10.dp), contentAlignment = Alignment.CenterStart) {
            Footer(view, answered, onAnswer)
        }
    }
}

@Composable
private fun Footer(view: ClaudeView, answered: Boolean, onAnswer: (Boolean) -> Unit) {
    when (view.footer) {
        ClaudeView.Footer.ANSWER -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AnswerButton("Да", Palette.amber, Palette.amberInk, Modifier.weight(1f), enabled = !answered) { onAnswer(true) }
            AnswerButton("Нет", Palette.line, Palette.ink, Modifier.weight(1f), enabled = !answered) { onAnswer(false) }
        }
        ClaudeView.Footer.ANSWER_ON_MAC -> Label("Вопрос с вариантами — ответь на Маке", 13.sp, color = Palette.muted)
        ClaudeView.Footer.WORKING -> IndeterminateBar()
        ClaudeView.Footer.DONE -> Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(Palette.green.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(Icons.check, 16.dp, Palette.green)
            }
            Label("Звук «Готово» сыграл на часах", 13.sp, Modifier.padding(start = 8.dp), color = Palette.muted)
        }
        ClaudeView.Footer.NONE -> Unit
    }
}

@Composable
private fun AnswerButton(text: String, background: Color, ink: Color, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(14.dp)).background(background).alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Label(if (enabled) text else "Отправлено", 16.sp, weight = FontWeight.Bold, color = ink)
    }
}

@Composable
fun StatusDot(color: Color, pulse: Boolean) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha by transition.animateFloat(1f, 0.35f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha")
    Dot(color, 10.dp, Modifier.alpha(if (pulse) alpha else 1f))
}

@Composable
private fun IndeterminateBar() {
    val transition = rememberInfiniteTransition(label = "bar")
    val shift by transition.animateFloat(-0.4f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "shift")
    BoxWithConstraints(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.line)) {
        Box(Modifier.width(maxWidth * 0.4f).fillMaxHeight().offset(x = maxWidth * shift).background(Palette.blue))
    }
}

@Composable
private fun GifPage(gif: GifRepo.GifFile?, waiting: Boolean, flip: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFF0A0F25))) {
        if (gif != null) {
            AnimatedImage(gif)
        } else {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.laptop, 36.dp, Palette.muted)
                Label("Гифки пока нет", 16.sp, weight = FontWeight.SemiBold)
                Label("Выбери её в меню DeskClock на Маке", 13.sp, color = Palette.muted)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x8C080A18)).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.laptop, 15.dp, Color.White)
                Label("GIF с Мака", 13.sp, Modifier.padding(start = 6.dp), weight = FontWeight.SemiBold, color = Color.White)
            }
            Spacer(Modifier.weight(1f))
            PageDots(selected = 1, onClick = flip, glass = true)
        }
        if (waiting) {
            Row(
                Modifier.padding(start = 12.dp, top = 58.dp).height(44.dp).clip(RoundedCornerShape(22.dp)).background(Palette.amber)
                    .clickable(role = Role.Button, onClick = flip).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(Palette.amberInk, pulse = true)
                Label("Claude ждёт ответа", 14.sp, Modifier.padding(start = 8.dp), weight = FontWeight.SemiBold, color = Palette.amberInk)
            }
        }
        if (gif != null) {
            Column(
                Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color(0xB3080A18)).padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Label(gif.name, 14.sp, weight = FontWeight.SemiBold, color = Color.White)
                Label("Сменить — в меню DeskClock на Маке", 12.sp, color = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}

/** GIF и WebP играют через AnimatedImageDrawable — кадры раскладывает сам Android, без библиотек. */
@Composable
private fun AnimatedImage(gif: GifRepo.GifFile) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context -> ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        update = { view ->
            if (view.tag == gif.sha) return@AndroidView
            view.tag = gif.sha
            val drawable = runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(gif.file)) }.getOrNull()
            view.setImageDrawable(drawable)
            (drawable as? AnimatedImageDrawable)?.start()
        },
    )
}

private val CAT_SITTING = listOf(
    ".K.....K.....", ".KK...KK.....", ".KKKKKKK.....", ".KEKKKEK.....",
    ".KKKPKKK.....", "..KKKKK......", ".KKKKKKK...K.", ".KKKKKKKK..K.",
    ".KKKKKKKK.K..", ".KKKKKKKKK...", ".KKKKKKKKK...", ".KK.KK.KK....",
)
private val CAT_TAIL_DOWN = listOf(
    ".K.....K.....", ".KK...KK.....", ".KKKKKKK.....", ".KEKKKEK.....",
    ".KKKPKKK.....", "..KKKKK......", ".KKKKKKK.....", ".KKKKKKKK....",
    ".KKKKKKKK....", ".KKKKKKKKK.K.", ".KKKKKKKKKKK.", ".KK.KK.KK....",
)

/** Пиксельный кот из макета: машет хвостом, моргает; пока Claude работает — вдвое быстрее. */
@Composable
fun PixelCat(pixel: Dp, body: Color, eye: Color, nose: Color, fast: Boolean) {
    val frame by produceState(0, fast) {
        while (true) {
            delay(if (fast) 320L else 600L)
            value += 1
        }
    }
    val rows = if (frame % 2 == 0) CAT_SITTING else CAT_TAIL_DOWN
    val blink = frame % 9 == 4
    Canvas(Modifier.size(pixel * 13, pixel * 12)) {
        val step = size.width / 13f
        rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, cell ->
                val color = when (cell) {
                    'K' -> body
                    'E' -> if (blink) body else eye
                    'P' -> nose
                    else -> null
                }
                if (color != null) drawRect(color, Offset(x * step, y * step), Size(step + 0.5f, step + 0.5f))
            }
        }
    }
}
