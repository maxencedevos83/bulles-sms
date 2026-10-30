package app.bulles.sms.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.Conversation
import app.bulles.sms.data.Phone
import app.bulles.sms.data.SystemImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ConversationRow(val conversation: Conversation, val name: String?, val group: Boolean)

@Composable
fun ConversationListScreen(
    onOpen: (String) -> Unit,
    onCompose: () -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val repo = remember { BullesApp.repo(context) }
    val colors = Bulles.colors
    val version by repo.changes.collectAsState()
    val importing by SystemImport.running.collectAsState()
    val rows by produceState(initialValue = emptyList<ConversationRow>(), version) {
        value = withContext(Dispatchers.IO) {
            repo.conversations().map { c ->
                val name = if (Phone.isGroup(c.address)) {
                    Phone.split(c.address).joinToString(", ") { Contacts.name(context, it) ?: it }
                } else {
                    Contacts.name(context, c.address)
                }
                ConversationRow(c, name, Phone.isGroup(c.address))
            }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var toDelete by remember { mutableStateOf<ConversationRow?>(null) }

    val filtered = if (query.isBlank()) rows else rows.filter { row ->
        row.name?.contains(query, ignoreCase = true) == true ||
            row.conversation.address.contains(query) ||
            row.conversation.lastBody.contains(query, ignoreCase = true)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onSettings) {
                Icon(Icons.Outlined.Settings, contentDescription = "Réglages", tint = colors.accent)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onCompose) {
                Icon(Icons.Outlined.Edit, contentDescription = "Nouveau message", tint = colors.accent)
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text(
                    "Messages",
                    color = colors.text,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp),
                )
                SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (importing) {
                    Text(
                        "Récupération des messages du téléphone… Cela peut prendre une minute.",
                        color = colors.secondaryText,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        when {
                            importing -> ""
                            query.isBlank() -> "Aucune conversation"
                            else -> "Aucun résultat"
                        },
                        color = colors.secondaryText,
                        fontSize = 17.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 80.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            items(filtered, key = { it.conversation.key }) { row ->
                ConversationItem(
                    row = row,
                    onClick = { onOpen(row.conversation.address) },
                    onLongClick = { toDelete = row },
                )
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }

    toDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Supprimer la conversation ?") },
            text = { Text("Tous les messages avec ${row.name ?: row.conversation.address} seront effacés de cet appareil.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch(Dispatchers.IO) { repo.deleteConversation(row.conversation.key) }
                    toDelete = null
                }) { Text("Supprimer", color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { toDelete = null }) { Text("Annuler") }
            },
        )
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = Bulles.colors
    Row(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .background(colors.field, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.secondaryText, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Rechercher", color = colors.secondaryText, fontSize = 17.sp)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 17.sp),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationItem(row: ConversationRow, onClick: () -> Unit, onLongClick: () -> Unit) {
    val colors = Bulles.colors
    val c = row.conversation
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(14.dp), contentAlignment = Alignment.Center) {
            if (c.unread > 0) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(colors.accent, CircleShape)
                )
            }
        }
        Avatar(if (row.group) null else row.name, 46.dp, Modifier.padding(vertical = 10.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.padding(top = 10.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    row.name ?: c.address,
                    color = colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(Format.listDate(c.lastDate), color = colors.secondaryText, fontSize = 15.sp)
                Chevron()
            }
            Text(
                (if (c.lastOutgoing) "Vous : " else "") + c.lastBody.ifBlank { if (c.lastHasImage) "Photo" else "MMS" },
                color = colors.secondaryText,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 19.sp,
                modifier = Modifier.padding(end = 16.dp, top = 1.dp, bottom = 10.dp),
            )
            Hairline()
        }
    }
}
