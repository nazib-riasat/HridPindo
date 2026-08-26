import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.google.services)
}

// SUPABASE_URL / SUPABASE_ANON_KEY come from local.properties (untracked) or the
// environment, and are exposed via BuildConfig so no keys live in version control.
// The anon key is public by design — RLS enforces access — but we still keep it out of VCS.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) FileInputStream(f).use { load(it) }
}
fun secret(key: String): String = localProps.getProperty(key) ?: System.getenv(key) ?: ""

android {
    namespace = "com.hridpindo.app"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.hridpindo.app"
        minSdk = 31
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "SUPABASE_URL", "\"${secret("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${secret("SUPABASE_ANON_KEY")}\"")
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
            // The debug APK is ~386 MB because Agora + MediaPipe ship native libs for
            // all 4 ABIs. Release keeps only arm64-v8a (every modern Android phone in
            // the pilot fleet) — roughly a quarter of the size. Add "armeabi-v7a" here
            // if a legacy 32-bit device ever joins the pilot, or switch to an app
            // bundle for Play distribution.
            ndk {
                abiFilters += listOf("arm64-v8a")
            }
            // Signed with the DEBUG key so `assembleRelease` produces an APK that
            // teammates and testers can actually install by sideloading. The debug
            // APK is ~296 MB (all four ABIs) which is past what most chat apps and
            // mail providers accept; this one is roughly a quarter of that.
            // ⚠️ Debug-signed means NOT Play-Store publishable — replace this with a
            // real upload key before any store distribution.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // MediaPipe memory-maps the .task model straight from assets — it must NOT be
    // aapt-compressed, or PoseLandmarker can't open it as a file descriptor.
    androidResources {
        noCompress += "task"
    }
}

dependencies {
    // KMP shared core: clinical formulas, DSP, validation stats, chart math,
    // HR parsing, study CSV builders, Supabase data layer (also feeds iOS).
    implementation(project(":shared"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    // MediaPipe Tasks Vision — on-device Pose Landmarker (Phase 1.5 movement tests)
    implementation(libs.mediapipe.tasks.vision)
    // Agora RTC — video consultations (same Agora project as the web app; doctor joins from web).
    // The optional extension plugins (AI denoise, beauty, spatial audio, face detect, AV1…)
    // are excluded per Agora's app-size guide — plain 1:1 video calls don't use them.
    implementation(libs.agora.rtc) {
        exclude(group = "io.agora.rtc", module = "ains")
        exclude(group = "io.agora.rtc", module = "ains-ll")
        exclude(group = "io.agora.rtc", module = "audio-beauty")
        exclude(group = "io.agora.rtc", module = "clear-vision")
        exclude(group = "io.agora.rtc", module = "full-content-inspect")
        exclude(group = "io.agora.rtc", module = "screen-capture")
        exclude(group = "io.agora.rtc", module = "full-virtual-background")
        exclude(group = "io.agora.rtc", module = "spatial-audio")
        exclude(group = "io.agora.rtc", module = "aiaec")
        exclude(group = "io.agora.rtc", module = "aiaec-ll")
        exclude(group = "io.agora.rtc", module = "full-vqa")
        exclude(group = "io.agora.rtc", module = "full-face-detect")
        exclude(group = "io.agora.rtc", module = "full-face-capture")
        exclude(group = "io.agora.rtc", module = "full-voice-drive")
        exclude(group = "io.agora.rtc", module = "full-video-av1-codec-enc")
        exclude(group = "io.agora.rtc", module = "full-video-av1-codec-dec")
    }
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    // Health Connect (passive step history) + WorkManager (daily best-effort recompute)
    implementation(libs.androidx.health.connect.client)
    implementation(libs.androidx.work.runtime.ktx)

    // Polar BLE SDK — device-specific H10 support (Block 3.8b, decision 2026-07-26).
    // Brings RxJava3 transitively; kotlinx-coroutines-rx3 is what lets us consume
    // its Rx types as coroutines/Flow so the SDK's threading model does not leak
    // into the rest of the app.
    implementation(libs.polar.ble.sdk)
    implementation(libs.kotlinx.coroutines.rx3)

    // Firebase Cloud Messaging — the ONLY way to wake a killed Android process
    // (Block 3.4b push). Messaging only: no analytics, no auth, no Firestore.
    // The push payload carries no patient data — it is a "go look" ping and the
    // phone then fetches from Supabase over its own authenticated channel.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Supabase (same backend as the web app)
    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.auth)
    implementation(libs.supabase.realtime)
    implementation(libs.supabase.storage)
    implementation(libs.supabase.functions)
    implementation(libs.ktor.client.okhttp)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
