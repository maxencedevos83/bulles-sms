package app.bulles.sms.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bulles.sms.data.ContactMatch
import app.bulles.sms.data.Contacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Nouveau message : on choisit un contact ou on tape un numéro, puis on écrit.
 * L'envoi ouvre la conversation correspondante.
 */
@Composable
fun NewMessageScreen(
    initialDraft: String,
    onCancel: () -> Unit,
    onSend: (address: String, body: String) -> Unit,
) {
    val context = LocalContext.current
    val colors = Bulles.colors
    var recipient by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenName by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf(initialDraft) }
    val focus = remember { FocusRequester() }

    val suggestions by produceState(initialValue = emptyList<ContactMatch>(), recipient) {
        value = withContext(Dispatchers.IO) { Contacts.search(context, recipient) }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val address = chosen ?: recipient.trim().takeIf { r -> r.any { it.isDigit() } }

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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("À :", color = colors.secondaryText, fontSize = 17.sp)
            Spacer(Modifier.width(8.dp))
            if (chosen != null) {
                Text(
                    chosenName ?: chosen.orEmpty(),
                    color = colors.accent,
                    fontSize = 17.sp,
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            chosen = null
                            chosenName = null
                        },
                )
            } else {
                BasicTextField(
                    value = recipient,
                    onValueChange = { recipient = it },
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focus),
                )
            }
        }
        Hairline()

        LazyColumn(Modifier.weight(1f)) {
            if (chosen == null) {
                items(suggestions, key = { it.number }) { s ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                chosen = s.number
                                chosenName = s.name
                                recipient = ""
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(s.name, color = colors.text, fontSize = 17.sp)
                        Text(s.number, color = colors.secondaryText, fontSize = 14.sp)
                    }
                    Hairline(Modifier.padding(start = 16.dp))
                }
            }
        }

        ComposerBar(
            text = draft,
            onTextChange = { draft = it },
            enabled = address != null,
            onSend = {
                val body = draft.trim()
                if (address != null && body.isNotEmpty()) onSend(address, body)
            },
        )
    }
}
