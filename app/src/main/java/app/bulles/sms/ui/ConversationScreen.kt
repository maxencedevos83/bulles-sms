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
import app.bulles.sms.sms.SmsSender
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
    ) : ChatItem {
        override val key get() = "msg-${message.id}"
    }
}

/** Regroupe les bulles consécutives et insère les séparateurs horodatés. */
private fun buildItems(messages: List<Message>): List<ChatItem> {
    val lastOutgoingId = messages.lastOrNull { it.outgoing }?.id
    val items = ArrayList<ChatItem>(messages.size + 8)
    messages.forEachIndexed { i, m ->
        val prev = messages.getOrNull(i - 1)
        val next = messages.getOrNull(i + 1)
        if (prev == null || m.date - prev.date > SEPARATOR_GAP_MS) items += ChatItem.Separator(m.date)
        val first = prev == null || prev.outgoing != m.outgoing || m.date - prev.date > GROUP_GAP_MS
        val last = next == null || next.outgoing != m.outgoing || next.date - m.date > GROUP_GAP_MS
        items += ChatItem.Bubble(
            message = m,
            firstInGroup = first,
            lastInGroup = last,
            showStatus = m.outgoing && (m.id == lastOutgoingId || m.status == Status.FAILED),
        )
    }
    return items
}

@Composable
fun ConversationScreen(address: String, initialDraft: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { BullesApp.repo(context) }
    val colors = Bulles.colors
    val scope = rememberCoroutineScope()
    val threadKey = remember(address) { Phone.key(address) }
    val name = remember(address) { Contacts.name(context, address) }

    val version by repo.changes.collectAsState()
    val items by produceState(initialValue = emptyList<ChatItem>(), version, threadKey) {
        value = withContext(Dispatchers.IO) { buildItems(repo.messages(threadKey)).asReversed() }
    }
    var draft by rememberSaveable(address) { mutableStateOf(initialDraft) }
    val listState = rememberLazyListState()

    DisposableEffect(threadKey) {
        AppLock.visibleThreadKey = threadKey
        onDispose { if (AppLock.visibleThreadKey == threadKey) AppLock.visibleThreadKey = null }
    }
    LaunchedEffect(version, threadKey) {
        withContext(Dispatchers.IO) { repo.markRead(threadKey) }
        Notifications.cancel(context, threadKey)
    }
    LaunchedEffect(items.size) { if (items.isNotEmpty()) listState.animateScrollToItem(0) }

    fun send(body: String) {
        scope.launch(Dispatchers.IO) { SmsSender.send(context, address, body) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        ConversationHeader(name = name, address = address, onBack = onBack)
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
                            onRetry = {
                                repo.deleteMessage(item.message.id)
                                send(item.message.body)
                            },
                            onDelete = { repo.deleteMessage(item.message.id) },
                        )
                    }
                }
            }
        }
        ComposerBar(
            text = draft,
            onTextChange = { draft = it },
            onSend = {
                val body = draft.trim()
                if (body.isNotEmpty()) {
                    draft = ""
                    send(body)
                }
            },
        )
    }
}

@Composable
private fun ConversationHeader(name: String?, address: String, onBack: () -> Unit) {
    val colors = Bulles.colors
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
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(name, 44.dp)
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name ?: address, color = colors.text, fontSize = 12.sp)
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
) {
    val colors = Bulles.colors
    val m = item.message
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }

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
        Box {
            val background = if (m.outgoing) {
                Modifier.background(colors.sentBubble, shape)
            } else {
                Modifier.background(colors.receivedBubble, shape)
            }
            Text(
                m.body,
                color = if (m.outgoing) colors.sentText else colors.receivedText,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                modifier = Modifier
                    .widthIn(max = maxWidth)
                    .clip(shape)
                    .then(background)
                    .combinedClickable(onClick = {}, onLongClick = { menu = true })
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Copier") }, onClick = {
                    clipboard.setText(AnnotatedString(m.body))
                    menu = false
                })
                if (m.status == Status.FAILED) {
                    DropdownMenuItem(text = { Text("Renvoyer") }, onClick = {
                        menu = false
                        onRetry()
                    })
                }
                DropdownMenuItem(text = { Text("Supprimer", color = colors.danger) }, onClick = {
                    menu = false
                    onDelete()
                })
            }
        }
        if (item.showStatus) {
            val (label, color) = when (m.status) {
                Status.PENDING -> "Envoi…" to colors.secondaryText
                Status.SENT -> "Envoyé" to colors.secondaryText
                Status.DELIVERED -> "Distribué" to colors.secondaryText
                Status.FAILED -> "Non envoyé · Touchez pour renvoyer" to colors.danger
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
