package app.bulles.sms

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.bulles.sms.data.Contacts
import app.bulles.sms.data.Settings
import app.bulles.sms.data.SystemImport
import app.bulles.sms.security.AppLock
import app.bulles.sms.sms.Notifications
import app.bulles.sms.sms.Recipients
import app.bulles.sms.sms.Outbox
import app.bulles.sms.sms.Sounds
import app.bulles.sms.ui.BullesTheme
import app.bulles.sms.ui.ConversationListScreen
import app.bulles.sms.ui.ConversationScreen
import app.bulles.sms.ui.LockScreen
import app.bulles.sms.ui.NewMessageScreen
import app.bulles.sms.ui.OnboardingScreen
import app.bulles.sms.ui.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class Conversation(val address: String, val draft: String = "") : Screen
    data class NewMessage(val draft: String = "") : Screen
    data object Settings : Screen
}

class MainActivity : FragmentActivity() {

    private val stack: SnapshotStateList<Screen> = mutableStateListOf(Screen.Home)
    private var resumeTick by mutableIntStateOf(0)

    /** Vrai si la demande de rôle SMS n'a rien donné : on propose les réglages Android. */
    private var roleFailed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyScreenshotPolicy()
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            BullesTheme {
                // Lu à chaque retour dans l'app : l'utilisateur a pu changer d'app SMS par défaut.
                val isDefault = remember(resumeTick) { isDefaultSmsApp() }
                var crash by remember { mutableStateOf(CrashLog.read(this@MainActivity)) }
                crash?.let { text ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = {},
                        title = { androidx.compose.material3.Text("Bulles s'est fermée") },
                        text = {
                            androidx.compose.material3.Text(
                                "Faites une capture de ce message pour le support :\n\n" + text.lines().take(14).joinToString("\n"),
                                fontSize = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp),
                            )
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                CrashLog.clear(this@MainActivity)
                                crash = null
                            }) { androidx.compose.material3.Text("OK") }
                        },
                    )
                }
                when {
                    !AppLock.unlocked -> {
                        LaunchedEffect(Unit) { AppLock.unlock(this@MainActivity) }
                        LockScreen(onUnlock = { AppLock.unlock(this@MainActivity) })
                    }
                    !isDefault -> DefaultAppGate()
                    else -> Navigation()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
        requestPermissionsIfNeeded()
        importOnce()
    }

    /** Au premier lancement (ou après la mise à jour MMS), on recopie tous les messages du téléphone. */
    private fun importOnce() {
        val settings = Settings(this)
        if (settings.importDone && !settings.reactionsConverted) {
            settings.reactionsConverted = true
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { BullesApp.repo(applicationContext).convertReactionTexts() }
            }
        }
        if (settings.importDone && !settings.simBackfillDone &&
            checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        ) {
            settings.simBackfillDone = true
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching { SystemImport.backfillSims(applicationContext, BullesApp.repo(applicationContext)) }
            }
        }
        if (settings.importDone || !isDefaultSmsApp()) return
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return
        settings.importDone = true
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = runCatching { SystemImport.run(applicationContext, BullesApp.repo(applicationContext)) }.isSuccess
            if (!ok) settings.importDone = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    fun applyScreenshotPolicy() {
        if (Settings(this).blockScreenshots) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun isDefaultSmsApp(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val held = runCatching { getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS) }.getOrDefault(false)
            if (held) return true
        }
        return Telephony.Sms.getDefaultSmsPackage(this) == packageName
    }

    private var lastRoleResult: Int? = null

    /** Ce qu'Android répond, affiché sur l'écran d'accueil pour comprendre un blocage. */
    private fun diagnostics(): String = buildString {
        append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") · ")
        append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            append("Rôle SMS disponible : ").append(if (runCatching { roles.isRoleAvailable(RoleManager.ROLE_SMS) }.getOrDefault(false)) "oui" else "non")
            append(" · attribué à Bulles : ").append(if (runCatching { roles.isRoleHeld(RoleManager.ROLE_SMS) }.getOrDefault(false)) "oui" else "non")
            append('\n')
        }
        append("App SMS actuelle : ").append(Telephony.Sms.getDefaultSmsPackage(this@MainActivity) ?: "aucune")
        lastRoleResult?.let { append("\nRéponse à la demande : ").append(if (it == RESULT_OK) "acceptée" else "refusée ou annulée ($it)") }
        CrashLog.read(this@MainActivity)?.let { append("\n\nDernière erreur :\n").append(it.lines().take(12).joinToString("\n")) }
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(Notifications.EXTRA_ADDRESS)?.let { address ->
            open(Screen.Conversation(address))
            return
        }
        when (intent.action) {
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> {
                val address = Recipients.fromUri(intent.data) ?: return
                val body = intent.getStringExtra("sms_body") ?: Recipients.bodyFromUri(intent.data).orEmpty()
                open(Screen.Conversation(address, body))
            }
            Intent.ACTION_SEND -> {
                open(Screen.NewMessage(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()))
            }
        }
    }

    private fun open(screen: Screen) {
        stack.clear()
        stack += Screen.Home
        if (screen != Screen.Home) stack += screen
    }

    private fun push(screen: Screen) {
        stack += screen
    }

    private fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex) else finish()
    }

    @Composable
    private fun Navigation() {
        BackHandler(enabled = stack.size > 1) { pop() }
        when (val screen = stack.last()) {
            Screen.Home -> ConversationListScreen(
                onOpen = { push(Screen.Conversation(it)) },
                onCompose = { push(Screen.NewMessage()) },
                onSettings = { push(Screen.Settings) },
            )
            is Screen.Conversation -> ConversationScreen(
                address = screen.address,
                initialDraft = screen.draft,
                onBack = ::pop,
            )
            is Screen.NewMessage -> NewMessageScreen(
                initialDraft = screen.draft,
                onCancel = ::pop,
                onSend = { address, body, images ->
                    Sounds.playSend(this)
                    lifecycleScope.launch(Dispatchers.IO) {
                        Outbox.send(applicationContext, address, body, Outbox.prepareImages(applicationContext, images))
                    }
                    stack[stack.lastIndex] = Screen.Conversation(address)
                },
            )
            Screen.Settings -> SettingsScreen(
                onBack = ::pop,
                onScreenshotSettingChanged = ::applyScreenshotPolicy,
            )
        }
    }

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Contacts.clearCache()
        importOnce()
    }

    private val roleRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        lastRoleResult = result.resultCode
        resumeTick++
        if (!isDefaultSmsApp()) roleFailed = true
        requestPermissionsIfNeeded()
    }

    private var permissionsAsked = false

    /** Une fois Bulles app SMS par défaut (bouton ou réglages Android), on demande les accès restants. */
    private fun requestPermissionsIfNeeded() {
        if (permissionsAsked || !isDefaultSmsApp()) return
        run {
            val wanted = buildList {
                add(Manifest.permission.READ_SMS)
                add(Manifest.permission.SEND_SMS)
                add(Manifest.permission.RECEIVE_SMS)
                add(Manifest.permission.RECEIVE_MMS)
                add(Manifest.permission.READ_CONTACTS)
                add(Manifest.permission.READ_PHONE_STATE)
                add(Manifest.permission.READ_PHONE_NUMBERS)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) {
                permissionsAsked = true
                permissionRequest.launch(missing.toTypedArray())
            }
        }
    }

    @Composable
    private fun DefaultAppGate() {
        val info = remember(resumeTick, roleFailed) { diagnostics() }
        OnboardingScreen(
            showSettingsHelp = roleFailed,
            diagnostics = info,
            onMakeDefault = {
                val request = if (Build.VERSION.SDK_INT >= 29) {
                    val roles = getSystemService(RoleManager::class.java)
                    if (roles.isRoleAvailable(RoleManager.ROLE_SMS)) roles.createRequestRoleIntent(RoleManager.ROLE_SMS) else null
                } else {
                    @Suppress("DEPRECATION")
                    Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                        .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
                }
                try {
                    if (request != null) roleRequest.launch(request) else roleFailed = true
                } catch (e: Exception) {
                    roleFailed = true
                }
            },
            onOpenSettings = ::openDefaultAppsSettings,
        )
    }

    /** Fiche de l'app dans les réglages (pour « Autoriser les paramètres restreints »). */
    private fun openDefaultAppsSettings() {
        val intents = listOf(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(android.provider.Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (e: Exception) {
                // On essaie l'écran suivant.
            }
        }
    }
}
