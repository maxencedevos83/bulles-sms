package app.bulles.sms.pc

import android.content.Context
import android.util.Base64
import app.bulles.sms.data.DatabaseKey
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * PC associés à Bulles. La liste (avec le secret de chaque PC) est chiffrée par la clé de la
 * base de messages, elle-même protégée par le Keystore du téléphone.
 */
object PcPairing {
    data class Pc(val id: String, val name: String, val secret: ByteArray, val pairedAt: Long)

    private const val PREFS = "pc_link"
    private const val WINDOW_MS = 5 * 60 * 1000L

    /** Demande d'association en attente de votre accord sur le téléphone. */
    class Request(val pcName: String, val code: String) {
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
    }

    /** Fin de la fenêtre d'association (« Associer un PC » touché), ou null si fermée. */
    private val _window = MutableStateFlow<Long?>(null)
    val window: StateFlow<Long?> = _window

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request

    /** PC actuellement connectés (noms), pour l'affichage dans les réglages. */
    val connected = MutableStateFlow<Set<String>>(emptySet())

    /** Une association vient d'aboutir (nom du PC). */
    val justPaired = MutableStateFlow<String?>(null)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("enabled", enabled).apply()

    /** Identifiant de ce téléphone (pour que le PC le retrouve si son adresse IP change). */
    fun phoneId(context: Context): String {
        val p = prefs(context)
        p.getString("phone_id", null)?.let { return it }
        val id = PcProtocol.randomBytes(12).joinToString("") { "%02x".format(it) }
        p.edit().putString("phone_id", id).apply()
        return id
    }

    fun openWindow() {
        _window.value = System.currentTimeMillis() + WINDOW_MS
    }

    fun closeWindow() {
        _window.value = null
        _request.value?.answer?.complete(false)
        _request.value = null
    }

    fun isWindowOpen(): Boolean = (_window.value ?: 0L) > System.currentTimeMillis()

    /** Montre la demande dans les réglages ; une seule à la fois. */
    @Synchronized
    fun submit(request: Request): Boolean {
        if (_request.value != null) return false
        _request.value = request
        return true
    }

    fun answer(accept: Boolean) {
        val r = _request.value ?: return
        _request.value = null
        if (accept) _window.value = null
        r.answer.complete(accept)
    }

    fun clear(request: Request) {
        if (_request.value === request) _request.value = null
    }

    @Synchronized
    fun all(context: Context): List<Pc> {
        val stored = prefs(context).getString("pcs", null) ?: return emptyList()
        return try {
            val array = JSONArray(String(decrypt(context, Base64.decode(stored, Base64.NO_WRAP)), Charsets.UTF_8))
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Pc(o.getString("id"), o.getString("name"), Base64.decode(o.getString("secret"), Base64.NO_WRAP), o.optLong("pairedAt"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun find(context: Context, id: String): Pc? = all(context).firstOrNull { it.id == id }

    @Synchronized
    fun add(context: Context, id: String, name: String, secret: ByteArray): Pc {
        val pc = Pc(id, name.take(60).ifBlank { "PC" }, secret, System.currentTimeMillis())
        save(context, all(context).filter { it.id != id } + pc)
        justPaired.value = pc.name
        return pc
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        save(context, all(context).filter { it.id != id })
        PcLinkService.disconnect(id)
    }

    private fun save(context: Context, pcs: List<Pc>) {
        val array = JSONArray()
        pcs.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("secret", Base64.encodeToString(it.secret, Base64.NO_WRAP))
                    .put("pairedAt", it.pairedAt)
            )
        }
        val encrypted = encrypt(context, array.toString().toByteArray(Charsets.UTF_8))
        prefs(context).edit().putString("pcs", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()
    }

    private fun key(context: Context) = SecretKeySpec(PcProtocol.hmac(DatabaseKey.get(context), "bulles-pc-list".toByteArray()), "AES")

    private fun encrypt(context: Context, data: ByteArray): ByteArray {
        val iv = PcProtocol.randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(context), GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(data)
    }

    private fun decrypt(context: Context, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(context), GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12)
    }
}
