package app.bulles.sms.data

import android.content.Context
import android.net.Uri
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Sauvegarde chiffrée de tous les messages dans un fichier choisi par l'utilisateur.
 * Clé dérivée du mot de passe (PBKDF2-SHA256), contenu compressé puis chiffré en AES-256-GCM
 * par blocs de 64 Ko (chaque bloc est authentifié, l'ordre et la fin du fichier aussi).
 * Sans le mot de passe, le fichier est illisible.
 */
object Backup {
    private val MAGIC = "BULLESBK1".toByteArray()
    private const val ITERATIONS = 210_000
    private const val CHUNK = 64 * 1024

    private const val REC_END = 0
    private const val REC_MESSAGE = 1
    private const val REC_BLOCKED = 2
    private const val REC_THREAD = 3

    class WrongPassword : Exception()

    fun export(context: Context, uri: Uri, password: CharArray, repo: MessageRepository): Int {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt, ITERATIONS)
        var count = 0
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("Fichier inaccessible")
        out.use { raw ->
            raw.write(MAGIC)
            raw.write(salt)
            raw.write(ByteBuffer.allocate(4).putInt(ITERATIONS).array())
            val data = DataOutputStream(GZIPOutputStream(EncryptingStream(raw, key)).buffered())
            repo.forEachMessageForBackup { m ->
                data.writeByte(REC_MESSAGE)
                data.writeUTF(m.address)
                writeLong(data, m.body)
                data.writeLong(m.date)
                data.writeBoolean(m.outgoing)
                data.writeInt(m.status)
                data.writeBoolean(m.read)
                data.writeInt(m.kind)
                data.writeBoolean(m.sender != null)
                m.sender?.let { data.writeUTF(it) }
                data.writeInt(m.attachments.size)
                for (a in m.attachments) {
                    data.writeUTF(a.mime)
                    data.writeInt(a.data.size)
                    data.write(a.data)
                }
                data.writeInt(m.reactions.size)
                for ((sender, emoji) in m.reactions) {
                    data.writeUTF(sender)
                    data.writeUTF(emoji)
                }
                count++
            }
            for ((_, address) in repo.blockedNumbers()) {
                data.writeByte(REC_BLOCKED)
                data.writeUTF(address)
            }
            for ((threadKey, flags) in repo.threadFlags()) {
                data.writeByte(REC_THREAD)
                data.writeUTF(threadKey)
                data.writeBoolean(flags.first)
                data.writeBoolean(flags.second)
            }
            data.writeByte(REC_END)
            data.close() // termine le gzip puis écrit le dernier bloc chiffré
        }
        return count
    }

    /** Restaure les messages absents de l'appareil. Renvoie le nombre de messages ajoutés. */
    fun import(context: Context, uri: Uri, password: CharArray, repo: MessageRepository): Int {
        val input = context.contentResolver.openInputStream(uri) ?: error("Fichier inaccessible")
        var added = 0
        input.use { raw ->
            val header = DataInputStream(raw)
            val magic = ByteArray(MAGIC.size).also { header.readFully(it) }
            if (!magic.contentEquals(MAGIC)) error("Ce fichier n'est pas une sauvegarde Bulles")
            val salt = ByteArray(16).also { header.readFully(it) }
            val iterations = header.readInt()
            val key = deriveKey(password, salt, iterations)
            val data = DataInputStream(GZIPInputStream(DecryptingStream(raw, key)).buffered())
            try {
                loop@ while (true) {
                    when (data.readUnsignedByte()) {
                        REC_END -> break@loop
                        REC_MESSAGE -> {
                            val address = data.readUTF()
                            val body = readLong(data)
                            val date = data.readLong()
                            val outgoing = data.readBoolean()
                            val status = data.readInt()
                            val read = data.readBoolean()
                            val kind = data.readInt()
                            val sender = if (data.readBoolean()) data.readUTF() else null
                            val attachments = List(data.readInt()) {
                                val mime = data.readUTF()
                                val bytes = ByteArray(data.readInt()).also { data.readFully(it) }
                                NewAttachment(mime, bytes)
                            }
                            val reactions = List(data.readInt()) { data.readUTF() to data.readUTF() }
                            val id = repo.insert(
                                address = address, body = body, date = date, outgoing = outgoing,
                                status = status, read = read, notify = false, kind = kind,
                                sender = sender, attachments = attachments,
                            )
                            if (id != -1L) {
                                added++
                                for ((s, e) in reactions) repo.restoreReaction(id, s, e)
                                if (status == Status.SCHEDULED && date > System.currentTimeMillis()) {
                                    app.bulles.sms.sms.Scheduler.setAlarm(context, id, date)
                                }
                            }
                        }
                        REC_BLOCKED -> repo.block(data.readUTF())
                        REC_THREAD -> {
                            val threadKey = data.readUTF()
                            val pinned = data.readBoolean()
                            val archived = data.readBoolean()
                            if (pinned) repo.setPinned(threadKey, true)
                            if (archived) repo.setArchived(threadKey, true)
                        }
                        else -> error("Sauvegarde endommagée")
                    }
                }
            } finally {
                repo.notifyChanged()
            }
        }
        return added
    }

    // writeUTF est limité à 64 Ko : les longs messages sont écrits avec leur taille.
    private fun writeLong(out: DataOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readLong(input: DataInputStream): String {
        val bytes = ByteArray(input.readInt()).also { input.readFully(it) }
        return String(bytes, Charsets.UTF_8)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    private fun aad(index: Long, last: Boolean): ByteArray =
        ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array()

    /** Format d'un bloc : [dernier ? 1 : 0][taille][nonce 12 octets][texte chiffré + tag]. */
    private class EncryptingStream(private val out: OutputStream, private val key: SecretKeySpec) : OutputStream() {
        private val buffer = ByteArray(CHUNK)
        private var size = 0
        private var index = 0L
        private val random = SecureRandom()

        override fun write(b: Int) {
            if (size == CHUNK) flushChunk(last = false)
            buffer[size++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off
            var remaining = len
            while (remaining > 0) {
                if (size == CHUNK) flushChunk(last = false)
                val n = minOf(remaining, CHUNK - size)
                System.arraycopy(b, o, buffer, size, n)
                size += n
                o += n
                remaining -= n
            }
        }

        private fun flushChunk(last: Boolean) {
            val nonce = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad(index++, last))
            val encrypted = cipher.doFinal(buffer, 0, size)
            out.write(if (last) 1 else 0)
            out.write(ByteBuffer.allocate(4).putInt(encrypted.size).array())
            out.write(nonce)
            out.write(encrypted)
            size = 0
        }

        override fun close() {
            flushChunk(last = true)
            out.flush()
        }
    }

    private class DecryptingStream(input: InputStream, private val key: SecretKeySpec) : InputStream() {
        private val input = DataInputStream(input)
        private var chunk = ByteArray(0)
        private var pos = 0
        private var index = 0L
        private var finished = false

        private fun next(): Boolean {
            if (finished) return false
            val last = try {
                input.readUnsignedByte() == 1
            } catch (e: EOFException) {
                error("Sauvegarde incomplète")
            }
            val length = input.readInt()
            if (length < 16 || length > CHUNK + 16) error("Sauvegarde endommagée")
            val nonce = ByteArray(12).also { input.readFully(it) }
            val encrypted = ByteArray(length).also { input.readFully(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad(index++, last))
            chunk = try {
                cipher.doFinal(encrypted)
            } catch (e: AEADBadTagException) {
                throw WrongPassword()
            }
            pos = 0
            finished = last
            return true
        }

        override fun read(): Int {
            while (pos >= chunk.size) if (!next()) return -1
            return chunk[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos >= chunk.size) if (!next()) return -1
            val n = minOf(len, chunk.size - pos)
            System.arraycopy(chunk, pos, b, off, n)
            pos += n
            return n
        }
    }
}

/** Message complet tel qu'écrit dans une sauvegarde. */
class BackupMessage(
    val address: String,
    val body: String,
    val date: Long,
    val outgoing: Boolean,
    val status: Int,
    val read: Boolean,
    val kind: Int,
    val sender: String?,
    val attachments: List<NewAttachment>,
    val reactions: List<Pair<String, String>>,
)
