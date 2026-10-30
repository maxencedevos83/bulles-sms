package app.bulles.sms.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun OnboardingScreen(
    showSettingsHelp: Boolean,
    diagnostics: String,
    onMakeDefault: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = Bulles.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(40.dp))
        Text("Bienvenue dans Bulles", color = colors.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Text(
            "Vos SMS, chiffrés sur votre téléphone. Pas d'Internet, pas de Google, pas de pistage.",
            color = colors.secondaryText,
            fontSize = 17.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(40.dp))
        Button(
            onClick = onMakeDefault,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text("Utiliser Bulles pour les SMS", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        if (showSettingsHelp) {
            Spacer(Modifier.height(20.dp))
            Text(
                "Android n'a pas affiché le choix ? Depuis Android 15, une app installée depuis un fichier APK doit d'abord être autorisée : dans la fiche de Bulles, touchez ⋮ en haut à droite puis « Autoriser les paramètres restreints », et réessayez.",
                color = colors.text,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.field, contentColor = colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text("Ouvrir la fiche de Bulles", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Android demande qu'une seule app gère les SMS. Vous pourrez revenir à l'ancienne à tout moment dans les réglages du téléphone.",
            color = colors.secondaryText,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Text(
            "Diagnostic\n$diagnostics",
            color = colors.secondaryText,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            textAlign = TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val colors = Bulles.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("Bulles est verrouillé", color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onUnlock,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
        ) { Text("Déverrouiller", fontSize = 17.sp) }
    }
}
