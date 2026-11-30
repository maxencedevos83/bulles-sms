package app.bulles.sms.pc

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * Protocole « Bulles sur PC » (identique côté Windows, voir windows/Bulles.Windows/Link.cs).
 *
 * Trame : longueur sur 4 octets (big-endian) puis contenu. Avant l'authentification le contenu
 * est du JSON UTF-8 ; ensuite chaque trame est chiffrée en AES-256-GCM avec une clé de session
 * propre à la connexion, dérivée du secret partagé lors de l'association. Le secret lui-même ne
 * circule qu'une fois, à l'association (protégée par le chiffrement Bluetooth et le code à 6 chiffres).
 */
object PcProtocol {
    /** Service Bluetooth RFCOMM de Bulles. */
    val SERVICE_UUID: UUID = UUID.fromString("6b1e5a3c-2f4d-4b8e-9c71-b0b1e5000001")
    const val VERSION = 1
    private const val MAX_FRAME = 24 * 1024 * 1024

    private val random = SecureRandom()

    fun randomBytes(size: Int) = ByteArray(size).also { random.nextBytes(it) }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { mac.update(it) }
        return mac.doFinal()
    }

    fun equalsConstantTime(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    class Framer(input: InputStream, output: OutputStream) {
        private val input = DataInputStream(input)
        private val output = DataOutputStream(output)
        private var key: SecretKeySpec? = null
        private var sendCounter = 0L
        private var receiveCounter = 0L

        /** Active le chiffrement : [sendDir] / [receiveDir] distinguent les deux sens (2 = téléphone → PC). */
        private var sendDir: Byte = 2
        private var receiveDir: Byte = 1

        fun startEncryption(sessionKey: ByteArray) {
            key = SecretKeySpec(sessionKey, "AES")
        }

        fun readRaw(): ByteArray {
            val length = input.readInt()
            if (length < 0 || length > MAX_FRAME) throw IOException("Trame invalide")
            val data = ByteArray(length)
            input.readFully(data)
            return data
        }

        fun read(): JSONObject {
            var data = readRaw()
            val k = key
            if (k != null) {
                if (data.size < 12 + 16) throw IOException("Trame trop courte")
                val nonce = data.copyOfRange(0, 12)
                val expected = nonceFor(receiveDir, receiveCounter)
                if (!equalsConstantTime(nonce, expected)) throw IOException("Trame rejouée")
                receiveCounter++
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, nonce))
                data = cipher.doFinal(data, 12, data.size - 12)
            }
            return JSONObject(String(data, Charsets.UTF_8))
        }

        @Synchronized
        fun write(json: JSONObject) {
            var data = json.toString().toByteArray(Charsets.UTF_8)
            val k = key
            if (k != null) {
                val nonce = nonceFor(sendDir, sendCounter++)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, nonce))
                data = nonce + cipher.doFinal(data)
            }
            output.writeInt(data.size)
            output.write(data)
            output.flush()
        }

        private fun nonceFor(dir: Byte, counter: Long): ByteArray =
            ByteBuffer.allocate(12).put(dir).put(0).put(0).put(0).putLong(counter).array()
    }
}
