plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.mohamed0hussein.ytm"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.mohamed0hussein.ytm"
        minSdk = 26
        targetSdk = 36
        // CI numbers each build, so a newer build always installs over an older one.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.3.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    // CI signs every build with the one ytm key (from the repository's secrets), so each
    // build installs over the last. Without it, builds use a throwaway debug key.
    val keystore = System.getenv("YTM_KEYSTORE")
    signingConfigs {
        if (keystore != null) create("ytm") {
            storeFile = file(keystore)
            storePassword = System.getenv("YTM_KEYSTORE_PASSWORD")
            keyAlias = "ytm"
            keyPassword = System.getenv("YTM_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        // The installed emulator image is 32-bit x86; release builds leave it out.
        debug {
            ndk { abiFilters += "x86" }
            if (keystore != null) signingConfig = signingConfigs.getByName("ytm")
        }
        release {
            isMinifyEnabled = false
            // ponytail: debug-signed release; add a real keystore before publishing.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }
    buildFeatures { compose = true; buildConfig = true }
    // Screenshot tests: ./gradlew :app:testDebugUnitTest writes every screen to app/build/screenshots.
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all { it.systemProperty("roborazzi.test.record", "true") }
    }
}

// Aeri's theme presets and their pictures, from the Aeri checkout next to this one (../ytm-rs,
// the same one core/ is built from), so the themes keep in step with the desktop app.
val aeriThemes = tasks.register<Copy>("aeriThemes") {
    from(rootProject.file("../ytm-rs/assets/themes")) { include("presets/*.json", "covers/*.jpg") }
    into(layout.buildDirectory.dir("generated/aeri/themes"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/aeri"))
tasks.named("preBuild") { dependsOn(aeriThemes) }

dependencies {
    val compose = "1.9.0"
    val media3 = "1.8.0"
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui:$compose")
    implementation("androidx.compose.foundation:foundation:$compose")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.46.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.46.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:$compose")
    debugImplementation("androidx.compose.ui:ui-test-manifest:$compose")
}
