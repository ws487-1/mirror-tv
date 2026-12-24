import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing. The keystore is never committed. Point MIRROR_SIGNING_DIR at the folder holding
// mirror-release.jks and keystore.properties (default: the project's private files folder).
val signingDir = file(System.getenv("MIRROR_SIGNING_DIR") ?: "/mnt/project-files/signing")
val signingProps = Properties().apply {
    val f = File(signingDir, "keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Every build must have a higher versionCode: ./gradlew assembleRelease -PversionCode=N -PversionName=X
val vCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1
val vName = (project.findProperty("versionName") as String?) ?: "0.1.0"

// Two editions of the same code, always released together (scripts/release.sh). Default: Will's Mirror. -Pedition=public:
// "Mirror Public" for friends and general testing: its own app id (installs beside Mirror, own data), its own update
// channel, no preset name in the greeting, and starts empty. Edition differences belong here, as BuildConfig values, nowhere else.
val publicEdition = when (val e = (project.findProperty("edition") as String?) ?: "main") {
    "main" -> false
    "public" -> true
    else -> error("Unknown edition '$e' (main or public)")
}

// A one-off copy that already follows a remote addon list (RemoteAddons): its address comes from the environment at build
// time, never from a file here, as the repo and its releases are public. Empty in every published build.
val remoteList = System.getenv("MIRROR_REMOTE_LIST").orEmpty().trim()
require(remoteList.none { it == '"' || it == '\\' || it == '$' || it.isWhitespace() }) { "MIRROR_REMOTE_LIST is not a web address" }

android {
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // each test class in its own process (some swap in a fake image loader), three at a time
        unitTests.all { it.maxParallelForks = 3; it.forkEvery = 1 }
    }
    namespace = "im.wills.mirror"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "im.wills.mirror"
        // Android 7.0 and up (Will, round 20): the same boxes Nuvio, WuPlay and Stremio run on. One APK: features newer
        // Android adds (live blur on 12+) are used when the box has them, with a fallback below.
        minSdk = 24
        targetSdk = 35
        versionCode = vCode
        versionName = vName
        if (publicEdition) applicationIdSuffix = ".pub"
        manifestPlaceholders["appLabel"] = if (publicEdition) "Mirror Public" else "Mirror"
        manifestPlaceholders["appBanner"] = if (publicEdition) "@drawable/banner_public" else "@drawable/banner"
        buildConfigField("String", "DEFAULT_NAME", if (publicEdition) "\"\"" else "\"Will\"")
        // folder on the main branch holding this edition's version.json and APKs
        buildConfigField("String", "UPDATES_DIR", if (publicEdition) "\"updates/public\"" else "\"updates\"")
        buildConfigField("String", "REMOTE_LIST", "\"$remoteList\"")
        buildConfigField("boolean", "SAMPLE_WATCH", "${!publicEdition}")
        // Will (2026-12-24): the Sides switched Home is for his own build only
        buildConfigField("boolean", "SIDES_SWITCHED", "${!publicEdition}")
        // TV boxes are ARM; leaving out x86 keeps libVLC's native code (and the update download) about half the size
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("release") {
            if (signingProps.isNotEmpty()) {
                storeFile = File(signingDir, signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // compress libVLC's native code inside the APK: the download and the repo copy stay ~40 MB instead of ~100 MB
    packaging { jniLibs { useLegacyPackaging = true } }

    // Guard for Android 7+ (Will, round 20): a call to something newer than minSdk without a version check stops
    // every release build (lintVital runs inside assembleRelease), so no screen can quietly break on older boxes.
    lint {
        fatal += listOf("NewApi", "WrongConstant")
        checkReleaseBuilds = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time (clock, air dates) on Android 7.x
        isCoreLibraryDesugaringEnabled = true
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    // playback of addon streams
    implementation("androidx.media3:media3-exoplayer:1.12.0-rc01")
    implementation("androidx.media3:media3-exoplayer-hls:1.12.0-rc01")
    implementation("androidx.media3:media3-exoplayer-dash:1.12.0-rc01")
    // QR code for adding addons from a phone
    implementation("com.google.zxing:core:3.5.4")
    // fallback player for formats ExoPlayer or the box can't decode (DTS, TrueHD, some MKV and AVI files)
    implementation("org.videolan.android:libvlc-all:3.7.8")

    // JVM tests (Robolectric): the artwork-speed check renders the real image layers and reads their pixels
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

}
