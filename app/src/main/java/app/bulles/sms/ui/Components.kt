package app.bulles.sms.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.getValue
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.setValue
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
fun Avatar(name: String?, size: Dp, modifier: Modifier = Modifier, address: String? = null) {
    val initials = name?.takeIf { n -> n.firstOrNull()?.isLetter() == true }?.let(Format::initials)
    val photo = address?.let { rememberAvatarPhoto(it) }?.value
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Bulles.colors.avatar),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (initials.isNullOrEmpty()) {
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
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun SendButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    val accent = Bulles.colors.accent
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(if (enabled) accent else Bulles.colors.separator)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick),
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

/** Barre de saisie arrondie avec bouton photo et bouton d'envoi intégré. */
@Composable
fun ComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    enabled: Boolean = true,
    images: List<Uri> = emptyList(),
    onImagesChange: ((List<Uri>) -> Unit)? = null,
    modifier: Modifier = Modifier,
    extras: List<app.bulles.sms.data.NewAttachment> = emptyList(),
    onExtrasChange: ((List<app.bulles.sms.data.NewAttachment>) -> Unit)? = null,
    onSchedule: (() -> Unit)? = null,
    simId: Int? = null,
    onSimChange: ((Int) -> Unit)? = null,
    onQuickReply: ((String) -> Unit)? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var quickMenu by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var attachMenu by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var recording by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            MediaFiles.readVideo(context, uri)
                .onSuccess { onExtrasChange?.invoke(extras + it) }
                .onFailure { android.widget.Toast.makeText(context, it.message, android.widget.Toast.LENGTH_LONG).show() }
        }
    }
    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) {
            val card = MediaFiles.readContact(context, uri)
            if (card != null) onExtrasChange?.invoke(extras + card)
            else android.widget.Toast.makeText(context, "Contact illisible.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    if (recording) {
        VoiceRecorderDialog(onDismiss = { recording = false }, onRecorded = { onExtrasChange?.invoke(extras + it) })
    }
    val colors = Bulles.colors
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES)
    ) { picked ->
        if (picked.isNotEmpty()) onImagesChange?.invoke((images + picked).distinct().take(MAX_IMAGES))
    }
    val canSend = text.isNotBlank() || images.isNotEmpty() || extras.isNotEmpty()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (onQuickReply != null) {
            Box(
                Modifier
                    .padding(end = 6.dp, bottom = 2.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.field)
                    .clickable { quickMenu = true },
                contentAlignment = Alignment.Center,
            ) {
                Text("⚡", fontSize = 15.sp)
                androidx.compose.material3.DropdownMenu(expanded = quickMenu, onDismissRequest = { quickMenu = false }) {
                    Text(
                        "Réponses rapides",
                        color = colors.secondaryText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    for (reply in app.bulles.sms.data.Settings(context).quickReplies) {
                        androidx.compose.material3.DropdownMenuItem(text = { Text(reply) }, onClick = {
                            quickMenu = false
                            onQuickReply(reply)
                        })
                    }
                    Text(
                        "Modifiez-les dans Réglages › Réponses rapides",
                        color = colors.secondaryText,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
        }
        if (onImagesChange != null) {
            Box(
                Modifier
                    .padding(end = 8.dp, bottom = 2.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.field)
                    .clickable {
                        if (onExtrasChange != null) {
                            attachMenu = true
                        } else {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Ajouter une pièce jointe", tint = colors.secondaryText, modifier = Modifier.size(22.dp))
                androidx.compose.material3.DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("📷  Photos") }, onClick = {
                        attachMenu = false
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("🎬  Vidéo") }, onClick = {
                        attachMenu = false
                        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("🎤  Message vocal") }, onClick = {
                        attachMenu = false
                        recording = true
                    })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("👤  Contact") }, onClick = {
                        attachMenu = false
                        contactPicker.launch(null)
                    })
                }
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .border(1.dp, colors.separator, RoundedCornerShape(18.dp))
        ) {
            if (extras.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (extra in extras) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.field)
                                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val label = when (app.bulles.sms.mms.MediaKind.of(extra.mime)) {
                                app.bulles.sms.mms.MediaKind.VIDEO -> "🎬 Vidéo"
                                app.bulles.sms.mms.MediaKind.AUDIO -> "🎤 Message vocal"
                                app.bulles.sms.mms.MediaKind.CONTACT -> "👤 " + (app.bulles.sms.mms.MediaKind.contactName(extra.data) ?: "Contact")
                                else -> "📎 Pièce jointe"
                            }
                            Text(label, color = colors.text, fontSize = 14.sp)
                            Box(
                                Modifier
                                    .padding(start = 4.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .clickable { onExtrasChange?.invoke(extras - extra) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Retirer", tint = colors.secondaryText, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
            if (images.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (uri in images) {
                        Box {
                            val thumb by rememberUriThumbnail(uri)
                            Box(
                                Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.field)
                            ) {
                                thumb?.let {
                                    Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                }
                            }
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x99000000))
                                    .clickable { onImagesChange?.invoke(images - uri) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Retirer", tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 36.dp)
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
                        Text("Message", color = colors.secondaryText, fontSize = 17.sp)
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
                SimChip(simId, onSimChange)
                if (canSend) {
                    SendButton(enabled = enabled, onClick = onSend, onLongClick = onSchedule)
                }
            }
        }
    }
}

private const val MAX_IMAGES = 5

/** Pastille « SIM 1 / SIM 2 » à côté du bouton d'envoi (téléphones double SIM uniquement). */
@Composable
fun SimChip(selected: Int? = null, onSelect: ((Int) -> Unit)? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val cards = androidx.compose.runtime.remember { app.bulles.sms.sms.Sim.cards(context) }
    if (cards.size < 2) return
    val settings = androidx.compose.runtime.remember { app.bulles.sms.data.Settings(context) }
    var global by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(settings.simSubscriptionId) }
    // Dans une conversation : SIM de la conversation ; sinon : réglage général.
    val chosen = if (onSelect != null) (selected ?: global) else global
    var menu by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val colors = Bulles.colors
    val current = cards.indexOfFirst { it.subscriptionId == chosen }
    Box {
        Text(
            if (current >= 0) "SIM ${current + 1}" else "SIM",
            color = colors.accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(bottom = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, colors.accent, RoundedCornerShape(10.dp))
                .clickable { menu = true }
                .padding(horizontal = 7.dp, vertical = 3.dp),
        )
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            val options = (if (onSelect == null) listOf(-1 to "Automatique") else emptyList()) + cards.map { it.subscriptionId to it.label }
            for ((id, label) in options) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text((if (id == chosen) "✓  " else "     ") + label) },
                    onClick = {
                        if (onSelect != null) {
                            onSelect(id)
                        } else {
                            settings.simSubscriptionId = id
                            global = id
                        }
                        menu = false
                    },
                )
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
