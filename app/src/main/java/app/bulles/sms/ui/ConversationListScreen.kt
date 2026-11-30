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
import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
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
import app.bulles.sms.data.SearchHit
import app.bulles.sms.data.SystemImport
import androidx.compose.foundation.clickable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ConversationRow(val conversation: Conversation, val name: String?, val group: Boolean)

/** Dernière liste affichée, gardée en mémoire : la liste réapparaît instantanément à la réouverture. */
@Volatile
private var cachedRows: List<ConversationRow> = emptyList()

private fun loadRows(context: android.content.Context, repo: app.bulles.sms.data.MessageRepository): List<ConversationRow> =
    repo.conversations().map { c ->
        val name = if (Phone.isGroup(c.address)) {
            c.groupName ?: Phone.split(c.address).joinToString(", ") { Contacts.name(context, it) ?: it }
        } else {
            Contacts.name(context, c.address)
        }
        ConversationRow(c, name, Phone.isGroup(c.address))
    }.also { cachedRows = it }

/** Précharge la liste des conversations et les noms des contacts (appelé hors du fil principal). */
fun prewarmConversations(context: android.content.Context) {
    loadRows(context, BullesApp.repo(context))
}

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
    val rows by produceState(initialValue = cachedRows, version) {
        value = withContext(Dispatchers.IO) { loadRows(context, repo) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    // 0 = boîte de réception, 1 = archivées, 2 = expéditeurs inconnus, 3 = masquées (après empreinte)
    var folder by rememberSaveable { mutableStateOf(0) }
    val showArchived = folder != 0
    val scope = rememberCoroutineScope()
    var toDelete by remember { mutableStateOf<ConversationRow?>(null) }
    var actions by remember { mutableStateOf<ConversationRow?>(null) }
    var markAllRead by remember { mutableStateOf(false) }
    BackHandler(enabled = showArchived) { folder = 0 }

    // Onglets par SIM (Perso / Travail), seulement avec deux cartes SIM.
    val cards = remember { app.bulles.sms.sms.Sim.cards(context) }
    val settings = remember { app.bulles.sms.data.Settings(context) }
    var tab by rememberSaveable { mutableStateOf(0) }
    var tabNames by remember { mutableStateOf(cards.indices.map { settings.tabName(it) }) }
    var renameTab by remember { mutableStateOf<Int?>(null) }
    val tabs = cards.size >= 2
    fun tabOf(c: Conversation): Int = cards.indexOfFirst { it.subscriptionId == c.subId }.coerceAtLeast(0)

    val searching = query.isNotBlank()
    val filtered = if (!searching) {
        rows.filter { r ->
            when (folder) {
                1 -> r.conversation.archived && !r.conversation.hidden
                2 -> r.conversation.unknown && !r.conversation.archived && !r.conversation.hidden
                3 -> r.conversation.hidden
                else -> !r.conversation.archived && !r.conversation.unknown && !r.conversation.hidden && (!tabs || tabOf(r.conversation) == tab)
            }
        }
    } else {
        rows.filter { row ->
            (folder == 3 || !row.conversation.hidden) &&
                (row.name?.contains(query, ignoreCase = true) == true || row.conversation.address.contains(query))
        }
    }
    val visibleRows = rows.filter { !it.conversation.hidden }
    val hiddenKeys = remember(rows) { rows.filter { it.conversation.hidden }.map { it.conversation.key }.toSet() }
    val archivedCount = visibleRows.count { it.conversation.archived }
    val unknownCount = visibleRows.count { it.conversation.unknown && !it.conversation.archived }
    val unknownUnread = visibleRows.count { it.conversation.unknown && !it.conversation.archived && it.conversation.unread > 0 }
    val names = remember(rows) { rows.associate { it.conversation.key to (it.name ?: it.conversation.address) } }
    val allHits by produceState(initialValue = emptyList<SearchHit>(), query, version) {
        value = if (query.trim().length < 2) emptyList() else withContext(Dispatchers.IO) { repo.search(query) }
    }
    // Les messages des conversations masquées n'apparaissent dans la recherche qu'une fois déverrouillées.
    val hits = if (folder == 3) allHits else allHits.filter { Phone.key(it.address) !in hiddenKeys }
    val activity = context as? androidx.fragment.app.FragmentActivity
    fun openHidden() {
        if (activity == null) folder = 3
        else app.bulles.sms.security.AppLock.authenticate(activity, "Conversations masquées") { folder = 3 }
    }

    fun archive(row: ConversationRow) {
        scope.launch(Dispatchers.IO) { repo.setArchived(row.conversation.key, !row.conversation.archived) }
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
            if (showArchived) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { folder = 0 }
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BackChevron()
                    Spacer(Modifier.width(6.dp))
                    Text("Messages", color = colors.accent, fontSize = 17.sp)
                }
            } else {
                IconButton(onClick = onSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Réglages", tint = colors.accent)
                }
            }
            Spacer(Modifier.weight(1f))
            if (!showArchived && rows.any { it.conversation.unread > 0 }) {
                Text(
                    "Tout marquer comme lu",
                    color = colors.accent,
                    fontSize = 16.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { markAllRead = true }
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                )
            }
            IconButton(onClick = onCompose) {
                Icon(Icons.Outlined.Edit, contentDescription = "Nouveau message", tint = colors.accent)
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text(
                    when (folder) {
                        1 -> "Archivées"
                        2 -> "Inconnus"
                        3 -> "Masquées"
                        else -> "Messages"
                    },
                    color = colors.text,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp),
                )
                SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (folder == 0 && !searching) {
                    NotificationWarning(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                }
                if (tabs && folder == 0 && !searching) {
                    SimTabs(
                        names = cards.mapIndexed { i, _ -> "SIM ${i + 1} · " + tabNames.getOrElse(i) { "" } },
                        unread = cards.indices.map { i ->
                            visibleRows.count { r ->
                                !r.conversation.archived && !r.conversation.unknown && r.conversation.unread > 0 && tabOf(r.conversation) == i
                            }
                        },
                        selected = tab,
                        onSelect = { tab = it },
                        onRename = { renameTab = it },
                    )
                }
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
            if (filtered.isEmpty() && hits.isEmpty()) {
                item {
                    Text(
                        when {
                            importing -> ""
                            folder == 1 && !searching -> "Aucune conversation archivée"
                            folder == 2 && !searching -> "Aucun message d'expéditeur inconnu"
                            folder == 3 && !searching -> "Aucune conversation masquée"
                            !searching -> "Aucune conversation"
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
            if (!searching && folder == 0 && unknownCount > 0) {
                item("unknown") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { folder = 2 }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Expéditeurs inconnus", color = colors.accent, fontSize = 17.sp, modifier = Modifier.weight(1f))
                        Text(if (unknownUnread > 0) "$unknownUnread non lus" else "$unknownCount", color = colors.secondaryText, fontSize = 17.sp)
                        Spacer(Modifier.width(8.dp))
                        Chevron()
                    }
                }
            }
            if (!searching && folder == 0 && archivedCount > 0) {
                item("archived") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { folder = 1 }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Conversations archivées", color = colors.accent, fontSize = 17.sp, modifier = Modifier.weight(1f))
                        Text("$archivedCount", color = colors.secondaryText, fontSize = 17.sp)
                        Spacer(Modifier.width(8.dp))
                        Chevron()
                    }
                }
            }
            if (searching && filtered.isNotEmpty()) item { SectionTitle("Conversations") }
            items(filtered, key = { it.conversation.key }) { row ->
                SwipeableRow(
                    archived = row.conversation.archived,
                    onArchive = { archive(row) },
                    onDelete = { toDelete = row },
                ) {
                    ConversationItem(
                        row = row,
                        onClick = { onOpen(row.conversation.address) },
                        onLongClick = { actions = row },
                    )
                }
            }
            if (!searching && folder == 0 && hiddenKeys.isNotEmpty()) {
                item("hidden") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { openHidden() }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("🔒  Conversations masquées", color = colors.secondaryText, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Chevron()
                    }
                }
            }
            if (hits.isNotEmpty()) {
                item { SectionTitle("Messages") }
                items(hits, key = { "hit-${it.id}" }) { hit ->
                    SearchHitItem(
                        hit = hit,
                        name = names[Phone.key(hit.address)] ?: hit.address,
                        query = query.trim(),
                        onClick = { onOpen(hit.address) },
                    )
                }
            }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }

    renameTab?.let { index ->
        var text by remember(index) { mutableStateOf(tabNames.getOrElse(index) { "" }) }
        AlertDialog(
            onDismissRequest = { renameTab = null },
            title = { Text("Nom de l'onglet SIM ${index + 1}") },
            text = {
                androidx.compose.material3.OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isNotBlank()) {
                        settings.setTabName(index, text)
                        tabNames = cards.indices.map { settings.tabName(it) }
                    }
                    renameTab = null
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { renameTab = null }) { Text("Annuler") } },
        )
    }

    actions?.let { row ->
        val c = row.conversation
        AlertDialog(
            onDismissRequest = { actions = null },
            title = { Text(row.name ?: c.address, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    fun Action(label: String, danger: Boolean = false, onClick: () -> Unit) = Triple(label, danger, onClick)
                    val list = buildList {
                    add(Action(if (c.pinned) "Désépingler" else "Épingler en haut") {
                        scope.launch(Dispatchers.IO) { repo.setPinned(c.key, !c.pinned) }
                    })
                    add(Action(if (c.archived) "Désarchiver" else "Archiver") { archive(row) })
                    if (c.unknown) {
                        add(Action("Accepter cet expéditeur") { scope.launch(Dispatchers.IO) { repo.setUnknown(c.key, false) } })
                    }
                    add(Action(if (c.hidden) "Ne plus masquer" else "Masquer (empreinte)") {
                        scope.launch(Dispatchers.IO) { repo.setHidden(c.key, !c.hidden) }
                        if (!c.hidden) app.bulles.sms.sms.ShareShortcuts.remove(context, c.address)
                        if (!c.hidden) {
                            android.widget.Toast.makeText(
                                context,
                                "Conversation masquée. Retrouvez-la tout en bas de la liste, avec votre empreinte.",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    })
                    add(Action(if (c.muted) "Réactiver les notifications" else "Mettre en sourdine") {
                        scope.launch(Dispatchers.IO) { repo.setMuted(c.key, !c.muted) }
                    })
                    if (c.unread > 0) {
                        add(Action("Marquer comme lu") { scope.launch(Dispatchers.IO) { repo.markRead(c.key) } })
                    }
                    if (!row.group) {
                        add(Action("Bloquer ce numéro", danger = true) {
                            scope.launch(Dispatchers.IO) { repo.block(c.address) }
                            android.widget.Toast.makeText(
                                context,
                                "Numéro bloqué : ses messages seront ignorés. Débloquez-le dans les réglages.",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        })
                    }
                    add(Action("Supprimer", danger = true) { toDelete = row })
                    }
                    for ((label, danger, onClick) in list) {
                        Text(
                            label,
                            color = if (danger) colors.danger else colors.accent,
                            fontSize = 17.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    actions = null
                                    onClick()
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actions = null }) { Text("Fermer") } },
        )
    }

    if (markAllRead) {
        val total = rows.sumOf { it.conversation.unread }
        AlertDialog(
            onDismissRequest = { markAllRead = false },
            title = { Text("Tout marquer comme lu ?") },
            text = { Text("$total messages non lus (toutes SIM et toutes conversations) seront marqués comme lus.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch(Dispatchers.IO) { repo.markAllRead() }
                    app.bulles.sms.sms.Notifications.cancelAll(context)
                    markAllRead = false
                }) { Text("Tout marquer comme lu") }
            },
            dismissButton = {
                TextButton(onClick = { markAllRead = false }) { Text("Annuler") }
            },
        )
    }

    toDelete?.let { row ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Supprimer la conversation ?") },
            text = { Text("Les messages avec ${row.name ?: row.conversation.address} iront dans « Récemment supprimés » (Réglages), où vous pourrez les récupérer pendant 30 jours.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch(Dispatchers.IO) { repo.trashConversation(row.conversation.key) }
                    app.bulles.sms.sms.ShareShortcuts.remove(context, row.conversation.address)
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
        Avatar(if (row.group) null else row.name, 46.dp, Modifier.padding(vertical = 10.dp), address = c.address)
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
                if (c.muted) Text("🔕", fontSize = 12.sp)
                if (c.pinned) Text("📌", fontSize = 12.sp)
                Text(Format.listDate(c.lastDate), color = colors.secondaryText, fontSize = 15.sp)
                Chevron()
            }
            if (c.draft != null) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = colors.danger)) { append("Brouillon : ") }
                        append(c.draft)
                    },
                    color = colors.secondaryText,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(end = 16.dp, top = 1.dp, bottom = 10.dp),
                )
            } else Text(
                (if (c.lastOutgoing) "Vous : " else "") + c.lastBody.ifBlank { c.lastMime?.let(app.bulles.sms.mms.MediaKind::label) ?: "MMS" },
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

@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        color = Bulles.colors.text,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
    )
}

/** Balayer vers la droite : archiver. Vers la gauche : supprimer (avec confirmation). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableRow(
    archived: Boolean,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = Bulles.colors
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> onArchive()
                SwipeToDismissBoxValue.EndToStart -> onDelete()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            false // la ligne revient en place ; la liste se met à jour d'elle-même
        },
    )
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            val toDelete = state.dismissDirection == SwipeToDismissBoxValue.EndToStart
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (toDelete) colors.danger else colors.accent)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (toDelete) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Text(
                    if (toDelete) "Supprimer" else if (archived) "Désarchiver" else "Archiver",
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
    ) {
        Box(Modifier.background(colors.background)) { content() }
    }
}

@Composable
private fun SearchHitItem(hit: SearchHit, name: String, query: String, onClick: () -> Unit) {
    val colors = Bulles.colors
    // Extrait centré sur le mot trouvé, mis en gras.
    val index = hit.body.indexOf(query, ignoreCase = true)
    val start = if (index > 40) hit.body.lastIndexOf(' ', index - 30).coerceAtLeast(0) else 0
    val snippet = (if (start > 0) "…" else "") + hit.body.substring(start).trimStart()
    val offset = snippet.indexOf(query, ignoreCase = true)
    val text = buildAnnotatedString {
        if (offset < 0) {
            append(snippet)
        } else {
            append(snippet.substring(0, offset))
            withStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold)) {
                append(snippet.substring(offset, offset + query.length))
            }
            append(snippet.substring(offset + query.length))
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(if (Phone.isGroup(hit.address)) null else name, 40.dp, Modifier.padding(vertical = 8.dp), address = hit.address)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.padding(top = 8.dp, end = 16.dp)) {
                Text(
                    name,
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(Format.listDate(hit.date), color = colors.secondaryText, fontSize = 14.sp)
            }
            Text(
                (if (hit.outgoing) "Vous : " else "").let { prefix -> buildAnnotatedString { append(prefix); append(text) } },
                color = colors.secondaryText,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 16.dp, bottom = 8.dp),
            )
            Hairline()
        }
    }
}

/** Onglets « SIM 1 · Perso » / « SIM 2 · Travail ». Appui long pour renommer. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SimTabs(names: List<String>, unread: List<Int>, selected: Int, onSelect: (Int) -> Unit, onRename: (Int) -> Unit) {
    val colors = Bulles.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.field)
            .padding(2.dp)
    ) {
        names.forEachIndexed { i, name ->
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (i == selected) colors.card else androidx.compose.ui.graphics.Color.Transparent)
                    .combinedClickable(onClick = { onSelect(i) }, onLongClick = { onRename(i) })
                    .padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val count = unread.getOrElse(i) { 0 }
                if (count > 0) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "$count",
                        color = androidx.compose.ui.graphics.Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(colors.accent, CircleShape)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}
