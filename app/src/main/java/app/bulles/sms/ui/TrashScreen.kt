package app.bulles.sms.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.MessageRepository
import app.bulles.sms.data.Phone
import app.bulles.sms.data.TrashedMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** « Récemment supprimés » : messages récupérables pendant 30 jours, puis effacés pour de bon. */
@Composable
fun TrashScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { BullesApp.repo(context) }
    val colors = Bulles.colors
    val scope = rememberCoroutineScope()
    val version by repo.changes.collectAsState()
    val trashed by produceState(initialValue = emptyList<TrashedMessage>(), version) {
        value = withContext(Dispatchers.IO) { repo.trashed() }
    }
    val groups = remember(trashed) { trashed.groupBy { Phone.key(it.address) }.values.toList() }
    var selected by remember { mutableStateOf<TrashedMessage?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }

    fun restore(ids: List<Long>) = scope.launch(Dispatchers.IO) { repo.restore(ids) }
    fun purge(ids: List<Long>) = scope.launch(Dispatchers.IO) { repo.purgeTrash(ids) }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackChevron()
                Spacer(Modifier.width(6.dp))
                Text("Réglages", color = colors.accent, fontSize = 17.sp)
            }
            Spacer(Modifier.weight(1f))
            if (trashed.isNotEmpty()) {
                Text(
                    "Tout récupérer",
                    color = colors.accent,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { restore(trashed.map { it.id }) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                )
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            item {
                Text(
                    "Récemment supprimés",
                    color = colors.text,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                )
                Text(
                    "Les messages restent ici ${MessageRepository.TRASH_DAYS} jours, chiffrés, puis sont effacés définitivement. Touchez un message pour le récupérer.",
                    color = colors.secondaryText,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
                if (trashed.isEmpty()) {
                    Text(
                        "Aucun message supprimé",
                        color = colors.secondaryText,
                        fontSize = 17.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 80.dp),
                    )
                }
            }
            for (group in groups) {
                val first = group.first()
                item("g-" + Phone.key(first.address)) {
                    val name = remember(first.address) {
                        if (Phone.isGroup(first.address)) {
                            Phone.split(first.address).joinToString(", ") { Contacts.name(context, it) ?: it }
                        } else {
                            Contacts.name(context, first.address) ?: first.address
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 4.dp, top = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            name,
                            color = colors.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (group.size > 1) {
                            Text(
                                "Récupérer les ${group.size}",
                                color = colors.accent,
                                fontSize = 15.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { restore(group.map { it.id }) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                items(group, key = { "m-${it.id}" }) { m ->
                    val daysLeft = MessageRepository.TRASH_DAYS - ((System.currentTimeMillis() - m.deletedAt) / 86_400_000L).toInt()
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { selected = m }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            (if (m.outgoing) "Moi : " else "") + m.body.ifBlank { attachmentLabel(m.attachmentMime) },
                            color = colors.text,
                            fontSize = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            Format.separator(m.date) + " · " + if (daysLeft <= 1) "effacé demain" else "$daysLeft jours restants",
                            color = colors.secondaryText,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        if (trashed.isNotEmpty()) {
            Hairline()
            Text(
                "Tout supprimer définitivement",
                color = colors.danger,
                fontSize = 17.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { confirmEmpty = true }
                    .navigationBarsPadding()
                    .padding(vertical = 14.dp),
            )
        }
    }

    selected?.let { m ->
        AlertDialog(
            onDismissRequest = { selected = null },
            text = { Text(m.body.ifBlank { attachmentLabel(m.attachmentMime) }, maxLines = 8, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = {
                    restore(listOf(m.id))
                    selected = null
                }) { Text("Récupérer") }
            },
            dismissButton = {
                TextButton(onClick = {
                    purge(listOf(m.id))
                    selected = null
                }) { Text("Supprimer définitivement", color = colors.danger) }
            },
        )
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Tout supprimer définitivement ?") },
            text = { Text("${trashed.size} messages seront effacés de cet appareil. Cette action est irréversible.") },
            confirmButton = {
                TextButton(onClick = {
                    purge(trashed.map { it.id })
                    confirmEmpty = false
                }) { Text("Tout supprimer", color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Annuler") } },
        )
    }
}

private fun attachmentLabel(mime: String?): String = when {
    mime == null -> "Message vide"
    mime.startsWith("image/") -> "📷 Photo"
    mime.startsWith("video/") -> "🎬 Vidéo"
    mime.startsWith("audio/") -> "🎤 Message vocal"
    else -> "📎 Pièce jointe"
}
