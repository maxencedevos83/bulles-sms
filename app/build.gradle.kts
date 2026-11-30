import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.bulles.sms"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.bulles.sms"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // Clé de signature permanente, rangée dans le dépôt privé : chaque version s'installe
    // par-dessus la précédente sans perdre les messages.
    val signingProps = Properties().apply {
        rootProject.file("signing/signing.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
    }
    signingConfigs {
        if (signingProps.getProperty("storePassword") != null) {
            create("bulles") {
                storeFile = rootProject.file("signing/bulles.jks")
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = "bulles"
                keyPassword = signingProps.getProperty("storePassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("bulles") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    // Pas de bloc "dependencies info" chiffré par Google dans l'APK (exigence F-Droid).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    // Uniquement des bibliothèques open source : aucune dépendance Google Play Services,
    // Firebase, analytics ou crash reporting.
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Installe les profils de compilation fournis par Compose : démarrage plus rapide hors Play Store.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // Base de données chiffrée (AES-256) — https://www.zetetic.net/sqlcipher/
    implementation("net.zetetic:sqlcipher-android:4.6.1@aar")
    implementation("androidx.sqlite:sqlite:2.4.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
}
