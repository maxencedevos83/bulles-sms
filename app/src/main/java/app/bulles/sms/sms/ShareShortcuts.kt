package app.bulles.sms.sms

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.bulles.sms.MainActivity
import app.bulles.sms.R
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.Phone

/**
 * Conversations récentes proposées en tête du menu « Partager » d'Android.
 * Les raccourcis restent sur le téléphone ; les conversations masquées n'en ont jamais.
 */
object ShareShortcuts {
    const val CATEGORY = "app.bulles.sms.category.SHARE_TARGET"
    private const val PREFIX = "conv:"

    fun addressOf(shortcutId: String?): String? = shortcutId?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

    fun push(context: Context, address: String, name: String?) {
        runCatching {
            val photo = if (Phone.isGroup(address)) null else Contacts.photo(context, address)
            val icon = photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { IconCompat.createWithBitmap(it) }
                ?: IconCompat.createWithResource(context, R.mipmap.ic_launcher)
            val label = (name ?: address).take(40)
            val shortcut = ShortcutInfoCompat.Builder(context, PREFIX + address)
                .setShortLabel(label)
                .setLongLived(true)
                .setIcon(icon)
                .setCategories(setOf(CATEGORY))
                .setIntent(
                    Intent(context, MainActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .putExtra(Notifications.EXTRA_ADDRESS, address)
                )
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
        }
    }

    fun remove(context: Context, address: String) {
        runCatching {
            ShortcutManagerCompat.removeLongLivedShortcuts(context, listOf(PREFIX + address))
            ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(PREFIX + address))
        }
    }
}
