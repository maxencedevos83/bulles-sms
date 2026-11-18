package app.bulles.sms.ui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bulles.sms.data.ContactMatch
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.Phone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class Recipient(val number: String, val name: String?)

/**
 * Nouveau message : un ou plusieurs destinataires (contacts ou numéros), puis le texte
 * et d'éventuelles photos. Plusieurs destinataires = conversation de groupe en MMS.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewMessageScreen(
    initialDraft: String,
    onCancel: () -> Unit,
    onSend: (address: String, body: String, images: List<Uri>, extras: List<app.bulles.sms.data.NewAttachment>) -> Unit,
    initialImages: List<Uri> = emptyList(),
    initialExtras: List<app.bulles.sms.data.NewAttachment> = emptyList(),
) {
    val context = LocalContext.current
    val colors = Bulles.colors
    var query by rememberSaveable { mutableStateOf("") }
    var recipients by remember { mutableStateOf(emptyList<Recipient>()) }
    var draft by rememberSaveable { mutableStateOf(initialDraft) }
    var images by remember { mutableStateOf(initialImages) }
    var extras by remember { mutableStateOf(initialExtras) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    var dialPad by rememberSaveable { mutableStateOf(false) }
    var permissionAsked by rememberSaveable { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        Contacts.clearCache()
        reload++
    }
    val contacts by produceState(initialValue = emptyList<ContactMatch>(), reload) {
        value = withContext(Dispatchers.IO) { Contacts.all(context) }
    }
    val suggestions = remember(contacts, query, recipients) {
        val chosen = recipients.map { Phone.singleKey(it.number) }.toSet()
        Contacts.filter(contacts, query).filter { Phone.singleKey(it.number) !in chosen }
    }
    LaunchedEffect(dialPad) {
        // Relance le clavier pour qu'il prenne le nouveau type (lettres ou chiffres).
        focusManager.clearFocus()
        delay(60)
        focus.requestFocus()
    }
    LaunchedEffect(Unit) {
        if (!Contacts.hasPermission(context) && !permissionAsked) {
            permissionAsked = true
            askContacts.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    fun add(number: String, name: String?) {
        if (recipients.none { Phone.singleKey(it.number) == Phone.singleKey(number) }) {
            recipients = recipients + Recipient(number, name)
        }
        query = ""
    }

    fun commitTyped() {
        val typed = query.trim()
        if (typed.any { it.isDigit() } && typed.none { it.isLetter() }) {
            add(typed, null)
        } else {
            suggestions.firstOrNull()?.let { add(it.number, it.name) }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                "Nouveau message",
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center),
            )
            Text(
                "Annuler",
                color = colors.accent,
                fontSize = 17.sp,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clickable(onClick = onCancel),
            )
        }
        Hairline()
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("À :", color = colors.secondaryText, fontSize = 17.sp)
            Spacer(Modifier.width(8.dp))
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (r in recipients) {
                    Text(
                        r.name ?: r.number,
                        color = colors.accent,
                        fontSize = 16.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.accent.copy(alpha = 0.12f))
                            .clickable { recipients = recipients - r }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { value ->
                        if (value.endsWith(",") || value.endsWith(";")) {
                            query = value.dropLast(1)
                            commitTyped()
                        } else {
                            query = value
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (dialPad) KeyboardType.Phone else KeyboardType.Text,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { commitTyped() }),
                    modifier = Modifier
                        .widthIn(min = 120.dp)
                        .padding(vertical = 3.dp)
                        .focusRequester(focus),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty() && recipients.isEmpty()) {
                                Text("Nom ou numéro", color = colors.secondaryText, fontSize = 17.sp)
                            }
                            inner()
                        }
                    },
                )
            }
            Spacer(Modifier.width(8.dp))
            // Bascule clavier lettres / pavé numérique.
            Text(
                if (dialPad) "ABC" else "123",
                color = colors.accent,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { dialPad = !dialPad }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Hairline()

        val typedNumber = query.trim().takeIf { q -> q.any { it.isDigit() } && q.none { it.isLetter() } }
        LazyColumn(Modifier.weight(1f)) {
            if (!Contacts.hasPermission(context) && contacts.isEmpty()) {
                item("permission") {
                    Text(
                        "Autoriser l'accès aux contacts pour les rechercher",
                        color = colors.accent,
                        fontSize = 16.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { askContacts.launch(Manifest.permission.READ_CONTACTS) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                    Hairline(Modifier.padding(start = 16.dp))
                }
            }
            if (typedNumber != null) {
                item("typed") {
                    Text(
                        "Envoyer à $typedNumber",
                        color = colors.accent,
                        fontSize = 17.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { add(typedNumber, null) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                    Hairline(Modifier.padding(start = 16.dp))
                }
            }
            items(suggestions, key = { it.name + "|" + it.number }) { s ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { add(s.number, s.name) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(s.name, 40.dp, address = s.number)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = colors.text, fontSize = 17.sp, maxLines = 1)
                        Text(
                            listOfNotNull(s.label, s.number).joinToString(" · "),
                            color = colors.secondaryText,
                            fontSize = 14.sp,
                            maxLines = 1,
                        )
                    }
                }
                Hairline(Modifier.padding(start = 68.dp))
            }
            if (query.isNotBlank() && suggestions.isEmpty() && typedNumber == null && contacts.isNotEmpty()) {
                item("none") {
                    Text(
                        "Aucun contact trouvé",
                        color = colors.secondaryText,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }

        val all = recipients.map { it.number } + listOfNotNull(typedNumber)
        ComposerBar(
            text = draft,
            onTextChange = { draft = it },
            enabled = all.isNotEmpty(),
            images = images,
            onImagesChange = { images = it },
            extras = extras,
            onExtrasChange = { extras = it },
            onSend = {
                val body = draft.trim()
                if (all.isNotEmpty() && (body.isNotEmpty() || images.isNotEmpty() || extras.isNotEmpty())) {
                    onSend(Phone.join(all), body, images, extras)
                }
            },
        )
    }
}
