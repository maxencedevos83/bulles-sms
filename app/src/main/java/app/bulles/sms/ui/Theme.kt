package app.bulles.sms.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

@Immutable
data class BullesColors(
    val accent: Color,
    val background: Color,
    val groupedBackground: Color,
    val card: Color,
    val text: Color,
    val secondaryText: Color,
    val separator: Color,
    val receivedBubble: Color,
    val receivedText: Color,
    val sentBubble: Brush,
    val sentText: Color,
    val field: Color,
    val danger: Color,
    val success: Color,
    val avatar: Brush,
)

private val Light = BullesColors(
    accent = Color(0xFF0A7AFF),
    background = Color.White,
    groupedBackground = Color(0xFFF2F2F7),
    card = Color.White,
    text = Color.Black,
    secondaryText = Color(0xFF8A8A8E),
    separator = Color(0xFFD1D1D6),
    receivedBubble = Color(0xFFE9E9EB),
    receivedText = Color.Black,
    sentBubble = Brush.verticalGradient(listOf(Color(0xFF3A9BFF), Color(0xFF0A7AFF))),
    sentText = Color.White,
    field = Color(0x1F767680),
    danger = Color(0xFFFF3B30),
    success = Color(0xFF34C759),
    avatar = Brush.verticalGradient(listOf(Color(0xFFA6ADBA), Color(0xFF868C98))),
)

private val Dark = BullesColors(
    accent = Color(0xFF0A84FF),
    background = Color.Black,
    groupedBackground = Color.Black,
    card = Color(0xFF1C1C1E),
    text = Color.White,
    secondaryText = Color(0xFF98989F),
    separator = Color(0xFF38383A),
    receivedBubble = Color(0xFF26252A),
    receivedText = Color.White,
    sentBubble = Brush.verticalGradient(listOf(Color(0xFF3A9BFF), Color(0xFF0A7AFF))),
    sentText = Color.White,
    field = Color(0x3D767680),
    danger = Color(0xFFFF453A),
    success = Color(0xFF30D158),
    avatar = Brush.verticalGradient(listOf(Color(0xFF6E737D), Color(0xFF4F535B))),
)

val LocalBullesColors = staticCompositionLocalOf { Light }

object Bulles {
    val colors: BullesColors
        @Composable get() = LocalBullesColors.current
}

/** Apparence choisie dans les réglages, appliquée immédiatement. */
object Appearance {
    var theme by androidx.compose.runtime.mutableIntStateOf(0)
    var bubbleColor by androidx.compose.runtime.mutableIntStateOf(0)
    var textSize by androidx.compose.runtime.mutableIntStateOf(1)

    fun load(context: android.content.Context) {
        val settings = app.bulles.sms.data.Settings(context)
        theme = settings.theme
        bubbleColor = settings.bubbleColor
        textSize = settings.textSize
    }

    /** Nom, couleur claire, couleur foncée du dégradé des bulles envoyées. */
    val palette = listOf(
        Triple("Bleu", Color(0xFF3A9BFF), Color(0xFF0A7AFF)),
        Triple("Vert", Color(0xFF5FDB7A), Color(0xFF30B94D)),
        Triple("Violet", Color(0xFFB57BFF), Color(0xFF8A44EC)),
        Triple("Rose", Color(0xFFFF6FA8), Color(0xFFF2286E)),
        Triple("Orange", Color(0xFFFFB04A), Color(0xFFF08A00)),
        Triple("Graphite", Color(0xFF8E8E93), Color(0xFF5A5A5F)),
    )

    val textScales = listOf("Petit" to 0.88f, "Normal" to 1f, "Grand" to 1.15f, "Très grand" to 1.3f)
}

@Composable
fun BullesTheme(content: @Composable () -> Unit) {
    val dark = when (Appearance.theme) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val base = if (dark) Dark else Light
    val (_, top, bottom) = Appearance.palette.getOrElse(Appearance.bubbleColor) { Appearance.palette[0] }
    val colors = if (Appearance.bubbleColor == 0) base else base.copy(
        accent = bottom,
        sentBubble = Brush.verticalGradient(listOf(top, bottom)),
    )
    val scheme = if (dark) {
        darkColorScheme(primary = colors.accent, background = colors.background, surface = colors.background)
    } else {
        lightColorScheme(primary = colors.accent, background = colors.background, surface = colors.background)
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scale = Appearance.textScales.getOrElse(Appearance.textSize) { Appearance.textScales[1] }.second
    CompositionLocalProvider(
        LocalBullesColors provides colors,
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale * scale),
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
