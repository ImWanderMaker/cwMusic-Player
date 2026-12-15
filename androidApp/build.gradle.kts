import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing (spec 9.14): credentials come from the environment
// (CI secrets) or a local, git-ignored keystore.properties in the
// repo root. Nothing is hard-coded, and without credentials the
// release build is left UNSIGNED on purpose (assembleRelease then
// produces app-release-unsigned.apk) instead of silently falling
// back to the debug key, which must never ship.
//
// keystore.properties format:
//   storeFile=/absolute/path/to/release.jks
//   storePassword=...
//   keyAlias=...
//   keyPassword=...
// Environment equivalents: CWMUSIC_KEYSTORE_PATH,
// CWMUSIC_KEYSTORE_PASSWORD, CWMUSIC_KEY_ALIAS, CWMUSIC_KEY_PASSWORD.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}
fun signingValue(property: String, env: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(property)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("storeFile", "CWMUSIC_KEYSTORE_PATH")
val releaseStorePassword =
    signingValue("storePassword", "CWMUSIC_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "CWMUSIC_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "CWMUSIC_KEY_PASSWORD")
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "kr.ai.cw.music"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.ai.cw.music"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Korean (default) + English only (spec section 1); other
        // locales fall back to Korean.
        resConfigs("ko", "en")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // Code + resource shrinking for release (spec 9.14).
            // Library consumer rules (Media3, Coil, Compose, Ktor)
            // are applied automatically; app rules live in
            // proguard-rules.pro. The first signed release build
            // still needs a manual smoke test (login, playback,
            // downloads) before distribution.
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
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
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)
    testImplementation(libs.junit)
}
