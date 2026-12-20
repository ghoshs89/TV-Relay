import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val versionSeries = System.getenv("RELAY_VERSION_SERIES")?.takeIf { it.isNotBlank() } ?: "2.0"
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.coerceAtLeast(1) ?: 1

// Signing: CI provides the key through repository secrets (see README). A local
// signing.properties also works. With neither, release falls back to the debug key.
val signing = Properties().apply {
    val f = file("signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
    System.getenv("RELAY_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }?.let { setProperty("storeFile", it) }
    System.getenv("RELAY_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }?.let {
        setProperty("storePassword", it)
        setProperty("keyPassword", it)
    }
}
val hasReleaseKey = signing.getProperty("storeFile")?.let { file(it).exists() } == true &&
    !signing.getProperty("storePassword").isNullOrBlank()

android {
    namespace = "dev.relay.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.relay.tv"
        minSdk = 24
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = runNumber
        versionName = "$versionSeries.$runNumber"

        // In-app updates read the public repository's releases, which needs no token. A build made for a
        // private copy of the repository can set RELAY_UPDATE_TOKEN (read-only, Contents) to read it.
        val updateToken = (System.getenv("RELAY_UPDATE_TOKEN") ?: "").trim()
        val updateRepo = (System.getenv("RELAY_UPDATE_REPO") ?: "").trim().ifEmpty { "ghoshs89/TV-Relay" }
        val telemetryUrl = (System.getenv("RELAY_TELEMETRY_URL") ?: "").trim().trimEnd('/')
        buildConfigField("String", "UPDATE_TOKEN", "\"$updateToken\"")
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        buildConfigField("String", "TELEMETRY_URL", "\"$telemetryUrl\"")
        // True only in the benchmark build used by CI to drive the app on an emulator.
        buildConfigField("boolean", "BENCH", "false")
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias", "relay")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Shrinks library code (Compose, Media3, OkHttp) for a smaller, faster app. Relay's own
            // classes are kept whole and nothing is renamed: see proguard-rules.pro. CI starts the
            // shrunk APK on an emulator before publishing to catch anything removed by mistake.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")

        }
        // Used only by the benchmark job in CI: the release build (shrunk, optimised) signed with the
        // debug key, plus the code under src/benchmark that signs in to a made-up provider on the
        // emulator. It is never published, and CI checks the release APK holds none of it.
        create("benchmark") {
            initWith(getByName("release"))

            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "BENCH", "true")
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
        buildConfig = true
    }
    lint {
        // CI runs lint as its own step and fails only on the crash-class issues listed in
        // .github/lint-gate.py; the full report is kept with each build.
        checkReleaseBuilds = false
        // Checks left off on purpose:
        //  GradleDependency, OldTargetApi: library and target versions are raised deliberately, after
        //    testing on the TVs, not because a newer one exists.
        //  SetTextI18n: Relay is English only and builds some views in code.
        //  ConstantLocale: date formats are created once for list speed; they follow the language
        //    the app started with.
        disable += setOf("GradleDependency", "OldTargetApi", "SetTextI18n", "ConstantLocale")
        abortOnError = false
        xmlReport = true
        xmlOutput = file("build/reports/lint/lint.xml")
        htmlReport = true
        htmlOutput = file("build/reports/lint/lint.html")
    }
    testOptions {
        // Plain JVM tests: Android framework calls (logging) return defaults instead of throwing.
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.kotlin_module")
        // The FFmpeg decoders ship for ARM only (TVs and phones): their x86 copies would add about 11 MB. x86 builds
        // keep every other library, so they still install (the CI emulators) and play with the device's decoders.
        val ffmpeg = listOf("libavcodec.so", "libavutil.so", "libswscale.so", "libswresample.so", "libmedia3ext.so")
        jniLibs.excludes += listOf("x86", "x86_64").flatMap { abi -> ffmpeg.map { "lib/$abi/$it" } }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.01.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // Type-safe, saveable back stack (serializable routes).
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.hierynomus:smbj:0.15.0") {
        exclude(group = "org.bouncycastle", module = "bcprov-jdk18on")
    }
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Draws the attributed rating logos from assets/.
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("com.google.zxing:core:3.5.3") // QR code for phone sign-in
    // Installs the startup profiles shipped with Compose and Relay's own, so sideloaded builds
    // start and scroll faster on TVs (the Play Store would otherwise do this).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // Continue watching on the Google TV / Android TV home screen.
    implementation("androidx.tvprovider:tvprovider:1.0.0")

    val media3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // FFmpeg decoders for what a device lacks in hardware: audio (AC3, E-AC3 and Atmos's E-AC3 JOC, DTS, DTS-HD,
    // TrueHD, Opus, FLAC) and, after the hardware decoders, video (H.264, HEVC, MPEG-2, VP8, VP9). One FFmpeg build;
    // it replaces Jellyfin's audio-only one. Its FFmpeg has no AV1 software decoder.
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.8.0-0.9.0")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
