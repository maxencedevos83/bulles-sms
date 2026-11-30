package app.bulles.sms.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import app.bulles.sms.BullesApp
import app.bulles.sms.data.Settings
import app.bulles.sms.data.SystemImport
import app.bulles.sms.security.AppLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(onBack: () -> Unit, onScreenshotSettingChanged: () -> Unit, onTrash: () -> Unit = {}) {
    val context = LocalContext.current
    val activity = context as FragmentActivity
    val colors = Bulles.colors
    val settings = remember { Settings(context) }
    val scope = rememberCoroutineScope()

    var lock by remember { mutableStateOf(settings.lockEnabled) }
    var hideContent by remember { mutableStateOf(settings.hideNotificationContent) }
    var blockScreenshots by remember { mutableStateOf(settings.blockScreenshots) }
    var importing by remember { mutableStateOf(false) }
    var sounds by remember { mutableStateOf(settings.sounds) }
    var filterUnknown by remember { mutableStateOf(settings.filterUnknown) }
    var undoSend by remember { mutableStateOf(settings.undoSend) }
    var expireCodes by remember { mutableStateOf(settings.expireCodes) }
    var editQuickReplies by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.groupedBackground)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onBack)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackChevron()
            Spacer(Modifier.width(6.dp))
            Text("Messages", color = colors.accent, fontSize = 17.sp)
        }
        Text(
            "Réglages",
            color = colors.text,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, bottom = 12.dp),
        )

        NotificationsSection()

        PcLinkSection()

        Section("Sécurité") {
            SwitchRow("Verrouiller l'app (empreinte, visage ou code)", lock) { enabled ->
                if (enabled && !AppLock.isAvailable(context)) {
                    Toast.makeText(context, "Configurez d'abord un verrouillage d'écran sur le téléphone.", Toast.LENGTH_LONG).show()
                } else {
                    // On confirme l'identité avant d'activer ou de désactiver le verrou.
                    AppLock.authenticate(activity, "Confirmer votre identité") {
                        AppLock.setEnabled(enabled)
                        lock = enabled
                    }
                }
            }
            Divider()
            SwitchRow("Masquer le contenu des notifications", hideContent) {
                settings.hideNotificationContent = it
                hideContent = it
            }
            Divider()
            SwitchRow("Ranger à part les messages des inconnus (sans notification)", filterUnknown) {
                settings.filterUnknown = it
                filterUnknown = it
            }
            Divider()
            SwitchRow("Bloquer les captures d'écran", blockScreenshots) {
                settings.blockScreenshots = it
                blockScreenshots = it
                onScreenshotSettingChanged()
            }
        }

        Section("Apparence") {
            ChoiceRow("Thème", listOf("Auto", "Clair", "Sombre"), Appearance.theme) {
                settings.theme = it
                Appearance.theme = it
            }
            Divider()
            ChoiceRow("Texte", Appearance.textScales.map { it.first }, Appearance.textSize) {
                settings.textSize = it
                Appearance.textSize = it
            }
            Divider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Couleur des bulles", color = colors.text, fontSize = 17.sp)
                Spacer(Modifier.height(8.dp))
                Row {
                    Appearance.palette.forEachIndexed { i, (label, top, bottom) ->
                        Box(
                            Modifier
                                .padding(end = 10.dp)
                                .size(34.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(top, bottom)))
                                .clickable {
                                    settings.bubbleColor = i
                                    Appearance.bubbleColor = i
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (Appearance.bubbleColor == i) Text("✓", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Section("Sons") {
            SwitchRow("Sons d'envoi et de réception", sounds) {
                settings.sounds = it
                sounds = it
            }
            Divider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, "messages_v2")
                            )
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp)
            ) {
                Text("Changer le son des notifications", color = colors.accent, fontSize = 17.sp)
            }
        }

        Section("Messages") {
            SwitchRow("Annuler l'envoi pendant 5 secondes", undoSend) {
                settings.undoSend = it
                undoSend = it
            }
            Divider()
            SwitchRow("Effacer les codes de validation après 24 h", expireCodes) {
                settings.expireCodes = it
                expireCodes = it
            }
            Divider()
            LinkRow("Réponses rapides") { editQuickReplies = true }
            Divider()
            LinkRow("Récemment supprimés", onTrash)
            Divider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !importing) {
                        importing = true
                        scope.launch {
                            val count = withContext(Dispatchers.IO) {
                                runCatching { SystemImport.run(context, BullesApp.repo(context)) }.getOrNull()
                            }
                            importing = false
                            val text = when (count) {
                                null -> "Import impossible : autorisez l'accès aux SMS."
                                0 -> "Aucun nouveau message à importer."
                                else -> "$count messages importés et chiffrés."
                            }
                            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp)
            ) {
                Text(
                    if (importing) "Import en cours…" else "Importer les SMS et MMS déjà sur le téléphone",
                    color = colors.accent,
                    fontSize = 17.sp,
                )
            }
        }

        val repo = remember { BullesApp.repo(context) }
        val cards = remember { app.bulles.sms.sms.Sim.cards(context) }
        var sim by remember { mutableStateOf(settings.simSubscriptionId) }
        if (cards.size > 1) {
            Section("SIM pour l'envoi") {
                val options = listOf(-1 to "Automatique (choix d'Android)") + cards.map { it.subscriptionId to it.label }
                options.forEachIndexed { i, (id, label) ->
                    if (i > 0) Divider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                settings.simSubscriptionId = id
                                sim = id
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, color = colors.text, fontSize = 17.sp, modifier = Modifier.weight(1f))
                        if (sim == id) Text("✓", color = colors.accent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        BackupSection(repo)

        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val alarms = remember { context.getSystemService(android.app.AlarmManager::class.java) }
            if (!alarms.canScheduleExactAlarms()) {
                Section("Envois programmés") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                            .setData(android.net.Uri.parse("package:" + context.packageName))
                                    )
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp)
                    ) {
                        Text("Autoriser l'envoi à la minute près", color = colors.accent, fontSize = 17.sp)
                    }
                }
            }
        }

        val version by repo.changes.collectAsState()
        val blocked by produceState(initialValue = emptyList<Pair<String, String>>(), version) {
            value = withContext(Dispatchers.IO) { repo.blockedNumbers() }
        }
        Section("Numéros bloqués") {
            if (blocked.isEmpty()) {
                Text(
                    "Aucun. Pour bloquer, appuyez longuement sur une conversation.",
                    color = colors.secondaryText,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                )
            }
            blocked.forEachIndexed { i, (key, number) ->
                if (i > 0) Divider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        app.bulles.sms.data.Contacts.name(context, number) ?: number,
                        color = colors.text,
                        fontSize = 17.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Débloquer",
                        color = colors.accent,
                        fontSize = 17.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { scope.launch(Dispatchers.IO) { repo.unblock(key) } }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                    )
                }
            }
        }

        Text(
            "Confidentialité",
            color = colors.secondaryText,
            fontSize = 13.sp,
            modifier = Modifier.padding(start = 32.dp, top = 8.dp, bottom = 6.dp),
        )
        Text(
            "• Aucune permission Internet : Bulles ne peut rien envoyer en ligne.\n" +
                "• Aucun service Google, aucune statistique, aucun rapport de plantage.\n" +
                "• Messages stockés dans une base chiffrée (SQLCipher, AES-256) dont la clé est protégée par le Keystore matériel du téléphone.\n" +
                "• Exclu des sauvegardes Google Drive et des transferts d'appareil.\n" +
                "• Les MMS passent par le service MMS intégré à Android, qui utilise les données mobiles à la place de Bulles.\n" +
                "• Les SMS restent non chiffrés pendant leur transport sur le réseau de l'opérateur : c'est une limite du SMS lui-même.",
            color = colors.secondaryText,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 32.dp),
        )
        Spacer(Modifier.height(32.dp))
    }
    if (editQuickReplies) QuickRepliesDialog(settings) { editQuickReplies = false }
}

/** Liste des réponses rapides (bouton ⚡ à côté du champ de saisie) : ajout, suppression, ordre. */
@Composable
private fun QuickRepliesDialog(settings: Settings, onDismiss: () -> Unit) {
    val colors = Bulles.colors
    var list by remember { mutableStateOf(settings.quickReplies) }
    var text by remember { mutableStateOf("") }
    fun save(new: List<String>) {
        list = new
        settings.quickReplies = new
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Réponses rapides") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                list.forEachIndexed { i, reply ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(reply, color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        if (i > 0) {
                            Text(
                                "↑",
                                color = colors.accent,
                                fontSize = 18.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { save(list.toMutableList().apply { add(i - 1, removeAt(i)) }) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                        Text(
                            "✕",
                            color = colors.danger,
                            fontSize = 16.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { save(list.filterIndexed { j, _ -> j != i }) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    placeholder = { Text("Nouvelle réponse") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Row {
                    androidx.compose.material3.TextButton(
                        enabled = text.isNotBlank(),
                        onClick = {
                            save(list + text.trim())
                            text = ""
                        },
                    ) { Text("Ajouter") }
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = { save(Settings.DEFAULT_QUICK_REPLIES) }) { Text("Par défaut") }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val colors = Bulles.colors
    Text(
        title.uppercase(),
        color = colors.secondaryText,
        fontSize = 13.sp,
        modifier = Modifier.padding(start = 32.dp, top = 12.dp, bottom = 6.dp),
    )
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.card)
    ) { content() }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = Bulles.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = colors.text, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = colors.success,
                checkedThumbColor = Color.White,
                checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = colors.field,
                uncheckedThumbColor = Color.White,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** Choix segmenté (Auto / Clair / Sombre…). */
@Composable
private fun ChoiceRow(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = Bulles.colors
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, color = colors.text, fontSize = 17.sp)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(colors.field)
                .padding(2.dp)
        ) {
            options.forEachIndexed { i, option ->
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (i == selected) colors.card else Color.Transparent)
                        .clickable { onSelect(i) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(option, color = colors.text, fontSize = 14.sp, fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                }
            }
        }
    }
}

/** État des notifications, essai et accès aux réglages d'Android. */
@Composable
private fun NotificationsSection() {
    val context = LocalContext.current
    val colors = Bulles.colors
    val health = rememberNotificationHealth()
    var last by remember { mutableStateOf(app.bulles.sms.sms.Notifications.lastEvent(context)) }
    Section("Notifications") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                if (health.problem == null) "Activées" else "Désactivées",
                color = if (health.problem == null) colors.success else colors.danger,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            health.problem?.let { Text(it, color = colors.secondaryText, fontSize = 14.sp) }
        }
        if (health.problem != null) {
            Divider()
            LinkRow("Activer les notifications", health.fix)
        }
        Divider()
        LinkRow("Envoyer une notification d'essai") {
            val ok = app.bulles.sms.sms.Notifications.showTest(context)
            last = app.bulles.sms.sms.Notifications.lastEvent(context)
            if (!ok) Toast.makeText(context, "Impossible : activez d'abord les notifications.", Toast.LENGTH_LONG).show()
        }
        Divider()
        LinkRow("Réglages de notification d'Android") { app.bulles.sms.sms.Notifications.openSystemSettings(context) }
        last?.let {
            Divider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Dernier événement", color = colors.secondaryText, fontSize = 13.sp)
                Text(it, color = colors.text, fontSize = 14.sp)
            }
        }
    }
}

/** Bulles sur PC : liaison Wi-Fi locale, association par code et liste des PC associés. */
@Composable
private fun PcLinkSection() {
    val context = LocalContext.current
    val colors = Bulles.colors
    var enabled by remember { mutableStateOf(app.bulles.sms.pc.PcPairing.isEnabled(context)) }
    val status by app.bulles.sms.pc.PcLinkService.status.collectAsState()
    val connected by app.bulles.sms.pc.PcPairing.connected.collectAsState()
    val window by app.bulles.sms.pc.PcPairing.window.collectAsState()
    val request by app.bulles.sms.pc.PcPairing.request.collectAsState()
    val justPaired by app.bulles.sms.pc.PcPairing.justPaired.collectAsState()
    var pcs by remember { mutableStateOf<List<app.bulles.sms.pc.PcPairing.Pc>>(emptyList()) }
    val scope = rememberCoroutineScope()

    fun reload() {
        scope.launch { pcs = withContext(Dispatchers.IO) { app.bulles.sms.pc.PcPairing.all(context) } }
    }
    androidx.compose.runtime.LaunchedEffect(justPaired) {
        reload()
        if (justPaired != null) {
            Toast.makeText(context, "PC associé : $justPaired", Toast.LENGTH_LONG).show()
            app.bulles.sms.pc.PcPairing.justPaired.value = null
        }
    }

    Section("Bulles sur PC") {
        SwitchRow("Envoyer et recevoir depuis mon PC (Wi-Fi)", enabled) { on ->
            app.bulles.sms.pc.PcPairing.setEnabled(context, on)
            enabled = on
            if (on) app.bulles.sms.pc.PcLinkService.start(context) else app.bulles.sms.pc.PcLinkService.stop(context)
        }
        if (enabled) {
            Divider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(status, color = if (connected.isNotEmpty()) colors.success else colors.secondaryText, fontSize = 15.sp)
                val ips = remember(status) { app.bulles.sms.pc.PcLinkService.localAddresses() }
                Text(
                    if (ips.isEmpty()) "Pas connecté à un Wi-Fi" else "Adresse sur le Wi-Fi : " + ips.joinToString(", "),
                    color = colors.secondaryText,
                    fontSize = 13.sp,
                )
            }
            Divider()
            LinkRow("Associer un PC") { app.bulles.sms.pc.PcPairing.openWindow() }
            pcs.forEach { pc ->
                Divider()
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(pc.name, color = colors.text, fontSize = 17.sp)
                        Text(
                            if (pc.name in connected) "Connecté" else "Associé",
                            color = if (pc.name in connected) colors.success else colors.secondaryText,
                            fontSize = 13.sp,
                        )
                    }
                    androidx.compose.material3.TextButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { app.bulles.sms.pc.PcPairing.remove(context, pc.id) }
                            reload()
                        }
                    }) { Text("Retirer", color = colors.danger) }
                }
            }
            Divider()
            LinkRow("Rester joignable écran éteint (batterie)") {
                runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }
        Divider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(
                "Installez « Bulles pour Windows » (page de téléchargement de Bulles). Le PC et le téléphone " +
                    "doivent être sur le même Wi-Fi. Tout est chiffré et reste sur votre réseau local : " +
                    "le téléphone refuse les connexions venant d'Internet. Les conversations masquées restent sur le téléphone.",
                color = colors.secondaryText,
                fontSize = 13.sp,
            )
        }
    }

    val pending = request
    if (pending != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            title = { Text("Associer « ${pending.pcName} » ?") },
            text = {
                Column {
                    Text(
                        pending.code.chunked(3).joinToString(" "),
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.text,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Text(
                        "Vérifiez que le PC affiche exactement ce code. S'il est différent, refusez.",
                        color = colors.secondaryText,
                        fontSize = 14.sp,
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { app.bulles.sms.pc.PcPairing.answer(true) }) { Text("Associer") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { app.bulles.sms.pc.PcPairing.answer(false) }) { Text("Refuser", color = colors.danger) }
            },
        )
    } else if (window != null) {
        // Fenêtre d'association ouverte : on attend la demande du PC.
        var remaining by remember(window) { mutableStateOf(0L) }
        androidx.compose.runtime.LaunchedEffect(window) {
            while (true) {
                remaining = ((window ?: 0L) - System.currentTimeMillis()) / 1000
                if (remaining <= 0) {
                    app.bulles.sms.pc.PcPairing.closeWindow()
                    break
                }
                kotlinx.coroutines.delay(1000)
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { app.bulles.sms.pc.PcPairing.closeWindow() },
            title = { Text("Associer un PC") },
            text = {
                Text(
                    "Sur le PC, ouvrez Bulles, choisissez ce téléphone et cliquez sur « Associer ». " +
                        "Un code apparaîtra ici et sur le PC. (" + "%d:%02d".format(remaining / 60, remaining % 60) + ")",
                    color = colors.secondaryText,
                    fontSize = 15.sp,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { app.bulles.sms.pc.PcPairing.closeWindow() }) { Text("Annuler") }
            },
        )
    }
}

@Composable
private fun LinkRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp)
    ) {
        Text(label, color = Bulles.colors.accent, fontSize = 17.sp)
    }
}

@Composable
private fun Divider() {
    Box(Modifier.padding(start = 16.dp)) { Hairline() }
}

/** Export et import d'une sauvegarde chiffrée par mot de passe. */
@Composable
private fun BackupSection(repo: app.bulles.sms.data.MessageRepository) {
    val context = LocalContext.current
    val colors = Bulles.colors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    // Étape en cours : export ou import, avec le fichier choisi.
    var pending by remember { mutableStateOf<Pair<Boolean, android.net.Uri>?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) pending = true to uri
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pending = false to uri
    }

    Section("Sauvegarde") {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = busy == null) {
                    exportLauncher.launch("bulles-" + java.time.LocalDate.now() + ".bulles")
                }
                .padding(horizontal = 16.dp, vertical = 13.dp)
        ) {
            Text(busy ?: "Exporter une sauvegarde chiffrée", color = colors.accent, fontSize = 17.sp)
        }
        Divider()
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = busy == null) { importLauncher.launch(arrayOf("*/*")) }
                .padding(horizontal = 16.dp, vertical = 13.dp)
        ) {
            Text("Restaurer une sauvegarde", color = colors.accent, fontSize = 17.sp)
        }
    }

    pending?.let { (export, uri) ->
        var password by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        val valid = password.length >= 6 && (!export || password == confirm)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(if (export) "Mot de passe de la sauvegarde" else "Mot de passe") },
            text = {
                Column {
                    Text(
                        if (export) "Il sera demandé pour restaurer. Sans lui, personne (pas même vous) ne pourra lire la sauvegarde."
                        else "Entrez le mot de passe choisi lors de l'export.",
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Mot de passe (6 caractères min.)") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    )
                    if (export) {
                        androidx.compose.material3.OutlinedTextField(
                            value = confirm,
                            onValueChange = { confirm = it },
                            label = { Text("Confirmer") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(enabled = valid, onClick = {
                    val chars = password.toCharArray()
                    pending = null
                    busy = if (export) "Export en cours…" else "Restauration en cours…"
                    scope.launch {
                        val message = withContext(Dispatchers.IO) {
                            try {
                                if (export) {
                                    val n = app.bulles.sms.data.Backup.export(context, uri, chars, repo)
                                    "$n messages sauvegardés et chiffrés."
                                } else {
                                    val n = app.bulles.sms.data.Backup.import(context, uri, chars, repo)
                                    if (n == 0) "Aucun nouveau message : tout était déjà là." else "$n messages restaurés."
                                }
                            } catch (e: app.bulles.sms.data.Backup.WrongPassword) {
                                "Mot de passe incorrect."
                            } catch (e: Throwable) {
                                "Échec : " + (e.message ?: e.javaClass.simpleName)
                            } finally {
                                chars.fill(' ')
                            }
                        }
                        busy = null
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }) { Text(if (export) "Exporter" else "Restaurer") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pending = null }) { Text("Annuler") }
            },
        )
    }
}
