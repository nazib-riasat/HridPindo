import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

/*
 * :shared — the Kotlin Multiplatform core reused verbatim by the Android app
 * and the iOS app (IOS_KMP_PLAN.md §3): clinical formulas, the camera-PPG /
 * movement DSP, pose-angle math, validation statistics, chart math, the BLE
 * heart-rate parser + session stats, the study-capture grid/CSV builders, the
 * Supabase data layer (supabase-kt is itself KMP), and the DTOs.
 *
 * Targets: Android (consumed by :app), iosArm64 + iosSimulatorArm64 (packaged
 * as Shared.xcframework / the embedAndSign task for Xcode). The iOS targets
 * only COMPILE on macOS — on Linux their tasks are skipped automatically, so
 * `:app:assembleDebug` and the unit tests stay Linux-green.
 *
 * Kept-out on purpose: anything touching hardware or the screen (cameras,
 * sensors, MediaPipe, Agora, WorkManager, DataStore, SQLite) — those stay
 * native on each platform behind the shared interfaces.
 */
plugins {
    // Version-less on purpose: :app's com.android.application 9.2.1 (with AGP 9's
    // built-in Kotlin) already puts BOTH the Kotlin Gradle Plugin and the whole
    // AGP plugin family on the build classpath — re-requesting either WITH a
    // version fails ("already on the classpath with an unknown version").
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // expect/actual CLASSES (Platform, HpLock) are Beta — acknowledged.
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    androidLibrary {
        namespace = "com.hridpindo.shared"
        compileSdk = 36
        minSdk = 31
    }

    val xcf = XCFramework("Shared")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
            xcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project.dependencies.platform(libs.supabase.bom))
            implementation(libs.supabase.postgrest)
            implementation(libs.supabase.auth)
            implementation(libs.supabase.realtime)
            implementation(libs.supabase.storage)
            implementation(libs.supabase.functions)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}
