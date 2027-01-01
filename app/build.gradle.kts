import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.isFile) {
        localPropertiesFile.inputStream().use(::load)
    }
}

fun signingProperty(name: String): String? {
    return System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(name)?.takeIf { it.isNotBlank() }
}

val releaseKeystoreFile = signingProperty("ANDROID_KEYSTORE_FILE")
val hasReleaseSigningConfig = listOf(
    releaseKeystoreFile,
    signingProperty("ANDROID_KEYSTORE_PASSWORD"),
    signingProperty("ANDROID_KEY_ALIAS"),
    signingProperty("ANDROID_KEY_PASSWORD"),
).all { it != null }

android {
    namespace = "com.kei.pulse"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kei.pulse"
        minSdk = 31
        targetSdk = 34
        versionCode = 322
        versionName = "2.0.6"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("release") {
                storeFile = rootProject.file(releaseKeystoreFile!!)
                storePassword = signingProperty("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = signingProperty("ANDROID_KEY_ALIAS")
                keyPassword = signingProperty("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            }
        }

        release {
            isMinifyEnabled = false
            if (hasReleaseSigningConfig) {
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

    lint {
        // Quiet non-actionable advisories so lintDebug stays clean and meaningful:
        //  - dependency/SDK/Gradle "newer version available" — deps are deliberately pinned for stability
        //  - OldTargetApi — targetSdk 34 is intentional (see CLAUDE.md)
        //  - ObsoleteSdkInt — harmless dead version guards under minSdk 31
        //  - UseKtx (style) / DataExtractionRules (allowBackup=true is intentional)
        // Real-bug checks (UnusedResources, SetWorldReadable, DefaultLocale, …) stay ON.
        disable += setOf(
            "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion",
            "OldTargetApi", "ObsoleteSdkInt", "UseKtx", "DataExtractionRules",
        )
    }

    buildFeatures {
        compose = true
        // BuildConfig.VERSION_NAME/VERSION_CODE: shown in Settings → About, and stamped into every crash
        // record. Compile-time constants on purpose — the crash handler must not make a PackageManager
        // binder call from inside a dying process.
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    testOptions {
        unitTests {
            // Robolectric needs the merged resources (fonts, strings) for the 2.0 UI screenshot tests.
            isIncludeAndroidResources = true
            all { test ->
                // The test classes are independent: run several JVMs side by side (a quarter of the cores, at most 6).
                test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 6)
                // Screenshot tests (ui/shots) run only with -Ppulse.shots=1; the normal suite skips them.
                test.systemProperty("pulse.shots", project.findProperty("pulse.shots")?.toString() ?: "0")
                test.systemProperty("pulse.shotsDir", rootProject.file("../docs/ui2-shots").absolutePath)
                // They COMPARE with the saved pictures: always re-recording them could never fail. After an intended look change,
                // save the new ones with -Ppulse.recordShots=1.
                val recordShots = project.findProperty("pulse.recordShots")?.toString() == "1"
                if (recordShots) {
                    test.systemProperty("pulse.shots", "1")
                    test.systemProperty("roborazzi.test.record", "true")
                } else if (project.findProperty("pulse.shots")?.toString() == "1") {
                    test.systemProperty("roborazzi.test.verify", "true")
                }
            }
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.google.android.material:material:1.12.0")

    debugImplementation(composeBom)
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // 2.0 UI screenshot tests: render Compose on the JVM (test-only, never in the APK).
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.20.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.20.0")
}

// Forward -Dreplay.logcat=<path> to the unit-test JVM so AutoTdpReplayTest.adHocReplayOfASharedCapture can
// replay an arbitrary PulseAutoTdp capture on demand. Only set when provided, so the test's assumeTrue(...)
// skips it otherwise.
tasks.withType<Test>().configureEach {
    System.getProperty("replay.logcat")?.let { systemProperty("replay.logcat", it) }
}
