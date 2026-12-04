package org.sleepycoffee.deskclock.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import org.sleepycoffee.deskclock.R

/** Цвета макета «Второй экран Мака». */
object Palette {
    val ground = Color(0xFF0D0F11)
    val card = Color(0xFF16191C)
    val inner = Color(0xFF1E2226)
    val line = Color(0xFF23272C)
    val ink = Color(0xFFE9ECEF)
    val muted = Color(0xFF99A1AA)
    val dim = Color(0xFF4A5058)
    val blue = Color(0xFF6EA8FE)
    val amber = Color(0xFFF2A65A)
    val amberInk = Color(0xFF1A1206)
    val green = Color(0xFF4CC38A)
    val red = Color(0xFFF0524A)
    val redText = Color(0xFFFF7A72)
    val dawn = Color(0xFFF2A359)
    val dawnInk = Color(0xFF2A1608)
}

val Onest = FontFamily(
    Font(R.font.onest_regular, FontWeight.Normal),
    Font(R.font.onest_medium, FontWeight.Medium),
    Font(R.font.onest_semibold, FontWeight.SemiBold),
    Font(R.font.onest_bold, FontWeight.Bold),
)

val Mono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold),
)

val CardShape = RoundedCornerShape(20.dp)

@Composable
fun Label(
    text: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Palette.ink,
    mono: Boolean = false,
    maxLines: Int = 1,
    letterSpacing: TextUnit = TextUnit.Unspecified,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = size,
            fontWeight = weight,
            fontFamily = if (mono) Mono else Onest,
            letterSpacing = letterSpacing,
            lineHeight = size * LINE_HEIGHT,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

private const val LINE_HEIGHT = 1.25f

@Composable
fun Icon(vector: ImageVector, size: Dp, color: Color, modifier: Modifier = Modifier) {
    Image(
        painter = rememberVectorPainter(vector),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(color),
    )
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(color))
}

/** Круглая кнопка 44 dp со значком — палец попадает с первого раза. */
@Composable
fun IconButton(
    vector: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = Palette.line,
    tint: Color = Palette.ink,
    enabled: Boolean = true,
    iconSize: Dp = 18.dp,
) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (enabled) background else background.copy(alpha = 0.5f))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(vector, iconSize, if (enabled) tint else tint.copy(alpha = 0.4f))
    }
}

/** Две точки страниц; нажатие листает. */
@Composable
fun PageDots(selected: Int, onClick: () -> Unit, modifier: Modifier = Modifier, glass: Boolean = false) {
    Row(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (glass) Color(0x8C080A18) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = "Другая страница", onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(2) { index -> Dot(if (index == selected) Palette.ink else Palette.dim, 6.dp) }
    }
}

@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier) {
    val shift by animateFloatAsState(if (on) 16f else 0f, label = "toggle")
    Box(
        modifier
            .size(40.dp, 24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (on) Palette.green else Color(0xFF3A3F45)),
    ) {
        Box(
            Modifier
                .padding(3.dp)
                .offset(x = shift.dp)
                .size(18.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** Значки из набора Lucide (ISC), сетка 24×24. */
object Icons {
    val mic = stroke("M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z", "M19 10v2a7 7 0 0 1-14 0v-2", "M12 19v3")
    val stop = fill("M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2Z")
    val bell = stroke("M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9", "M10.3 21a1.94 1.94 0 0 0 3.4 0")
    val calendar = stroke("M5 4h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z", "M16 2v4", "M8 2v4", "M3 10h18")
    val checkSquare = stroke("m9 11 3 3L22 4", "M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11")
    val check = stroke("M20 6 9 17l-5-5", width = 2.5f)
    val shield = stroke("M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10")
    val send = stroke("m22 2-7 20-4-9-9-4Z", "M22 2 11 13")
    val cloudRain = stroke("M4 14.9A7 7 0 1 1 15.7 8h1.8a4.5 4.5 0 0 1 2.5 8.2", "M16 14v6", "M8 14v6", "M12 16v6")
    val terminal = stroke("M4 17l6-6-6-6", "M12 19h8")
    val laptop = stroke("M5 4h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z", "M2 20h20")
    val chevronLeft = stroke("m15 18-6-6 6-6")
    val chevronRight = stroke("m9 18 6-6-6-6")
    val minus = stroke("M5 12h14", width = 2.25f)
    val plus = stroke("M5 12h14", "M12 5v14", width = 2.25f)
    val skipBack = stroke("M19 20 9 12l10-8v16Z", "M5 19V5")
    val skipForward = stroke("M5 4l10 8-10 8V4Z", "M19 5v14")
    val play = fill("M7 4l13 8-13 8Z")
    val pause = fill("M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z", "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z")

    private fun builder() = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)

    private fun stroke(vararg paths: String, width: Float = 2f): ImageVector = builder().apply {
        paths.forEach { data ->
            addPath(
                pathData = PathParser().parsePathString(data).toNodes(),
                stroke = SolidColor(Color.White),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    private fun fill(vararg paths: String): ImageVector = builder().apply {
        paths.forEach { data -> addPath(pathData = PathParser().parsePathString(data).toNodes(), fill = SolidColor(Color.White)) }
    }.build()
}
