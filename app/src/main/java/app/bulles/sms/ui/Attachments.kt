package app.bulles.sms.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.bulles.sms.BullesApp
import app.bulles.sms.data.NewAttachment
import app.bulles.sms.mms.MediaKind
import app.bulles.sms.mms.MmsFiles
import app.bulles.sms.mms.MmsSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** Copies déchiffrées temporaires, pour ouvrir une vidéo ou un contact dans une autre app. */
object MediaFiles {
    private const val DIR = "shared"

    fun clear(context: Context) {
        File(context.cacheDir, DIR).listFiles()?.forEach { it.delete() }
    }

    fun write(context: Context, name: String, data: ByteArray): File {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        return File(dir, name).apply { writeBytes(data) }
    }

    /** Ouvre la pièce jointe [id] dans l'app adaptée (lecteur vidéo, Contacts…). */
    fun open(context: Context, id: Long, mime: String) {
        val data = BullesApp.repo(context).attachmentData(id) ?: return
        val file = write(context, "$id.${MediaKind.extension(mime)}", data)
        val uri = FileProvider.getUriForFile(context, MmsFiles.authority(context), file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(context, "Aucune app ne peut ouvrir ce fichier.", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Lit une vidéo choisie, si elle tient dans un MMS. */
    fun readVideo(context: Context, uri: Uri): Result<NewAttachment> {
        val max = (MmsSender.maxMessageSize(context) * 0.9).toInt()
        val size = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
        if (size > max) return Result.failure(IllegalArgumentException(tooBig(max)))
        val data = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            ?: return Result.failure(IllegalStateException("Vidéo illisible."))
        if (data.size > max) return Result.failure(IllegalArgumentException(tooBig(max)))
        val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("video/") } ?: "video/mp4"
        return Result.success(NewAttachment(mime, data))
    }

    private fun tooBig(max: Int) =
        "Vidéo trop lourde pour un MMS (${max / 1024} Ko maximum chez votre opérateur). Choisissez une vidéo très courte."

    /** Carte de contact (vCard) du contact choisi. */
    fun readContact(context: Context, contactUri: Uri): NewAttachment? = try {
        val lookupKey = context.contentResolver.query(
            contactUri, arrayOf(ContactsContract.Contacts.LOOKUP_KEY), null, null, null
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
        lookupKey?.let { key ->
            val vcardUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, key)
            context.contentResolver.openAssetFileDescriptor(vcardUri, "r")?.use { fd ->
                fd.createInputStream().use { it.readBytes() }
            }
        }?.let { NewAttachment("text/x-vcard", it) }
    } catch (e: Exception) {
        null
    }
}

/** Lecture des messages vocaux dans la conversation (un seul à la fois). */
object AudioPlayer {
    private val _playing = MutableStateFlow<Long?>(null)
    val playing: StateFlow<Long?> = _playing
    private var player: MediaPlayer? = null

    fun toggle(context: Context, id: Long, mime: String) {
        if (_playing.value == id) {
            stop()
            return
        }
        stop()
        val data = BullesApp.repo(context).attachmentData(id) ?: return
        val file = MediaFiles.write(context, "play.${MediaKind.extension(mime)}", data)
        try {
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { stop() }
                prepare()
                start()
            }
            _playing.value = id
        } catch (e: Exception) {
            stop()
        }
    }

    fun stop() {
        runCatching { player?.release() }
        player = null
        _playing.value = null
    }
}

/** Pièce jointe autre qu'une photo, dans une bulle : vidéo, message vocal ou contact. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaTile(id: Long, mime: String, outgoing: Boolean, maxWidth: Dp, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val colors = Bulles.colors
    val kind = MediaKind.of(mime)
    val playing by AudioPlayer.playing.collectAsState()
    val contactName by produceState<String?>(null, id) {
        if (kind == MediaKind.CONTACT) {
            value = withContext(Dispatchers.IO) { BullesApp.repo(context).attachmentData(id)?.let(MediaKind::contactName) }
        }
    }
    val (icon, title, subtitle) = when (kind) {
        MediaKind.VIDEO -> Triple("🎬", "Vidéo", "Touchez pour regarder")
        MediaKind.AUDIO -> Triple(if (playing == id) "⏹" else "▶️", "Message vocal", if (playing == id) "Lecture…" else "Touchez pour écouter")
        MediaKind.CONTACT -> Triple("👤", contactName ?: "Contact", "Touchez pour ajouter aux contacts")
        else -> Triple("📎", "Pièce jointe", mime)
    }
    val background = if (outgoing) Modifier.background(colors.sentBubble, RoundedCornerShape(18.dp))
    else Modifier.background(colors.receivedBubble, RoundedCornerShape(18.dp))
    val textColor = if (outgoing) colors.sentText else colors.receivedText
    Row(
        Modifier
            .widthIn(min = 180.dp, max = maxWidth)
            .clip(RoundedCornerShape(18.dp))
            .then(background)
            .combinedClickable(
                onClick = {
                    Thread {
                        if (kind == MediaKind.AUDIO) AudioPlayer.toggle(context, id, mime) else MediaFiles.open(context, id, mime)
                    }.start()
                },
                onLongClick = onLongClick,
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 24.sp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = textColor, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(subtitle, color = textColor.copy(alpha = 0.75f), fontSize = 13.sp, maxLines = 1)
        }
    }
}

/** Enregistrement d'un message vocal (AMR, le format le plus compatible avec les MMS). */
@Composable
fun VoiceRecorderDialog(onDismiss: () -> Unit, onRecorded: (NewAttachment) -> Unit) {
    val context = LocalContext.current
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var startedAt by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }
    val file = remember { File(context.cacheDir, "voice.amr") }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) askMic.launch(Manifest.permission.RECORD_AUDIO) }

    fun stop(): Boolean {
        val r = recorder ?: return false
        recorder = null
        return runCatching { r.stop() }.isSuccess.also { r.release() }
    }

    fun start() {
        file.delete()
        val max = (MmsSender.maxMessageSize(context) * 0.85).toLong()
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.AMR_NB)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
            r.setMaxFileSize(max)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            startedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            r.release()
            Toast.makeText(context, "Impossible d'utiliser le micro.", Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(recorder) {
        while (recorder != null) {
            elapsed = System.currentTimeMillis() - startedAt
            delay(250)
        }
    }
    DisposableEffect(Unit) { onDispose { stop(); file.delete() } }

    val recording = recorder != null
    val seconds = elapsed / 1000
    AlertDialog(
        onDismissRequest = { stop(); onDismiss() },
        title = { Text("Message vocal") },
        text = {
            Text(
                when {
                    !granted -> "Autorisez le micro pour enregistrer."
                    recording -> "🔴 Enregistrement… %d:%02d".format(seconds / 60, seconds % 60)
                    file.exists() && file.length() > 0 -> "Enregistré (%d:%02d). Ajoutez-le au message ou recommencez.".format(seconds / 60, seconds % 60)
                    else -> "Touchez « Enregistrer » et parlez."
                }
            )
        },
        confirmButton = {
            when {
                !granted -> TextButton(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Autoriser") }
                recording -> TextButton(onClick = { stop() }) { Text("Arrêter") }
                file.exists() && file.length() > 0 -> TextButton(onClick = {
                    onRecorded(NewAttachment("audio/amr", file.readBytes()))
                    onDismiss()
                }) { Text("Ajouter") }
                else -> TextButton(onClick = { start() }) { Text("Enregistrer") }
            }
        },
        dismissButton = {
            Row {
                if (!recording && file.exists() && file.length() > 0) {
                    TextButton(onClick = { start() }) { Text("Recommencer") }
                }
                TextButton(onClick = { stop(); onDismiss() }) { Text("Annuler") }
            }
        },
    )
}
