package app.bulles.sms.pc

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.bulles.sms.BullesApp
import app.bulles.sms.MainActivity
import app.bulles.sms.R
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * « Bulles sur PC » : le téléphone attend la connexion Bluetooth du PC associé et lui sert
 * les conversations. Service au premier plan (notification discrète) pour rester joignable.
 * Aucun accès Internet : tout passe par la liaison Bluetooth chiffrée.
 */
class PcLinkService : Service() {

    companion object {
        private const val CHANNEL = "pc_link"
        private const val NOTIFICATION_ID = 7301

        /** État affiché dans les réglages. */
        val status = MutableStateFlow("Arrêté")

        private val sessions = ConcurrentHashMap<String, Session>()
        private var instance: PcLinkService? = null

        fun hasPermission(context: Context) = Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        /** Démarre le service si « Bulles sur PC » est activé (sans effet sinon). */
        fun start(context: Context) {
            if (!PcPairing.isEnabled(context) || !hasPermission(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, PcLinkService::class.java))
            } catch (e: Exception) {
                // Android refuse parfois un démarrage en arrière-plan : il sera relancé à l'ouverture de l'app.
                status.value = "En attente de l'ouverture de Bulles"
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PcLinkService::class.java))
        }

        fun disconnect(pcId: String) {
            sessions[pcId]?.close()
        }
    }

    @Volatile
    private var stopped = false
    private var server: BluetoothServerSocket? = null
    private var serverThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Bulles sur PC", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Indique que le téléphone reste joignable par votre PC"
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            )
        } catch (e: Exception) {
            status.value = "Impossible de démarrer : autorisation Bluetooth manquante"
            stopSelf()
            return START_NOT_STICKY
        }
        if (!PcPairing.isEnabled(this) || !hasPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (serverThread?.isAlive != true) {
            stopped = false
            serverThread = thread(name = "bulles-pc-server") { serve() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        runCatching { server?.close() }
        sessions.values.forEach { it.close() }
        sessions.clear()
        PcPairing.connected.value = emptySet()
        status.value = "Arrêté"
        instance = null
        super.onDestroy()
    }

    private fun notification(): android.app.Notification {
        val names = PcPairing.connected.value
        val text = if (names.isEmpty()) "En attente de votre PC (Bluetooth)" else "Relié à " + names.joinToString(", ")
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle("Bulles sur PC")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun refreshNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }
        val names = PcPairing.connected.value
        status.value = if (names.isEmpty()) "En attente du PC" else "Relié à " + names.joinToString(", ")
    }

    @SuppressLint("MissingPermission")
    private fun serve() {
        while (!stopped) {
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null) {
                status.value = "Ce téléphone n'a pas de Bluetooth"
                return
            }
            if (!adapter.isEnabled) {
                status.value = "Bluetooth désactivé sur le téléphone"
                Thread.sleep(5000)
                continue
            }
            try {
                // Liaison authentifiée et chiffrée : seul un PC associé en Bluetooth peut se connecter.
                val socket = adapter.listenUsingRfcommWithServiceRecord("Bulles", PcProtocol.SERVICE_UUID)
                server = socket
                refreshNotification()
                while (!stopped) {
                    val client = socket.accept()
                    thread(name = "bulles-pc-session") { Session(this, client).run() }
                }
            } catch (e: IOException) {
                runCatching { server?.close() }
                if (!stopped) Thread.sleep(3000)
            } catch (e: SecurityException) {
                status.value = "Autorisation Bluetooth manquante"
                return
            }
        }
    }

    /** Une connexion d'un PC : association ou authentification, puis requêtes chiffrées. */
    private class Session(val service: PcLinkService, val socket: BluetoothSocket) {
        private val framer = PcProtocol.Framer(socket.inputStream, socket.outputStream)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val worker = Executors.newSingleThreadExecutor()
        private var pc: PcPairing.Pc? = null

        @Volatile
        private var lastIncoming = 0L

        fun close() {
            scope.cancel()
            worker.shutdownNow()
            runCatching { socket.close() }
        }

        fun run() {
            try {
                if (!handshake()) return
                val pc = pc ?: return
                sessions.put(pc.id, this)?.close()
                PcPairing.connected.value = PcPairing.connected.value + pc.name
                service.refreshNotification()
                watchChanges()
                while (true) {
                    val req = framer.read()
                    worker.execute { answer(req) }
                }
            } catch (e: Exception) {
                // Connexion fermée par le PC ou perdue.
            } finally {
                close()
                pc?.let { p ->
                    sessions.remove(p.id, this)
                    if (sessions.values.none { it.pc?.name == p.name }) {
                        PcPairing.connected.value = PcPairing.connected.value - p.name
                    }
                    if (!service.stopped) service.refreshNotification()
                }
            }
        }

        private fun error(message: String) = JSONObject().put("ok", false).put("error", message)

        private fun handshake(): Boolean {
            val context = service.applicationContext
            while (true) {
                val msg = framer.read()
                when (msg.optString("op")) {
                    "pair" -> {
                        if (!PcPairing.checkCode(msg.optString("code"))) {
                            framer.write(error("Code incorrect ou expiré. Affichez un nouveau code sur le téléphone."))
                            continue
                        }
                        val added = PcPairing.add(context, msg.getString("pc"), msg.optString("name", "PC"))
                        framer.write(
                            JSONObject().put("ok", true)
                                .put("secret", Base64.encodeToString(added.secret, Base64.NO_WRAP))
                                .put("phone", phoneName(context))
                        )
                    }
                    "hello" -> {
                        val found = PcPairing.find(context, msg.optString("pc"))
                        if (found == null) {
                            framer.write(error("unpaired"))
                            continue
                        }
                        val nonceC = Base64.decode(msg.getString("nonce"), Base64.NO_WRAP)
                        if (nonceC.size != 16) return false
                        val nonceS = PcProtocol.randomBytes(16)
                        framer.write(JSONObject().put("ok", true).put("nonce", Base64.encodeToString(nonceS, Base64.NO_WRAP)))
                        val proof = framer.read()
                        val expected = PcProtocol.hmac(found.secret, "bulles-pc".toByteArray(), nonceC, nonceS)
                        val given = runCatching { Base64.decode(proof.optString("mac"), Base64.NO_WRAP) }.getOrDefault(ByteArray(0))
                        if (proof.optString("op") != "proof" || !PcProtocol.equalsConstantTime(expected, given)) {
                            framer.write(error("Authentification refusée"))
                            return false
                        }
                        val mine = PcProtocol.hmac(found.secret, "bulles-phone".toByteArray(), nonceC, nonceS)
                        framer.write(JSONObject().put("ok", true).put("mac", Base64.encodeToString(mine, Base64.NO_WRAP)))
                        framer.startEncryption(PcProtocol.hmac(found.secret, "bulles-key".toByteArray(), nonceC, nonceS))
                        pc = found
                        return true
                    }
                    else -> {
                        framer.write(error("Non authentifié"))
                        return false
                    }
                }
            }
        }

        private fun phoneName(context: Context) = runCatching {
            android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
        }.getOrNull() ?: Build.MODEL

        private fun answer(req: JSONObject) {
            val id = req.opt("id")
            val response = try {
                val data = PcApi.handle(service.applicationContext, req.optString("op"), req)
                JSONObject().put("re", id).put("ok", true).put("data", data ?: JSONObject.NULL)
            } catch (e: Exception) {
                JSONObject().put("re", id).put("ok", false).put("error", e.message ?: e.javaClass.simpleName)
            }
            send(response)
        }

        private fun send(json: JSONObject) {
            try {
                framer.write(json)
            } catch (e: IOException) {
                close()
            }
        }

        /** Prévient le PC à chaque changement (nouveau message, accusé, lecture…). */
        private fun watchChanges() {
            val context = service.applicationContext
            val repo = BullesApp.repo(context)
            lastIncoming = repo.maxMessageId()
            scope.launch {
                repo.changes.collectLatest {
                    delay(300)
                    try {
                        val fresh = repo.incomingAfter(lastIncoming)
                        fresh.forEach { m ->
                            lastIncoming = maxOf(lastIncoming, m.id)
                            PcApi.incomingEvent(context, m)?.let { send(it) }
                        }
                        send(JSONObject().put("event", "changed"))
                    } catch (e: Exception) {
                        // Ignoré : la prochaine modification renverra l'état.
                    }
                }
            }
        }
    }
}
