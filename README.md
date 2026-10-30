# Bulles

Application SMS pour Android, à l'interface inspirée de la messagerie de l'iPhone
(bulles bleues et grises, liste de conversations épurée), pensée d'abord pour la vie privée.
Le code et les visuels sont originaux.

## Ce qui protège vos données

| Mesure | Détail |
|---|---|
| Aucune permission Internet | L'app ne peut physiquement rien envoyer en ligne (permission retirée du manifeste, même si une bibliothèque la demandait). |
| Zéro Google | Pas de Google Play Services, Firebase, Analytics ni Crashlytics. Uniquement des bibliothèques open source (AndroidX, SQLCipher). Fonctionne sur les ROM dé-googlisées (GrapheneOS, LineageOS, /e/OS…). |
| Base chiffrée | Les messages sont stockés dans une base SQLCipher (AES-256). La clé est aléatoire, et elle-même chiffrée par une clé du Keystore matériel du téléphone (StrongBox si disponible). |
| Hors du stockage SMS système | Les SMS reçus sont écrits uniquement dans la base chiffrée de Bulles, pas dans le stockage SMS d'Android que d'autres apps ou la sauvegarde Google peuvent lire. |
| Pas de sauvegarde cloud | Exclu des sauvegardes Google Drive et des transferts d'appareil. |
| Verrouillage | Empreinte, visage ou code de l'appareil, reverrouillage après 30 s en arrière-plan. |
| Notifications discrètes | Contenu masqué par défaut, et masqué sur l'écran verrouillé. |
| Captures d'écran bloquées | Par défaut, l'app n'apparaît pas dans les captures ni dans l'aperçu des apps récentes. |

### Limites, en toute honnêteté

- **Un SMS n'est pas chiffré pendant son transport** : l'opérateur peut le lire, c'est le
  protocole SMS lui-même. Bulles protège les messages *sur le téléphone*. Pour un chiffrement
  de bout en bout, il faudrait que les deux personnes utilisent une app comme Signal, ou une
  future option de Bulles qui chiffrerait le texte entre deux utilisateurs de Bulles.
- **Le clavier** peut mémoriser ce que vous tapez (Gboard notamment). Un clavier libre comme
  FlorisBoard ou HeliBoard évite ça.
- **Les MMS** nécessitent les données mobiles activées. Bulles n'y accède pas lui-même : c'est le
  service MMS intégré à Android qui télécharge et envoie, Bulles garde donc zéro permission Internet.
  Les photos sont prises en charge ; vidéos, audios et cartes de contact ne le sont pas encore.
- Si vous revenez à une autre app SMS, les messages reçus pendant l'utilisation de Bulles
  restent dans Bulles (ils ne sont pas dans le stockage système).

## Fonctionnalités

- App SMS par défaut : réception, envoi (SMS longs découpés automatiquement), accusés « Envoyé » / « Distribué », renvoi en cas d'échec
- Liste des conversations avec recherche, pastille de non-lu, suppression par appui long
- Conversation avec bulles groupées, séparateurs horodatés, copie / suppression d'un message
- Nouveau message avec suggestions de contacts
- Réponse rapide par SMS depuis un appel entrant, ouverture des liens `sms:`
- MMS : envoi et réception de photos (jusqu'à 5 par message, compressées automatiquement), conversations de groupe
- Import automatique de tous les SMS et MMS déjà présents sur le téléphone (vers la base chiffrée), relançable dans les réglages
- Mode clair et sombre

## Compiler

Prérequis : JDK 17 et le SDK Android (API 35).

```bash
./gradlew assembleDebug
# APK : app/build/outputs/apk/debug/app-debug.apk
```

Le workflow GitHub Actions (`.github/workflows/build.yml`) compile l'APK à chaque push et
le publie dans l'onglet « Actions » du dépôt.

Stack : Kotlin, Jetpack Compose, SQLCipher, AndroidX Biometric. minSdk 26 (Android 8).
