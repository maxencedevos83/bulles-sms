package app.bulles.sms.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Avatar(name: String?, size: Dp, modifier: Modifier = Modifier) {
    val initials = name?.takeIf { n -> n.firstOrNull()?.isLetter() == true }?.let(Format::initials)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Bulles.colors.avatar),
        contentAlignment = Alignment.Center,
    ) {
        if (initials.isNullOrEmpty()) {
            Icon(
                Icons.Filled.Person,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(size * 0.62f),
            )
        } else {
            Text(
                initials,
                color = Color.White,
                fontSize = (size.value * 0.4f).sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** Petit chevron "›" gris, comme dans les listes. */
@Composable
fun Chevron(color: Color = Bulles.colors.secondaryText, modifier: Modifier = Modifier) {
    Canvas(modifier.size(width = 8.dp, height = 13.dp)) {
        val stroke = 2.dp.toPx()
        drawLine(color, Offset(1f, 1f), Offset(size.width - 1f, size.height / 2), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - 1f, size.height / 2), Offset(1f, size.height - 1f), stroke, StrokeCap.Round)
    }
}

/** Chevron de retour bleu "‹". */
@Composable
fun BackChevron(modifier: Modifier = Modifier) {
    val color = Bulles.colors.accent
    Canvas(modifier.size(width = 12.dp, height = 21.dp)) {
        val stroke = 3.dp.toPx()
        drawLine(color, Offset(size.width - 2f, 2f), Offset(2f, size.height / 2), stroke, StrokeCap.Round)
        drawLine(color, Offset(2f, size.height / 2), Offset(size.width - 2f, size.height - 2f), stroke, StrokeCap.Round)
    }
}

@Composable
fun SendButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = Bulles.colors.accent
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(if (enabled) accent else Bulles.colors.separator)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(14.dp)) {
            val stroke = 2.4.dp.toPx()
            val cx = size.width / 2
            drawLine(Color.White, Offset(cx, size.height), Offset(cx, 1f), stroke, StrokeCap.Round)
            drawLine(Color.White, Offset(cx, 1f), Offset(1f, size.height * 0.45f), stroke, StrokeCap.Round)
            drawLine(Color.White, Offset(cx, 1f), Offset(size.width - 1f, size.height * 0.45f), stroke, StrokeCap.Round)
        }
    }
}

/** Barre de saisie arrondie avec bouton d'envoi intégré. */
@Composable
fun ComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = Bulles.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 36.dp)
                .border(1.dp, colors.separator, RoundedCornerShape(18.dp))
                .padding(start = 14.dp, end = 3.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .padding(vertical = 5.dp)
            ) {
                if (text.isEmpty()) {
                    Text("SMS", color = colors.secondaryText, fontSize = 17.sp)
                }
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (text.isNotBlank()) {
                SendButton(enabled = enabled, onClick = onSend)
            }
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(Bulles.colors.separator)
    )
}
