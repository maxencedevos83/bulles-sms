package app.bulles.sms.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.bulles.sms.sms.Notifications

/** État des notifications, relu à chaque retour dans l'app (après un passage dans les réglages). */
class NotificationHealth(val problem: String?, val fix: () -> Unit)

@Composable
fun rememberNotificationHealth(): NotificationHealth {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Refus définitif : Android n'affiche plus la demande, on ouvre directement ses réglages.
        if (!granted) Notifications.openSystemSettings(context)
        tick++
    }
    val problem = remember(tick) { Notifications.problem(context) }
    return NotificationHealth(problem) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifications.hasPermission(context)) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Notifications.openSystemSettings(context)
        }
    }
}

/** Bandeau en haut de la liste quand Android empêche les notifications de Bulles. */
@Composable
fun NotificationWarning(modifier: Modifier = Modifier) {
    val health = rememberNotificationHealth()
    val problem = health.problem ?: return
    val colors = Bulles.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.card)
            .clickable(onClick = health.fix)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text("Notifications désactivées", color = colors.danger, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text("$problem Vous ne serez pas prévenu des nouveaux messages.", color = colors.text, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        Text("Activer les notifications", color = colors.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}
