package app.bulles.sms.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.bulles.sms.BullesApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

private fun decode(bytes: ByteArray, maxSize: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSize) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?.asImageBitmap()
}

private fun readUri(context: Context, uri: Uri): ByteArray? = try {
    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
} catch (e: Exception) {
    null
}

/** Image d'une pièce jointe, déchiffrée depuis la base à la demande. */
@Composable
fun rememberAttachmentImage(id: Long, maxSize: Int = 1080): State<ImageBitmap?> {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, id, maxSize) {
        value = withContext(Dispatchers.IO) { BullesApp.repo(context).attachmentData(id)?.let { decode(it, maxSize) } }
    }
}

/** Photo de groupe (choisie dans Bulles) ou photo du contact. */
@Composable
fun rememberAvatarPhoto(address: String): State<ImageBitmap?> {
    val context = LocalContext.current
    val version = BullesApp.repo(context).changes.collectAsState().value
    return produceState<ImageBitmap?>(null, address, version) {
        value = withContext(Dispatchers.IO) {
            val bytes = if (app.bulles.sms.data.Phone.isGroup(address)) {
                BullesApp.repo(context).groupPhoto(app.bulles.sms.data.Phone.key(address))
            } else {
                app.bulles.sms.data.Contacts.photo(context, address)
            }
            bytes?.let { decode(it, 256) }
        }
    }
}

/** Miniature d'une photo choisie mais pas encore envoyée. */
@Composable
fun rememberUriThumbnail(uri: Uri, maxSize: Int = 256): State<ImageBitmap?> {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { readUri(context, uri)?.let { decode(it, maxSize) } }
    }
}
