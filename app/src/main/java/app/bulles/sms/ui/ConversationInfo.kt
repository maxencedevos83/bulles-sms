package app.bulles.sms.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.bulles.sms.BullesApp
import app.bulles.sms.data.SharedLink
import app.bulles.sms.data.SharedMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class InfoContent(val media: List<SharedMedia>, val links: List<SharedLink>)

/** « Infos » d'une conversation : photos, vidéos et liens échangés. */
@Composable
fun ConversationInfoDialog(threadKey: String, title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { BullesApp.repo(context) }
    val colors = Bulles.colors
    val scope = rememberCoroutineScope()
    val version by repo.changes.collectAsState()
    val content by produceState<InfoContent?>(null, version, threadKey) {
        value = withContext(Dispatchers.IO) { InfoContent(repo.sharedMedia(threadKey), repo.sharedLinks(threadKey)) }
    }
    var tab by remember { mutableStateOf(0) }
    var viewer by remember { mutableStateOf<Long?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    color = colors.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "OK",
                    color = colors.accent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
            val c = content
            Row(
                Modifier
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .fillMaxWidth()
                    .background(colors.field, RoundedCornerShape(9.dp))
                    .padding(2.dp),
            ) {
                listOf(
                    "Photos et vidéos" + (c?.media?.size?.let { " ($it)" } ?: ""),
                    "Liens" + (c?.links?.size?.let { " ($it)" } ?: ""),
                ).forEachIndexed { i, label ->
                    Text(
                        label,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (tab == i) colors.card else Color.Transparent)
                            .clickable { tab = i }
                            .padding(vertical = 7.dp),
                    )
                }
            }
            when {
                c == null -> Unit
                tab == 0 && c.media.isEmpty() -> Empty("Aucune photo ni vidéo dans cette conversation")
                tab == 1 && c.links.isEmpty() -> Empty("Aucun lien dans cette conversation")
                tab == 0 -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp),
                ) {
                    items(c.media.chunked(3), key = { row -> row.first().attachmentId }) { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 2.dp)) {
                            for (m in row) {
                                MediaThumb(m, Modifier.weight(1f)) {
                                    if (m.mime.startsWith("image/")) viewer = m.attachmentId
                                    else scope.launch(Dispatchers.IO) { MediaFiles.open(context, m.attachmentId, m.mime) }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(c.links, key = { "${it.date}-${it.url}" }) { link ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text(
                                Uri.parse(link.url).host?.removePrefix("www.") ?: link.url,
                                color = colors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(link.url, color = colors.accent, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                (if (link.outgoing) "Envoyé · " else "Reçu · ") + Format.separator(link.date),
                                color = colors.secondaryText,
                                fontSize = 12.sp,
                            )
                        }
                        Box(Modifier.padding(start = 16.dp)) { Hairline() }
                    }
                }
            }
        }
    }
    viewer?.let { id ->
        val image by rememberAttachmentImage(id, maxSize = 2048)
        Dialog(onDismissRequest = { viewer = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable { viewer = null },
                contentAlignment = Alignment.Center,
            ) {
                image?.let { Image(it, contentDescription = "Photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
            }
        }
    }
}

@Composable
private fun Empty(text: String) {
    Text(
        text,
        color = Bulles.colors.secondaryText,
        fontSize = 16.sp,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 80.dp, start = 24.dp, end = 24.dp),
    )
}

@Composable
private fun MediaThumb(media: SharedMedia, modifier: Modifier, onClick: () -> Unit) {
    val colors = Bulles.colors
    Box(
        modifier
            .aspectRatio(1f)
            .background(colors.field)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (media.mime.startsWith("image/")) {
            val image by rememberAttachmentImage(media.attachmentId, maxSize = 360)
            image?.let { Image(it, contentDescription = "Photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        } else {
            Text("▶", color = colors.text, fontSize = 30.sp)
            Text(
                "Vidéo",
                color = colors.secondaryText,
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp),
            )
        }
    }
}
