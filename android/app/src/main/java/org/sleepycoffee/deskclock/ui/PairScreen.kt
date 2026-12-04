package org.sleepycoffee.deskclock.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sleepycoffee.deskclock.ClockViewModel
import org.sleepycoffee.deskclock.data.Prefs
import org.sleepycoffee.deskclock.link.LinkClient.Pairing
import org.sleepycoffee.deskclock.link.MacFinder

/**
 * «Подключить компьютер»: слева — что происходит (код для сверки), справа — найденные в Wi-Fi
 * компьютеры, адрес вручную и кабель. Пару подтверждают на компьютере.
 */
@Composable
fun PairScreen(vm: ClockViewModel) {
    val pairing by vm.pairing.collectAsStateWithLifecycle()
    val computers by vm.computers.collectAsStateWithLifecycle()
    BackHandler { vm.closePairing() }

    Row(
        Modifier.fillMaxSize().background(Palette.ground).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StatusPane(pairing, vm.pairedName, onCancel = vm::cancelPairing, modifier = Modifier.weight(1f).fillMaxHeight())
        ChoicePane(
            computers = computers.values.sortedBy { it.name.lowercase() },
            busy = pairing is Pairing.Waiting,
            onPick = { host, port, name -> vm.pair(host, port, name) },
            onClose = vm::closePairing,
            modifier = Modifier.width(380.dp).fillMaxHeight(),
        )
    }
}

@Composable
private fun StatusPane(pairing: Pairing, pairedName: String?, onCancel: () -> Unit, modifier: Modifier) {
    Column(
        modifier.clip(CardShape).background(Palette.card).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Label("Подключить компьютер", 26.sp, weight = FontWeight.Bold)
        when (pairing) {
            is Pairing.Waiting -> {
                Label("Сверьте код на «${pairing.name}» и нажмите «Подключить»", 15.sp, color = Palette.muted, maxLines = 2)
                Spacer(Modifier.weight(1f))
                Label(pairing.code.toList().joinToString(" "), 72.sp, weight = FontWeight.SemiBold, mono = true, color = Palette.amber)
                Spacer(Modifier.weight(1f))
                TextButton("Отменить", onCancel)
            }
            is Pairing.Done -> {
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.check, 34.dp, Palette.green)
                    Label("Подключено: ${pairing.name}", 24.sp, Modifier.padding(start = 12.dp), weight = FontWeight.SemiBold)
                }
                Spacer(Modifier.weight(1f))
            }
            is Pairing.Failed -> {
                Label(pairing.name, 15.sp, color = Palette.muted)
                Spacer(Modifier.weight(1f))
                Label(pairing.reason, 22.sp, weight = FontWeight.SemiBold, color = Palette.red, maxLines = 3)
                Spacer(Modifier.weight(1f))
                Hint("Выберите компьютер ещё раз справа.")
            }
            Pairing.Idle -> {
                Hint("1. Запустите DeskClock на Маке или Windows.")
                Hint("2. Телефон и компьютер — в одной Wi-Fi (или кабель с adb).")
                Hint("3. Выберите компьютер справа и подтвердите код на нём.")
                Spacer(Modifier.weight(1f))
                if (pairedName != null) Hint("Сейчас часы связаны с «$pairedName». Новая пара заменит её.")
            }
        }
    }
}

@Composable
private fun ChoicePane(
    computers: List<MacFinder.Host>,
    busy: Boolean,
    onPick: (host: String, port: Int, name: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    var address by remember { mutableStateOf("") }
    Column(
        modifier.clip(CardShape).background(Palette.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("В этой Wi-Fi", 13.sp, Modifier.weight(1f), color = Palette.muted)
            TextButton("Закрыть", onClose)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (computers.isEmpty()) {
                item { Hint("Ищу компьютеры с DeskClock…") }
            }
            items(computers, key = { it.name }) { host ->
                ComputerRow(host, enabled = !busy) { onPick(host.address, host.port, host.name) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val submit = { parseAddress(address)?.let { (host, port) -> onPick(host, port, host) } }
            AddressField(address, { address = it }, onDone = { submit() }, modifier = Modifier.weight(1f))
            TextButton("Подключить", { submit() }, enabled = !busy && parseAddress(address) != null)
        }
        TextButton("По кабелю (adb reverse)", { onPick("127.0.0.1", Prefs.PORT, "компьютере по кабелю") }, enabled = !busy)
    }
}

@Composable
private fun ComputerRow(host: MacFinder.Host, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.inner)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Подключить", onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.laptop, 20.dp, Palette.blue)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Label(host.name, 16.sp, weight = FontWeight.SemiBold)
            Label("${osName(host.os)} · ${host.address}", 12.sp, color = Palette.muted, mono = true)
        }
        Icon(Icons.chevronRight, 18.dp, Palette.muted)
    }
}

@Composable
private fun AddressField(value: String, onChange: (String) -> Unit, onDone: () -> Unit, modifier: Modifier) {
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.inner)
            .border(1.dp, Palette.line, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) Label("IP компьютера, напр. 192.168.1.5", 14.sp, color = Palette.dim)
        BasicTextField(
            value = value,
            onValueChange = { onChange(it.take(MAX_ADDRESS)) },
            singleLine = true,
            textStyle = TextStyle(color = Palette.ink, fontSize = 15.sp, fontFamily = Mono),
            cursorBrush = SolidColor(Palette.blue),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onDone() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun TextButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) Palette.line else Palette.line.copy(alpha = 0.4f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Label(text, 14.sp, weight = FontWeight.SemiBold, color = if (enabled) Palette.ink else Palette.dim)
    }
}

@Composable
private fun Hint(text: String, color: Color = Palette.muted) {
    Label(text, 15.sp, color = color, maxLines = 3)
}

private fun osName(os: String?): String = when (os) {
    "mac" -> "macOS"
    "windows" -> "Windows"
    else -> "DeskClock"
}

private const val MAX_ADDRESS = 64

/** «192.168.1.5» или «192.168.1.5:47800» → адрес и порт; всё прочее — null. */
internal fun parseAddress(raw: String): Pair<String, Int>? {
    val text = raw.trim()
    if (text.isEmpty() || text.any { it.isWhitespace() || it == '/' }) return null
    val host = text.substringBeforeLast(':', text)
    val port = if (host.length == text.length) Prefs.PORT else text.substringAfterLast(':').toIntOrNull() ?: return null
    if (host.isEmpty() || port !in 1..65535) return null
    val octets = host.split('.')
    val ipv4 = octets.size == 4 && octets.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
    val name = host.all { it.isLetterOrDigit() || it == '-' || it == '.' } && host.any { it.isLetter() }
    return if (ipv4 || name) host to port else null
}
