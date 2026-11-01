package app.bulles.sms.ui

import android.widget.Toast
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
fun SettingsScreen(onBack: () -> Unit, onScreenshotSettingChanged: () -> Unit) {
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
            SwitchRow("Bloquer les captures d'écran", blockScreenshots) {
                settings.blockScreenshots = it
                blockScreenshots = it
                onScreenshotSettingChanged()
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

@Composable
private fun Divider() {
    Box(Modifier.padding(start = 16.dp)) { Hairline() }
}
