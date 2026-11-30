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
    private const val CODE_LIFETIME_MS = 5 * 60 * 1000L
    private const val MAX_ATTEMPTS = 5

    /** Code d'association affiché sur le téléphone, et sa date d'expiration. */
    data class Code(val value: String, val expiresAt: Long)

    private val _code = MutableStateFlow<Code?>(null)
    val code: StateFlow<Code?> = _code
    private var attempts = 0

    /** PC actuellement connectés (noms), pour l'affichage dans les réglages. */
    val connected = MutableStateFlow<Set<String>>(emptySet())

    /** Une association vient d'aboutir (nom du PC). */
    val justPaired = MutableStateFlow<String?>(null)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("enabled", enabled).apply()

    fun newCode(): Code {
        val value = (PcProtocol.randomBytes(4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) } % 1_000_000)
            .toString().padStart(6, '0')
        attempts = 0
        return Code(value, System.currentTimeMillis() + CODE_LIFETIME_MS).also { _code.value = it }
    }

    fun cancelCode() {
        _code.value = null
    }

    /** Vérifie le code saisi sur le PC. Après 5 erreurs, le code est annulé. */
    @Synchronized
    fun checkCode(entered: String): Boolean {
        val current = _code.value ?: return false
        if (System.currentTimeMillis() > current.expiresAt) {
            _code.value = null
            return false
        }
        val ok = PcProtocol.equalsConstantTime(entered.trim().toByteArray(), current.value.toByteArray())
        if (ok) {
            _code.value = null
        } else if (++attempts >= MAX_ATTEMPTS) {
            _code.value = null
        }
        return ok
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
    fun add(context: Context, id: String, name: String): Pc {
        val pc = Pc(id, name.take(60).ifBlank { "PC" }, PcProtocol.randomBytes(32), System.currentTimeMillis())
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
