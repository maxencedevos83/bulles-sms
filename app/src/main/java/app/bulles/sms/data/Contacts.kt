package app.bulles.sms.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap

data class ContactMatch(val name: String, val number: String)

/** Lecture locale du carnet d'adresses, uniquement pour afficher les noms. */
object Contacts {
    private val cache = ConcurrentHashMap<String, String>()

    fun hasPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun clearCache() = cache.clear()

    fun name(context: Context, address: String): String? {
        if (address.isBlank() || !hasPermission(context)) return null
        val cached = cache.getOrPut(address) { lookup(context, address) ?: "" }
        return cached.ifEmpty { null }
    }

    private fun lookup(context: Context, address: String): String? = try {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
        context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) {
        null
    }

    /** Fiche du contact correspondant au numéro, ou écran « Nouveau contact » prérempli. */
    fun openIntent(context: Context, address: String): android.content.Intent {
        val uri = if (hasPermission(context)) try {
            val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
            context.contentResolver.query(
                lookup,
                arrayOf(ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.LOOKUP_KEY),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) ContactsContract.Contacts.getLookupUri(c.getLong(0), c.getString(1)) else null
            }
        } catch (e: Exception) {
            null
        } else null
        return if (uri != null) {
            android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
        } else {
            android.content.Intent(ContactsContract.Intents.Insert.ACTION)
                .setType(ContactsContract.RawContacts.CONTENT_TYPE)
                .putExtra(ContactsContract.Intents.Insert.PHONE, address)
        }
    }

    fun search(context: Context, query: String, limit: Int = 20): List<ContactMatch> {
        if (query.isBlank() || !hasPermission(context)) return emptyList()
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
                Uri.encode(query)
            )
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                val seen = HashSet<String>()
                buildList {
                    while (c.moveToNext() && size < limit) {
                        val name = c.getString(0) ?: continue
                        val number = c.getString(1) ?: continue
                        if (seen.add(Phone.key(number))) add(ContactMatch(name, number))
                    }
                }
            } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }
}
