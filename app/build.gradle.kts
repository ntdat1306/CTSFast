import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Optional release keystore: create keystore.properties in the project root with
// storeFile, storePassword, keyAlias, keyPassword. Without it, release is signed with
// the debug key so `assembleRelease` still produces an installable APK.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.ctsfast"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ctsfast"
        minSdk = 28
        targetSdk = 35
        versionCode = 27
        versionName = "1.26"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // The bundled Chinese text recognition brings native code of about 11 MB per CPU type:
            // the release ships the one of today's phones (debug keeps them all, for x86 emulators).
            ndk { abiFilters += "arm64-v8a" }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.hiddenapibypass)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.profileinstaller)
    // Screen translation: on-device text recognition. Latin through Google Play services (it
    // downloads the model, the APK only holds a thin client); Chinese bundled in the APK, so it
    // works from the first minute, offline, whatever Play services does (on the test emulator its
    // download of the Chinese model kept failing). English and Chinese are what it is for.
    implementation(libs.mlkit.text)
    implementation(libs.mlkit.text.chinese)

    testImplementation(libs.junit)
    // android.jar only has stubs of org.json: the real one for JVM unit tests.
    testImplementation(libs.orgjson)
}
