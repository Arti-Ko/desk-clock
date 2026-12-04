package org.sleepycoffee.deskclock.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.sleepycoffee.deskclock.ClockViewModel
import org.sleepycoffee.deskclock.alarm.AlarmDays
import org.sleepycoffee.deskclock.alarm.AlarmSettings
import org.sleepycoffee.deskclock.link.LinkClient
import org.sleepycoffee.deskclock.link.MacState
import org.sleepycoffee.deskclock.link.MediaCommand
import org.sleepycoffee.deskclock.link.Music
import org.sleepycoffee.deskclock.media.Recorder
import org.sleepycoffee.deskclock.weather.Weather
import kotlin.math.min

/** Макет нарисован на 852×393 dp; на Redmi 9T это растягивается почти без полей (19.5:9). */
private const val DESIGN_WIDTH = 852f
private const val DESIGN_HEIGHT = 393f

@Composable
fun ClockScreen(vm: ClockViewModel, onMic: () -> Unit, onSecret: () -> Unit) {
    val now by vm.now.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val mac by vm.mac.collectAsStateWithLifecycle()
    val weather by vm.weather.collectAsStateWithLifecycle()
    val recording by vm.recording.collectAsStateWithLifecycle()
    val pendingNotes by vm.pendingNotes.collectAsStateWithLifecycle()
    val gif by vm.gif.collectAsStateWithLifecycle()
    val answered by vm.answered.collectAsStateWithLifecycle()
    val alarm by vm.alarm.collectAsStateWithLifecycle()
    val scheduled by vm.scheduled.collectAsStateWithLifecycle()
    val ringing by vm.ringing.collectAsStateWithLifecycle()
    val sunrise by vm.sunrise.collectAsStateWithLifecycle()
    val pairOpen by vm.pairOpen.collectAsStateWithLifecycle()
    val tourStep by vm.tourStep.collectAsStateWithLifecycle()
    val tourTargets = remember { TourTargets() }

    val connected = link is LinkClient.Status.Connected
    val state = mac.takeIf { connected }
    val macNow = state?.macNow(now) ?: now
    val claude = ClaudeView.from(link, state?.claude, macNow)

    DesignCanvas { CompositionLocalProvider(LocalTourTargets provides tourTargets) {
        Row(
            Modifier.fillMaxSize().background(Palette.ground).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.width(236.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ClockCard(now, weather, recording, pendingNotes > 0, onMic, onSecret)
                InfoCard(state, macNow, Modifier.weight(1f))
            }
            CenterPane(
                view = claude,
                gif = gif,
                answered = claude.requestId?.let { it in answered } ?: false,
                onAnswer = { allow -> claude.requestId?.let { vm.answer(it, allow) } },
                modifier = Modifier.weight(1f).fillMaxHeight().tourTarget(TourTarget.CLAUDE),
            )
            RightPane(vm, state?.music, macNow, connected, alarm, scheduled, now, Modifier.width(220.dp).fillMaxHeight())
        }
        if (sunrise > 0f && !ringing) {
            Box(Modifier.fillMaxSize().background(Palette.dawn.copy(alpha = sunrise * SUNRISE_TINT)))
        }
        if (pairOpen) PairScreen(vm)
        val steps = vm.tour
        tourStep?.takeIf { !ringing && !pairOpen && it < steps.size }?.let { index ->
            TourOverlay(steps[index], index, steps.size, tourTargets, onNext = vm::nextTourStep, onSkip = vm::finishTour)
        }
        if (ringing) RingingOverlay(now, weather, onSnooze = vm::snooze, onDismiss = vm::dismiss)
    } }
}

private const val SUNRISE_TINT = 0.22f

/** Рисуем в единицах макета и растягиваем на весь экран, обходя вырез камеры. */
@Composable
private fun DesignCanvas(content: @Composable () -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Palette.ground).windowInsetsPadding(WindowInsets.displayCutout),
        contentAlignment = Alignment.Center,
    ) {
        val scale = min(maxWidth.value / DESIGN_WIDTH, maxHeight.value / DESIGN_HEIGHT)
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, 1f)) {
            Box(Modifier.size(DESIGN_WIDTH.dp, DESIGN_HEIGHT.dp)) { content() }
        }
    }
}

// MARK: - Левая колонка

@Composable
private fun ClockCard(
    now: Long,
    weather: Weather?,
    recording: Recorder.State,
    hasUnsent: Boolean,
    onMic: () -> Unit,
    onSecret: () -> Unit,
) {
    val (hours, minutes) = Format.clock(now)
    val second = (now / 1000) % 2 == 0L
    val isRecording = recording is Recorder.State.Recording
    Column(
        Modifier.fillMaxWidth().clip(CardShape).background(Palette.card)
            .border(1.dp, if (isRecording) Palette.red.copy(alpha = 0.55f) else Palette.card, CardShape)
            .padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Долгое нажатие на время — выход из режима часов в настройки телефона.
        // В моноширинном шрифте двоеточие занимает клетку цифры — сжимаем его клетку вдвое.
        Row(
            Modifier.tourTarget(TourTarget.TIME).pointerInput(Unit) { detectTapGestures(onLongPress = { onSecret() }) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(hours, 60.sp, weight = FontWeight.SemiBold, mono = true, letterSpacing = (-2).sp)
            Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) {
                Label(":", 60.sp, Modifier.wrapContentWidth(unbounded = true).alpha(if (second) 1f else 0.35f),
                    weight = FontWeight.SemiBold, mono = true)
            }
            Label(minutes, 60.sp, weight = FontWeight.SemiBold, mono = true, letterSpacing = (-2).sp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (recording) {
                    Recorder.State.Idle -> {
                        Label(Format.date(now), 14.sp, weight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.cloudRain, 15.dp, Palette.muted)
                            Label(weather?.summary ?: "погода…", 13.sp, Modifier.padding(start = 6.dp), color = Palette.muted)
                        }
                    }
                    is Recorder.State.Recording -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(Palette.red, pulse = true)
                            Label("Запись ${Format.track((now - recording.startedAt) / 1000.0)}", 14.sp,
                                Modifier.padding(start = 6.dp), weight = FontWeight.SemiBold, color = Palette.redText)
                        }
                        Waveform()
                    }
                    is Recorder.State.Saved -> {
                        Label(if (hasUnsent) "Заметка ждёт связи" else "Заметка на Маке", 14.sp,
                            weight = FontWeight.SemiBold, color = if (hasUnsent) Palette.amber else Palette.green)
                        Label("${Format.track(recording.seconds)} · станет текстом", 13.sp, color = Palette.muted)
                    }
                }
            }
            MicButton(isRecording, onMic)
        }
    }
}

@Composable
private fun MicButton(recording: Boolean, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "ring")
    val ring by transition.animateFloat(0.85f, 1.3f, infiniteRepeatable(tween(1400)), label = "scale")
    Box(Modifier.size(52.dp).tourTarget(TourTarget.MIC), contentAlignment = Alignment.Center) {
        if (recording) {
            Box(
                Modifier.size(52.dp).graphicsLayer {
                    scaleX = ring
                    scaleY = ring
                    alpha = (1.3f - ring) / 0.45f
                }.border(2.dp, Palette.red, CircleShape),
            )
        }
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(if (recording) Palette.red else Palette.ink)
                .clickable(role = Role.Button, onClickLabel = if (recording) "Остановить запись" else "Записать голосовую заметку", onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (recording) Icon(Icons.stop, 18.dp, Color.White) else Icon(Icons.mic, 22.dp, Palette.ground)
        }
    }
}

@Composable
private fun Waveform() {
    val transition = rememberInfiniteTransition(label = "wave")
    Row(Modifier.height(18.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(14) { index ->
            val level by transition.animateFloat(
                0.25f, 1f,
                infiniteRepeatable(tween(450, delayMillis = (index * 130) % 900), RepeatMode.Reverse),
                label = "bar$index",
            )
            Box(Modifier.width(3.dp).height(16.dp).graphicsLayer { scaleY = level }.clip(RoundedCornerShape(2.dp)).background(Palette.red))
        }
    }
}

@Composable
private fun InfoCard(state: MacState?, macNow: Long, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().clip(CardShape).background(Palette.card).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        val event = state?.event
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.calendar, 13.dp, Palette.muted)
                val when_ = when {
                    state == null -> "Календарь с Мака"
                    event == null -> "Встреч больше нет"
                    event.start <= macNow -> "Идёт сейчас · до ${Format.clock(event.end).let { "${it.first}:${it.second}" }}"
                    else -> Format.until(event.start - macNow).replaceFirstChar(Char::uppercase)
                }
                Label(when_, 12.sp, Modifier.padding(start = 6.dp), color = Palette.muted)
            }
            if (event != null) {
                val (h, m) = Format.clock(event.start)
                Label("$h:$m ${event.title}", 14.sp, weight = FontWeight.SemiBold)
            } else {
                Label("—", 14.sp, weight = FontWeight.SemiBold, color = Palette.muted)
            }
            Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(1.dp).background(Palette.line))
        }
        InfoRow(Icons.checkSquare, "Напоминания", state?.reminders?.let(Format::reminders) ?: "—")
        val vpn = state?.vpn
        InfoRow(
            Icons.shield, "VPN · ${vpn?.name ?: "—"}",
            when {
                vpn == null -> "—"
                vpn.ms == null -> "нет ответа"
                else -> "${vpn.ms} мс"
            },
            dot = vpn?.let { if (it.ms != null) Palette.green else Palette.red },
            mono = true,
        )
        InfoRow(Icons.send, "Telegram", state?.let { s -> s.telegram?.let(Format::unread) ?: "не запущен" } ?: "—")
    }
}

@Composable
private fun InfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    dot: Color? = null,
    mono: Boolean = false,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, 14.dp, Palette.muted)
        Label(label, 13.sp, Modifier.padding(start = 6.dp).weight(1f), color = Palette.muted)
        if (dot != null) Dot(dot, 8.dp, Modifier.padding(end = 6.dp))
        Label(value, 13.sp, weight = FontWeight.SemiBold, mono = mono)
    }
}

// MARK: - Правая колонка

@Composable
private fun RightPane(
    vm: ClockViewModel,
    music: Music?,
    macNow: Long,
    connected: Boolean,
    alarm: AlarmSettings,
    scheduled: Long?,
    now: Long,
    modifier: Modifier,
) {
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    HorizontalPager(pager, modifier, pageSpacing = 12.dp) { page ->
        if (page == 0) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicCard(music, macNow, connected, vm::media)
                AlarmSummary(alarm, scheduled, now, Modifier.weight(1f)) { scope.launch { pager.animateScrollToPage(1) } }
            }
        } else {
            AlarmSettingsCard(vm, alarm, scheduled, now) { scope.launch { pager.animateScrollToPage(0) } }
        }
    }
}

@Composable
private fun MusicCard(music: Music?, macNow: Long, connected: Boolean, onCommand: (MediaCommand) -> Unit) {
    Column(
        Modifier.fillMaxWidth().height(180.dp).tourTarget(TourTarget.MUSIC).clip(CardShape).background(Palette.card).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Label(music?.app?.let { "Играет на компьютере · $it" } ?: "На компьютере тихо", 12.sp, color = Palette.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(artColor(music?.title)),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(22.dp).border(6.dp, Palette.ground, CircleShape))
            }
            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(music?.title ?: "Ничего не играет", 15.sp, weight = FontWeight.SemiBold)
                Label(music?.artist?.ifBlank { null } ?: "—", 13.sp, color = Palette.muted)
            }
        }
        val position = music?.position(macNow) ?: 0.0
        val duration = music?.duration
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.line)) {
                val fraction = if (duration != null && duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Palette.ink))
            }
            Row(Modifier.fillMaxWidth()) {
                Label(Format.track(position), 11.sp, color = Palette.muted, mono = true)
                Spacer(Modifier.weight(1f))
                Label(duration?.let(Format::track) ?: "—", 11.sp, color = Palette.muted, mono = true)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(Icons.skipBack, "Предыдущий трек", { onCommand(MediaCommand.PREV) }, enabled = connected)
            IconButton(
                if (music?.playing == true) Icons.pause else Icons.play,
                if (music?.playing == true) "Пауза" else "Играть",
                { onCommand(MediaCommand.TOGGLE) },
                background = Palette.ink, tint = Palette.ground, enabled = connected,
            )
            IconButton(Icons.skipForward, "Следующий трек", { onCommand(MediaCommand.NEXT) }, enabled = connected)
        }
    }
}

private val artColors = listOf(Color(0xFF2E3A59), Color(0xFF4A2F45), Color(0xFF2F4A3C), Color(0xFF4A3F2A))

private fun artColor(title: String?): Color = artColors[Math.floorMod(title?.hashCode() ?: 0, artColors.size)]

@Composable
private fun AlarmSummary(alarm: AlarmSettings, scheduled: Long?, now: Long, modifier: Modifier, onOpen: () -> Unit) {
    Column(
        modifier.fillMaxWidth().tourTarget(TourTarget.ALARM).clip(CardShape).background(Palette.card)
            .clickable(role = Role.Button, onClickLabel = "Настройки будильника", onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.bell, 13.dp, Palette.muted)
            Label("Будильник", 12.sp, Modifier.padding(start = 6.dp).weight(1f), color = Palette.muted)
            Dot(Palette.ink, 6.dp)
            Dot(Palette.dim, 6.dp, Modifier.padding(start = 5.dp))
        }
        Label(Format.minutesOfDay(alarm.minutes), 34.sp, weight = FontWeight.SemiBold, mono = true,
            color = if (alarm.enabled) Palette.ink else Palette.dim)
        Label(summary(alarm), 12.sp, color = Palette.muted)
        Label(scheduled?.let { Format.until(it - now) } ?: "—", 13.sp, weight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        Label("Свайп влево — настройки", 11.sp, color = Palette.muted)
    }
}

private fun summary(alarm: AlarmSettings): String =
    if (!alarm.enabled) "выключен" else "${alarm.days.word} · ${if (alarm.sunrise) "рассвет за 15 мин" else "без рассвета"}"

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlarmSettingsCard(vm: ClockViewModel, alarm: AlarmSettings, scheduled: Long?, now: Long, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().clip(CardShape).background(Palette.card).padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.chevronLeft, "Назад к музыке", onBack, background = Color.Transparent, iconSize = 20.dp)
            Label("Будильник", 15.sp, Modifier.weight(1f), weight = FontWeight.SemiBold)
            Box(Modifier.clickable(role = Role.Switch, onClickLabel = "Включить будильник") { vm.toggleAlarm() }) {
                Toggle(alarm.enabled)
            }
        }
        SettingsBlock {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StepButton(Icons.minus, "Раньше на 5 минут", { vm.shiftAlarm(-5) }, { vm.shiftAlarm(-60) })
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Label(Format.minutesOfDay(alarm.minutes), 32.sp, weight = FontWeight.SemiBold, mono = true)
                    Label(scheduled?.let { Format.until(it - now) } ?: "выключен", 12.sp, color = Palette.muted)
                }
                StepButton(Icons.plus, "Позже на 5 минут", { vm.shiftAlarm(5) }, { vm.shiftAlarm(60) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AlarmDays.entries.forEach { days ->
                    val selected = alarm.days == days
                    Box(
                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (selected) Palette.ink else Palette.inner)
                            .clickable(role = Role.RadioButton) { vm.setDays(days) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Label(days.label, 13.sp, weight = FontWeight.SemiBold, color = if (selected) Palette.ground else Palette.ink)
                    }
                }
            }
            SettingsRow("Рассвет за 15 мин", Role.Switch, { vm.toggleSunrise() }) { Toggle(alarm.sunrise) }
            SettingsRow("Мелодия", Role.Button, { vm.nextSound() }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(alarm.soundTitle ?: "обычная", 13.sp, Modifier.weight(1f, fill = false), color = Palette.muted)
                    Icon(Icons.chevronRight, 16.dp, Palette.muted)
                }
            }
            Spacer(Modifier.weight(1f))
            Label("Свайп вправо — назад к музыке", 11.sp, color = Palette.muted)
        }
    }
}

@Composable
private fun ColumnScope.SettingsBlock(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.weight(1f).padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StepButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Palette.line)
            .combinedClickable(role = Role.Button, onClickLabel = label, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, 18.dp, Palette.ink)
    }
}

@Composable
private fun SettingsRow(title: String, role: Role, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(Palette.inner)
            .clickable(role = role, onClick = onClick).padding(start = 14.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(title, 14.sp, weight = FontWeight.Medium)
        Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterEnd) { trailing() }
    }
}

// MARK: - Звонок

@Composable
private fun RingingOverlay(now: Long, weather: Weather?, onSnooze: () -> Unit, onDismiss: () -> Unit) {
    val (hours, minutes) = Format.clock(now)
    Column(
        Modifier.fillMaxSize().background(Palette.dawn).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Label("$hours:$minutes", 120.sp, weight = FontWeight.Bold, color = Palette.dawnInk, letterSpacing = (-4).sp)
        Label("Доброе утро", 22.sp, weight = FontWeight.SemiBold, color = Palette.dawnInk)
        weather?.let { Label("${it.summary}, ощущается ${org.sleepycoffee.deskclock.weather.Wmo.temperature(it.feelsLike)}", 16.sp, color = Palette.dawnInk) }
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.height(56.dp).clip(RoundedCornerShape(28.dp)).border(2.dp, Palette.dawnInk, RoundedCornerShape(28.dp))
                    .clickable(role = Role.Button, onClick = onSnooze).padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) { Label("Отложить на 10 мин", 17.sp, weight = FontWeight.SemiBold, color = Palette.dawnInk) }
            Box(
                Modifier.height(56.dp).clip(RoundedCornerShape(28.dp)).background(Palette.dawnInk)
                    .clickable(role = Role.Button, onClick = onDismiss).padding(horizontal = 36.dp),
                contentAlignment = Alignment.Center,
            ) { Label("Выключить", 17.sp, weight = FontWeight.SemiBold, color = Color(0xFFF7D9B5)) }
        }
    }
}
