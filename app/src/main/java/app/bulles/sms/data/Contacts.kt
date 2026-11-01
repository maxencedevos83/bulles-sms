package app.bulles.sms.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap

data class ContactMatch(val name: String, val number: String, val label: String? = null)

/** Lecture locale du carnet d'adresses, uniquement pour afficher les noms. */
object Contacts {
    private val cache = ConcurrentHashMap<String, String>()

    fun hasPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun clearCache() {
        cache.clear()
        photos.clear()
    }

    private val photos = ConcurrentHashMap<String, ByteArray>()

    /** Miniature de la photo du contact (lue localement dans le carnet d'adresses). */
    fun photo(context: Context, address: String): ByteArray? {
        if (address.isBlank() || !hasPermission(context)) return null
        val cached = photos.getOrPut(Phone.singleKey(address)) {
            try {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
                val thumb = context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                thumb?.let { t -> context.contentResolver.openInputStream(Uri.parse(t))?.use { it.readBytes() } }
            } catch (e: Exception) {
                null
            } ?: ByteArray(0)
        }
        return cached.takeIf { it.isNotEmpty() }
    }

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

    /** Tous les numéros du carnet d'adresses, triés par nom (lecture locale uniquement). */
    fun all(context: Context): List<ContactMatch> {
        if (!hasPermission(context)) return emptyList()
        return try {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
                ContactsContract.CommonDataKinds.Phone.LABEL,
            )
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection, null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC",
            )?.use { c ->
                val seen = HashSet<String>()
                buildList {
                    while (c.moveToNext()) {
                        val number = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                        val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: number
                        if (!seen.add(name.lowercase() + "|" + Phone.singleKey(number))) continue
                        val label = try {
                            ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                                context.resources, c.getInt(2), c.getString(3)
                            ).toString()
                        } catch (e: Exception) {
                            null
                        }
                        add(ContactMatch(name, number, label))
                    }
                }
            } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Filtre par nom (sans tenir compte des accents ni des majuscules, chaque mot tapé
     * doit apparaître) ou par numéro ("0612", "06 12", "+33612" trouvent "+33 6 12 …").
     */
    fun filter(contacts: List<ContactMatch>, query: String): List<ContactMatch> {
        val q = query.trim()
        if (q.isEmpty()) return contacts
        val words = normalize(q).split(' ').filter { it.isNotEmpty() }
        val digits = q.filter { it.isDigit() }
        val looksLikeNumber = digits.isNotEmpty() && q.none { it.isLetter() }
        val core = when {
            q.startsWith("+") && digits.length > 4 -> digits.drop(2) // indicatif pays
            q.startsWith("00") && digits.length > 5 -> digits.drop(4)
            digits.startsWith("0") -> digits.trimStart('0')
            else -> digits
        }
        return contacts.filter { c ->
            val name = normalize(c.name)
            val byName = words.isNotEmpty() && words.all { name.contains(it) }
            val byNumber = looksLikeNumber && run {
                val n = c.number.filter { it.isDigit() }
                n.contains(digits) || (core.length >= 2 && n.contains(core))
            }
            byName || byNumber
        }
    }

    private fun normalize(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
}
