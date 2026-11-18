package app.bulles.sms.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.Message
import app.bulles.sms.data.Phone
import app.bulles.sms.data.Status
import app.bulles.sms.security.AppLock
import app.bulles.sms.sms.Notifications
import app.bulles.sms.sms.Outbox
import app.bulles.sms.sms.Sounds
import app.bulles.sms.mms.MmsSender
import app.bulles.sms.data.Kind
import app.bulles.sms.data.Reactions
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GROUP_GAP_MS = 60_000L
private const val SEPARATOR_GAP_MS = 60 * 60_000L

private sealed interface ChatItem {
    val key: String

    data class Separator(val date: Long) : ChatItem {
        override val key get() = "sep-$date"
    }

    data class Bubble(
        val message: Message,
        val firstInGroup: Boolean,
        val lastInGroup: Boolean,
        val showStatus: Boolean,
        val showSender: Boolean,
    ) : ChatItem {
        override val key get() = "msg-${message.id}"
    }
}

/** Regroupe les bulles consécutives et insère les séparateurs horodatés. */
private fun buildItems(messages: List<Message>, group: Boolean): List<ChatItem> {
    val lastOutgoingId = messages.lastOrNull { it.outgoing }?.id
    val items = ArrayList<ChatItem>(messages.size + 8)
    messages.forEachIndexed { i, m ->
        val prev = messages.getOrNull(i - 1)
        val next = messages.getOrNull(i + 1)
        if (prev == null || m.date - prev.date > SEPARATOR_GAP_MS) items += ChatItem.Separator(m.date)
        val first = prev == null || prev.outgoing != m.outgoing || prev.sender != m.sender || m.date - prev.date > GROUP_GAP_MS
        val last = next == null || next.outgoing != m.outgoing || next.sender != m.sender || next.date - m.date > GROUP_GAP_MS
        items += ChatItem.Bubble(
            message = m,
            firstInGroup = first,
            lastInGroup = last,
            showStatus = m.outgoing && (m.id == lastOutgoingId || m.status == Status.FAILED || m.status == Status.SCHEDULED),
            showSender = group && !m.outgoing && first,
        )
    }
    return items
}

@Composable
fun ConversationScreen(
    address: String,
    initialDraft: String,
    onBack: () -> Unit,
    initialImages: List<Uri> = emptyList(),
    initialExtras: List<app.bulles.sms.data.NewAttachment> = emptyList(),
) {
    val context = LocalContext.current
    val repo = remember { BullesApp.repo(context) }
    val colors = Bulles.colors
    val scope = rememberCoroutineScope()
    val threadKey = remember(address) { Phone.key(address) }
    val group = remember(address) { Phone.isGroup(address) }
    val version by repo.changes.collectAsState()
    val info by produceState(initialValue = app.bulles.sms.data.ThreadInfo(), version, threadKey) {
        value = withContext(Dispatchers.IO) { repo.threadInfo(threadKey) }
    }
    val name = remember(address, info.name) {
        if (group) info.name ?: Phone.split(address).joinToString(", ") { Contacts.name(context, it) ?: it }
        else Contacts.name(context, address)
    }
    val items by produceState(initialValue = emptyList<ChatItem>(), version, threadKey) {
        value = withContext(Dispatchers.IO) { buildItems(repo.messages(threadKey), group).asReversed() }
    }
    var draft by rememberSaveable(address) { mutableStateOf(initialDraft) }
    var images by remember(address) { mutableStateOf(initialImages) }
    var extras by remember(address) { mutableStateOf(initialExtras) }
    var replyTo by remember(address) { mutableStateOf<Message?>(null) }
    // SIM utilisée pour répondre : par défaut celle de la conversation.
    var simId by remember(address) { mutableStateOf<Int?>(null) }
    LaunchedEffect(threadKey) {
        if (simId == null) simId = withContext(Dispatchers.IO) { repo.lastSubId(threadKey) }
    }
    val listState = rememberLazyListState()

    // Recherche dans la conversation : surligne les messages trouvés et permet de passer de l'un à l'autre.
    var searching by remember(address) { mutableStateOf(false) }
    var searchQuery by remember(address) { mutableStateOf("") }
    var matchPos by remember(address) { mutableStateOf(0) }
    val matches = remember(items, searchQuery, searching) {
        val q = SearchText.fold(searchQuery.trim())
        if (!searching || q.isEmpty()) emptyList()
        else items.indices.filter { i ->
            val it = items[i]
            it is ChatItem.Bubble && SearchText.fold(it.message.body).contains(q)
        }
    }
    val currentMatch = matches.getOrNull(matchPos)
    LaunchedEffect(currentMatch) { currentMatch?.let { listState.animateScrollToItem(it) } }

    // Brouillon conservé (chiffré) quand on quitte la conversation, repris au retour.
    val latestDraft = androidx.compose.runtime.rememberUpdatedState(draft)
    LaunchedEffect(threadKey) {
        if (draft.isEmpty()) {
            val saved = withContext(Dispatchers.IO) { repo.threadInfo(threadKey).draft }
            if (saved != null && draft.isEmpty()) draft = saved
        }
    }
    DisposableEffect(threadKey) {
        onDispose {
            val text = latestDraft.value
            Thread { runCatching { repo.setDraft(threadKey, text) } }.start()
        }
    }

    DisposableEffect(threadKey) {
        AppLock.visibleThreadKey = threadKey
        onDispose {
            if (AppLock.visibleThreadKey == threadKey) AppLock.visibleThreadKey = null
            Speech.stop()
        }
    }
    // Conversation proposée en raccourci dans le menu « Partager » (jamais si elle est masquée).
    LaunchedEffect(threadKey, info.hidden, name) {
        withContext(Dispatchers.IO) {
            if (repo.isHidden(threadKey)) app.bulles.sms.sms.ShareShortcuts.remove(context, address)
            else app.bulles.sms.sms.ShareShortcuts.push(context, address, name)
        }
    }
    LaunchedEffect(version, threadKey) {
        withContext(Dispatchers.IO) { repo.markRead(threadKey) }
        Notifications.cancel(context, threadKey)
    }
    LaunchedEffect(items.size) { if (items.isNotEmpty()) listState.animateScrollToItem(0) }

    class Unsent(val body: String, val images: List<Uri>, val extras: List<app.bulles.sms.data.NewAttachment>, val replyTo: Message?)

    fun send(body: String, picked: List<Uri>, attached: List<app.bulles.sms.data.NewAttachment>) {
        val quoted = replyTo
        replyTo = null
        val sim = simId
        val appContext = context.applicationContext
        suspend fun deliver() {
            Outbox.send(appContext, address, body, Outbox.prepareImages(appContext, picked) + attached, replyTo = quoted, subId = sim)
            repo.setDraft(threadKey, null)
        }
        if (app.bulles.sms.data.Settings(context).undoSend) {
            val preview = body.ifBlank { if (picked.isNotEmpty()) "Photo" else "Pièce jointe" }
            app.bulles.sms.sms.PendingSends.enqueue(threadKey, preview, Unsent(body, picked, attached, quoted)) { deliver() }
        } else {
            scope.launch(Dispatchers.IO) { deliver() }
        }
    }
    val pendingSends by app.bulles.sms.sms.PendingSends.pending.collectAsState()

    /** Appui long sur Envoyer : choix du jour puis de l'heure d'envoi. */
    fun pickScheduleTime() {
        val body = draft.trim()
        if (body.isEmpty() && images.isEmpty() && extras.isEmpty()) return
        val now = java.util.Calendar.getInstance()
        android.app.DatePickerDialog(context, { _, y, mo, d ->
            android.app.TimePickerDialog(context, { _, h, mi ->
                val at = java.util.Calendar.getInstance().apply {
                    set(y, mo, d, h, mi, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }.timeInMillis
                if (at <= System.currentTimeMillis()) {
                    android.widget.Toast.makeText(context, "Choisissez une heure à venir.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                val picked = images
                val attached = extras
                draft = ""
                images = emptyList()
                extras = emptyList()
                scope.launch(Dispatchers.IO) {
                    app.bulles.sms.sms.Scheduler.schedule(context, address, body, Outbox.prepareImages(context, picked) + attached, at)
                }
                android.widget.Toast.makeText(context, "Envoi programmé : " + Format.separator(at), android.widget.Toast.LENGTH_LONG).show()
                }
            }, now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), true).show()
        }, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH), now.get(java.util.Calendar.DAY_OF_MONTH)).apply {
            datePicker.minDate = now.timeInMillis - 1000
        }.show()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        var participantsDialog by remember { mutableStateOf(false) }
        var renameDialog by remember { mutableStateOf(false) }
        var infoDialog by remember { mutableStateOf(false) }
        val photoPicker = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri != null) scope.launch(Dispatchers.IO) {
                val bytes = app.bulles.sms.mms.Images.read(context, uri)?.let { app.bulles.sms.mms.Images.compress(it, 80 * 1024, 512) }
                if (bytes != null) repo.setGroupPhoto(threadKey, bytes)
            }
        }
        fun openContact(number: String) {
            runCatching { context.startActivity(Contacts.openIntent(context, number)) }
        }
        ConversationHeader(
            name = name,
            address = address,
            group = group,
            onBack = onBack,
            onOpenContact = { if (group) participantsDialog = true else openContact(address) },
            muted = info.muted,
            onToggleMute = { scope.launch(Dispatchers.IO) { repo.setMuted(threadKey, !info.muted) } },
            onRename = if (group) ({ renameDialog = true }) else null,
            onPickPhoto = if (group) ({
                photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) else null,
            onRemovePhoto = if (group) ({ scope.launch(Dispatchers.IO) { repo.setGroupPhoto(threadKey, null) } }) else null,
            onSearch = {
                searching = true
                searchQuery = ""
                matchPos = 0
            },
            onInfo = { infoDialog = true },
            hidden = info.hidden,
            onToggleHidden = {
                val hide = !info.hidden
                scope.launch(Dispatchers.IO) { repo.setHidden(threadKey, hide) }
                if (hide) {
                    android.widget.Toast.makeText(
                        context,
                        "Conversation masquée : elle n'apparaît plus dans la liste ni dans la recherche. Retrouvez-la tout en bas de la liste, avec votre empreinte.",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                    onBack()
                }
            },
        )
        if (infoDialog) ConversationInfoDialog(threadKey, name ?: address) { infoDialog = false }
        if (searching) {
            ConversationSearchBar(
                query = searchQuery,
                onQueryChange = {
                    searchQuery = it
                    matchPos = 0
                },
                position = matchPos,
                count = matches.size,
                onOlder = { if (matchPos < matches.lastIndex) matchPos++ },
                onNewer = { if (matchPos > 0) matchPos-- },
                onClose = {
                    searching = false
                    searchQuery = ""
                },
            )
        }
        if (renameDialog) {
            var text by remember { mutableStateOf(info.name.orEmpty()) }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { renameDialog = false },
                title = { Text("Nom du groupe") },
                text = {
                    androidx.compose.material3.OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        placeholder = { Text("Ex. : Famille") },
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        renameDialog = false
                        scope.launch(Dispatchers.IO) { repo.setGroupName(threadKey, text) }
                    }) { Text("Enregistrer") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { renameDialog = false }) { Text("Annuler") }
                },
            )
        }
        if (participantsDialog) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { participantsDialog = false },
                title = { Text("Participants") },
                text = {
                    Column {
                        for (p in Phone.split(address)) {
                            Text(
                                Contacts.name(context, p) ?: p,
                                color = colors.accent,
                                fontSize = 17.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        participantsDialog = false
                                        openContact(p)
                                    }
                                    .padding(vertical = 10.dp),
                            )
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { participantsDialog = false }) { Text("Fermer") }
                },
            )
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val maxBubble = maxWidth * 0.75f
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                items(items, key = { it.key }) { item ->
                    when (item) {
                        is ChatItem.Separator -> Text(
                            Format.separator(item.date),
                            color = colors.secondaryText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp, bottom = 6.dp),
                        )
                        is ChatItem.Bubble -> MessageBubble(
                            item = item,
                            maxWidth = maxBubble,
                            highlight = if (searching) searchQuery.trim() else "",
                            isCurrentMatch = currentMatch != null && items.getOrNull(currentMatch) === item,
                            onRetry = {
                                scope.launch(Dispatchers.IO) {
                                    if (item.message.kind == Kind.MMS_PENDING) {
                                        MmsSender.download(context, item.message.id)
                                    } else {
                                        Outbox.retry(context, item.message)
                                    }
                                }
                            },
                            onDelete = {
                                scope.launch(Dispatchers.IO) {
                                    // Un envoi programmé annulé ne va pas à la corbeille.
                                    if (item.message.status == Status.SCHEDULED) repo.deleteMessage(item.message.id) else repo.trashMessage(item.message.id)
                                }
                            },
                            canReact = true,
                            onSendNow = { scope.launch(Dispatchers.IO) { app.bulles.sms.sms.Scheduler.sendNow(context, item.message.id) } },
                            onReact = { emoji -> scope.launch(Dispatchers.IO) { Outbox.react(context, item.message, emoji) } },
                            onReply = { replyTo = item.message },
                            onRemind = { at -> scope.launch(Dispatchers.IO) { app.bulles.sms.sms.Reminders.add(context, address, item.message.id, at) } },
                        )
                    }
                }
            }
        }
        replyTo?.let { quoted ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .padding(start = 16.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(32.dp)
                        .background(colors.accent, RoundedCornerShape(2.dp))
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Réponse à", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        quoted.body.ifBlank { "Pièce jointe" },
                        color = colors.secondaryText,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "✕",
                    color = colors.secondaryText,
                    fontSize = 18.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { replyTo = null }
                        .padding(8.dp),
                )
            }
        }
        for (p in pendingSends.filter { it.threadKey == threadKey }) {
            var remaining by remember(p.id) { mutableStateOf(((p.sendAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)) }
            LaunchedEffect(p.id) {
                while (remaining > 0) {
                    kotlinx.coroutines.delay(250)
                    remaining = ((p.sendAt - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .padding(start = 16.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Envoi dans $remaining s · « ${p.preview.take(40)} »",
                    color = colors.secondaryText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "Annuler",
                    color = colors.accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            val back = app.bulles.sms.sms.PendingSends.cancel(p.id)?.payload as? Unsent
                            if (back != null) {
                                // Le message revient dans la zone de saisie, prêt à être modifié.
                                draft = if (draft.isBlank()) back.body else draft + " " + back.body
                                images = images + back.images
                                extras = extras + back.extras
                                if (replyTo == null) replyTo = back.replyTo
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        ComposerBar(
            text = draft,
            onTextChange = { draft = it },
            onQuickReply = { reply -> draft = if (draft.isBlank()) reply else draft.trimEnd() + " " + reply },
            images = images,
            onImagesChange = { images = it },
            extras = extras,
            onExtrasChange = { extras = it },
            onSchedule = ::pickScheduleTime,
            simId = simId,
            onSimChange = { simId = it },
            onSend = {
                val body = draft.trim()
                if (body.isNotEmpty() || images.isNotEmpty() || extras.isNotEmpty()) {
                    val picked = images
                    val attached = extras
                    draft = ""
                    images = emptyList()
                    extras = emptyList()
                    Sounds.playSend(context)
                    send(body, picked, attached)
                }
            },
        )
    }
}

@Composable
private fun ConversationHeader(
    name: String?,
    address: String,
    group: Boolean,
    onBack: () -> Unit,
    onOpenContact: () -> Unit,
    muted: Boolean = false,
    onToggleMute: () -> Unit = {},
    onRename: (() -> Unit)? = null,
    onPickPhoto: (() -> Unit)? = null,
    onRemovePhoto: (() -> Unit)? = null,
    onSearch: () -> Unit = {},
    onInfo: () -> Unit = {},
    hidden: Boolean = false,
    onToggleHidden: () -> Unit = {},
) {
    val colors = Bulles.colors
    var menu by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.groupedBackground.copy(alpha = 0.96f))
            .statusBarsPadding()
    ) {
        Box(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) { BackChevron() }
            Box(Modifier.align(Alignment.CenterEnd)) {
                Text(
                    "•••",
                    color = colors.accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { menu = true }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("🔍  Rechercher dans la conversation") }, onClick = {
                        menu = false
                        onSearch()
                    })
                    DropdownMenuItem(text = { Text("ℹ️  Photos, vidéos et liens") }, onClick = {
                        menu = false
                        onInfo()
                    })
                    DropdownMenuItem(text = { Text(if (hidden) "👁  Ne plus masquer" else "🔒  Masquer la conversation") }, onClick = {
                        menu = false
                        onToggleHidden()
                    })
                    DropdownMenuItem(text = { Text(if (muted) "🔔  Réactiver les notifications" else "🔕  Mettre en sourdine") }, onClick = {
                        menu = false
                        onToggleMute()
                    })
                    onRename?.let { action ->
                        DropdownMenuItem(text = { Text("✏️  Renommer le groupe") }, onClick = { menu = false; action() })
                    }
                    onPickPhoto?.let { action ->
                        DropdownMenuItem(text = { Text("🖼  Photo du groupe") }, onClick = { menu = false; action() })
                    }
                    onRemovePhoto?.let { action ->
                        DropdownMenuItem(text = { Text("Retirer la photo du groupe") }, onClick = { menu = false; action() })
                    }
                }
            }
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenContact)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(if (group) null else name, 44.dp, address = address)
                Spacer(Modifier.height(3.dp))
                Row(
                    Modifier.widthIn(max = 240.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (muted) Text("🔕 ", fontSize = 11.sp)
                    Text(
                        name ?: address,
                        color = colors.text,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(3.dp))
                    Chevron(modifier = Modifier.padding(top = 1.dp))
                }
            }
        }
        Hairline()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    item: ChatItem.Bubble,
    maxWidth: androidx.compose.ui.unit.Dp,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    canReact: Boolean,
    onReact: (String?) -> Unit,
    onSendNow: () -> Unit = {},
    onReply: () -> Unit = {},
    onRemind: (Long) -> Unit = {},
    highlight: String = "",
    isCurrentMatch: Boolean = false,
) {
    var remindDialog by remember { mutableStateOf(false) }
    val colors = Bulles.colors
    val m = item.message
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    val speakingId by Speech.speaking.collectAsState()
    var viewer by remember { mutableStateOf<Long?>(null) }

    // Coins réduits côté expéditeur pour relier visuellement les bulles d'un même groupe.
    val big = 18.dp
    val small = 5.dp
    val sideTop = if (item.firstInGroup) big else small
    val sideBottom = if (item.lastInGroup) 3.dp else small
    val shape = if (m.outgoing) {
        RoundedCornerShape(topStart = big, topEnd = sideTop, bottomEnd = sideBottom, bottomStart = big)
    } else {
        RoundedCornerShape(topStart = sideTop, topEnd = big, bottomEnd = big, bottomStart = sideBottom)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = if (item.firstInGroup) 6.dp else 1.dp),
        horizontalAlignment = if (m.outgoing) Alignment.End else Alignment.Start,
    ) {
        if (item.showSender && m.sender != null) {
            val context = LocalContext.current
            val senderName = remember(m.sender) { Contacts.name(context, m.sender) ?: m.sender }
            Text(
                senderName,
                color = colors.secondaryText,
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 12.dp, bottom = 2.dp),
            )
        }
        if (m.replyTo != null) {
            Text(
                "↪ " + (m.replyBody?.ifBlank { "Pièce jointe" } ?: "Message supprimé"),
                color = colors.secondaryText,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = maxWidth)
                    .padding(bottom = 2.dp)
                    .border(1.dp, colors.separator, RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Box(Modifier.padding(top = if (m.reactions.isNotEmpty()) 16.dp else 0.dp)) {
            Column(horizontalAlignment = if (m.outgoing) Alignment.End else Alignment.Start) {
                for (a in m.attachments) {
                    if (!a.mime.startsWith("image/")) {
                        MediaTile(id = a.id, mime = a.mime, outgoing = m.outgoing, maxWidth = maxWidth, onLongClick = { menu = true })
                        Spacer(Modifier.height(2.dp))
                    } else {
                        AttachmentImage(
                            id = a.id,
                            maxWidth = maxWidth,
                            onClick = { viewer = a.id },
                            onLongClick = { menu = true },
                        )
                        Spacer(Modifier.height(2.dp))
                    }
                }
                val label = when {
                    m.kind == Kind.MMS_PENDING && m.status == Status.FAILED -> "MMS non téléchargé · Touchez pour réessayer"
                    m.kind == Kind.MMS_PENDING -> "Téléchargement du MMS…"
                    else -> m.body
                }
                if (label.isNotEmpty()) {
                    val background = if (m.outgoing) {
                        Modifier.background(colors.sentBubble, shape)
                    } else {
                        Modifier.background(colors.receivedBubble, shape)
                    }
                    val linkContext = LocalContext.current
                    val styled = remember(label, highlight, isCurrentMatch, m.kind) {
                        val marked = SearchText.highlight(
                            label,
                            if (m.kind == Kind.MMS_PENDING) "" else highlight,
                            if (isCurrentMatch) androidx.compose.ui.graphics.Color(0xFFFFC300) else androidx.compose.ui.graphics.Color(0x99FFE066),
                        )
                        if (m.kind == Kind.MMS_PENDING) marked
                        else MessageLinks.annotate(marked) { begin, allDay -> MessageLinks.addToCalendar(linkContext, begin, allDay, m.body) }
                    }
                    Text(
                        styled,
                        color = when {
                            m.kind == Kind.MMS_PENDING -> colors.secondaryText
                            m.outgoing -> colors.sentText
                            else -> colors.receivedText
                        },
                        fontSize = if (m.kind == Kind.MMS_PENDING) 15.sp else 17.sp,
                        lineHeight = 22.sp,
                        modifier = Modifier
                            .widthIn(max = maxWidth)
                            .clip(shape)
                            .then(background)
                            .combinedClickable(
                                onClick = { if (m.kind == Kind.MMS_PENDING && m.status == Status.FAILED) onRetry() },
                                onLongClick = { menu = true },
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            if (m.reactions.isNotEmpty()) {
                ReactionBadge(
                    reactions = m.reactions,
                    modifier = Modifier
                        .align(if (m.outgoing) Alignment.TopStart else Alignment.TopEnd)
                        .offset(x = if (m.outgoing) (-10).dp else 10.dp, y = (-16).dp),
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (canReact && m.kind != Kind.MMS_PENDING) {
                    val mine = m.reactions.firstOrNull { it.mine }?.emoji
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        for (emoji in Reactions.choices) {
                            Text(
                                emoji,
                                fontSize = 24.sp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (emoji == mine) colors.accent.copy(alpha = 0.25f) else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable {
                                        menu = false
                                        onReact(if (emoji == mine) null else emoji)
                                    }
                                    .padding(6.dp),
                            )
                        }
                    }
                }
                if (m.body.isNotEmpty()) {
                    if (m.kind != Kind.MMS_PENDING && m.status != Status.SCHEDULED) {
                        DropdownMenuItem(text = { Text("Répondre") }, onClick = {
                            menu = false
                            onReply()
                        })
                    }
                    if (!m.outgoing) {
                        DropdownMenuItem(text = { Text("Me le rappeler") }, onClick = {
                            menu = false
                            remindDialog = true
                        })
                    }
                    DropdownMenuItem(text = { Text("Copier") }, onClick = {
                        clipboard.setText(AnnotatedString(m.body))
                        menu = false
                    })
                }
                if (m.body.isNotBlank() && m.kind != Kind.MMS_PENDING) {
                    val speakingThis = speakingId == m.id
                    val speakContext = LocalContext.current
                    DropdownMenuItem(text = { Text(if (speakingThis) "Arrêter la lecture" else "Lire à voix haute") }, onClick = {
                        menu = false
                        if (speakingThis) Speech.stop() else Speech.speak(speakContext, m.id, m.body)
                    })
                }
                if (m.status == Status.SCHEDULED) {
                    DropdownMenuItem(text = { Text("Envoyer maintenant") }, onClick = {
                        menu = false
                        onSendNow()
                    })
                }
                if (m.status == Status.FAILED) {
                    DropdownMenuItem(text = { Text(if (m.kind == Kind.MMS_PENDING) "Télécharger" else "Renvoyer") }, onClick = {
                        menu = false
                        onRetry()
                    })
                }
                DropdownMenuItem(text = { Text(if (m.status == Status.SCHEDULED) "Annuler l'envoi programmé" else "Supprimer", color = colors.danger) }, onClick = {
                    menu = false
                    onDelete()
                })
            }
        }
        viewer?.let { id -> ImageViewer(id) { viewer = null } }
        if (remindDialog) {
            val choices = remember { reminderChoices() }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { remindDialog = false },
                title = { Text("Me rappeler de répondre") },
                text = {
                    Column {
                        for ((label, at) in choices) {
                            Text(
                                label,
                                color = colors.accent,
                                fontSize = 17.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        remindDialog = false
                                        onRemind(at)
                                    }
                                    .padding(vertical = 12.dp),
                            )
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { remindDialog = false }) { Text("Annuler") }
                },
            )
        }
        if (item.showStatus && m.kind != Kind.MMS_PENDING) {
            val (label, color) = when (m.status) {
                Status.PENDING -> "Envoi…" to colors.secondaryText
                Status.SENT -> "Envoyé" to colors.secondaryText
                Status.DELIVERED -> "Distribué" to colors.secondaryText
                Status.FAILED -> "Non envoyé · Touchez pour renvoyer" to colors.danger
                Status.SCHEDULED -> "🕒 Programmé : ${Format.separator(m.date)}" to colors.accent
                else -> null to colors.secondaryText
            }
            if (label != null) {
                Text(
                    label,
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .padding(top = 2.dp, end = 4.dp)
                        .then(if (m.status == Status.FAILED) Modifier.clickable(onClick = onRetry) else Modifier),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AttachmentImage(id: Long, maxWidth: androidx.compose.ui.unit.Dp, onClick: () -> Unit, onLongClick: () -> Unit) {
    val image by rememberAttachmentImage(id, maxSize = 720)
    val colors = Bulles.colors
    val bitmap = image
    val shape = RoundedCornerShape(18.dp)
    if (bitmap == null) {
        Box(
            Modifier
                .size(width = 200.dp, height = 150.dp)
                .clip(shape)
                .background(colors.field)
        )
    } else {
        val ratio = (bitmap.width.toFloat() / bitmap.height).coerceIn(0.5f, 2f)
        Image(
            bitmap,
            contentDescription = "Photo",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .widthIn(max = maxWidth.coerceAtMost(260.dp))
                .aspectRatio(ratio)
                .heightIn(max = 340.dp)
                .clip(shape)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        )
    }
}

/** Photo en plein écran, fond noir. */
@Composable
private fun ImageViewer(id: Long, onDismiss: () -> Unit) {
    val image by rememberAttachmentImage(id, maxSize = 2048)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            image?.let { Image(it, contentDescription = "Photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
    }
}

/** Pastille d'emojis posée sur le coin d'une bulle. */
@Composable
private fun ReactionBadge(reactions: List<app.bulles.sms.data.Reaction>, modifier: Modifier = Modifier) {
    val colors = Bulles.colors
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.5.dp, colors.background, RoundedCornerShape(14.dp))
            .background(colors.receivedBubble.copy(alpha = 0.6f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        val grouped = reactions.groupBy { it.emoji }
        for ((emoji, list) in grouped) {
            Text(emoji, fontSize = 15.sp)
            if (list.size > 1) Text("${list.size}", fontSize = 11.sp, color = colors.secondaryText)
        }
    }
}

/** Propositions de rappel : dans 1 h, ce soir 20 h, demain 9 h, dans une semaine. */
private fun reminderChoices(): List<Pair<String, Long>> {
    val now = java.util.Calendar.getInstance()
    fun at(daysLater: Int, hour: Int) = (now.clone() as java.util.Calendar).apply {
        add(java.util.Calendar.DAY_OF_YEAR, daysLater)
        set(java.util.Calendar.HOUR_OF_DAY, hour)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
    }.timeInMillis
    return buildList {
        add("Dans 1 heure" to now.timeInMillis + 60 * 60_000L)
        if (now.get(java.util.Calendar.HOUR_OF_DAY) < 19) add("Ce soir (20 h)" to at(0, 20))
        add("Demain matin (9 h)" to at(1, 9))
        add("Dans une semaine" to at(7, 9))
    }
}

/** Barre de recherche affichée sous l'en-tête d'une conversation. */
@Composable
private fun ConversationSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    position: Int,
    count: Int,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = Bulles.colors
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().background(colors.background)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .background(colors.field, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🔍", fontSize = 14.sp)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("Rechercher dans la conversation", color = colors.secondaryText, fontSize = 16.sp)
                    androidx.compose.foundation.text.BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = colors.text, fontSize = 16.sp),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onOlder() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
            }
            Text(
                "OK",
                color = colors.accent,
                fontSize = 16.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onClose)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        if (query.isNotBlank()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (count == 0) "Aucun message trouvé" else "${position + 1} sur $count",
                    color = colors.secondaryText,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                // ▲ : message plus ancien, ▼ : plus récent (comme sur iPhone).
                for ((symbol, enabled, action) in listOf(
                    Triple("▲", position < count - 1, onOlder),
                    Triple("▼", position > 0, onNewer),
                )) {
                    Text(
                        symbol,
                        color = if (enabled) colors.accent else colors.separator,
                        fontSize = 16.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = enabled, onClick = action)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        Hairline()
    }
}

/** Recherche insensible à la casse et aux accents (« ete » trouve « Été »). */
object SearchText {
    private fun foldChar(c: Char): Char =
        java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD).first().lowercaseChar()

    /** Même longueur que le texte d'origine, pour retrouver la position des correspondances. */
    fun fold(text: String): String = buildString(text.length) { for (c in text) append(foldChar(c)) }

    fun highlight(text: String, query: String, color: androidx.compose.ui.graphics.Color): androidx.compose.ui.text.AnnotatedString {
        val q = fold(query)
        if (q.isEmpty()) return androidx.compose.ui.text.AnnotatedString(text)
        val folded = fold(text)
        return androidx.compose.ui.text.buildAnnotatedString {
            append(text)
            var start = folded.indexOf(q)
            while (start >= 0) {
                addStyle(
                    androidx.compose.ui.text.SpanStyle(background = color, color = androidx.compose.ui.graphics.Color.Black),
                    start,
                    start + q.length,
                )
                start = folded.indexOf(q, start + q.length)
            }
        }
    }
}
