import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

// Read local.properties for secrets that must never be committed
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) load(f.inputStream())
}

android {
    namespace = "com.watchage"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.watchage"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }

        // Ghost Doctor Cloudflare Worker (spec ghost-doctor-worker): URL and app token from
        // local.properties, which is not in git. See local.properties.example.
        buildConfigField(
            "String",
            "GHOST_DOCTOR_URL",
            "\"${localProps.getProperty("GHOST_DOCTOR_URL", "")}\""
        )
        buildConfigField(
            "String",
            "GHOST_DOCTOR_TOKEN",
            "\"${localProps.getProperty("GHOST_DOCTOR_TOKEN", "")}\""
        )
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
        }
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Release-like, debug-signed, profileable: what the Macrobenchmark measures (RQ-3.8).
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    kotlin { jvmToolchain(17) }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }

    // MediaPipe reads its models straight from the APK: keep them uncompressed.
    androidResources { noCompress += listOf("task", "tflite") }

    // The phone and the watch share the summary format (spec .kiro/specs/wear).
    sourceSets["main"].java.srcDir("../shared/src")

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        disable += listOf("GradleDependency", "AndroidGradlePluginVersion")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

ksp {
    // Room schema export: needed for AutoMigration (schemas/ is committed)
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Samsung Health Data SDK (place samsung-health-data-sdk-1.1.0.aar in app/libs/)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))

    // Core AndroidX
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    // Gson
    implementation(libs.gson)

    // Jetpack Compose BOM + UI
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.navigation.compose)

    // Hilt DI
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    // Room 2.6.x
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // WorkManager 2.9.x + Hilt integration
    implementation(libs.workmanager.ktx)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)

    // OkHttp 4.12.x
    implementation(libs.okhttp)
    // Backdrop blur for the glass navigation bar (real blur on Android 12+, frosted tint before that)
    implementation(libs.haze)
    implementation(libs.okhttp.logging)

    // Kotlin Coroutines 1.8.x
    implementation(libs.kotlinx.coroutines.android)

    // Wearable Data Layer: sync the summary and pumpkin image to the watch
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)
    // The Portrait's person cutout (spec portrait PR-13): bundled, on-device, no download.
    implementation(libs.mlkit.segmentation.selfie)

    // DataStore (Demo Mode preference)
    implementation(libs.datastore.preferences)

    // AppCompat for theme
    implementation(libs.androidx.appcompat)
    // Heart in a Jar (spec heart-in-a-jar): camera frames for fingertip pulse, optional Health Connect write.
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.guava.android)          // CameraX returns ListenableFuture
    implementation(libs.health.connect.client)
    // Bedroom Ghosts (spec bedroom-ghosts): AR with SceneView (brings ARCore and Filament)
    implementation(libs.arsceneview)
    // Future Self Call (spec future-self-call): face landmarks and hair mask, on the phone only
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.camera.view)            // selfie guidance preview and the call's self-view
    // Future Self Realistic (spec future-self-realistic): the 10 s selfie video and gapless clip playback
    implementation(libs.camera.video)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.profileinstaller)       // installs the Baseline Profile (RQ-3.8)

    // Debug tooling
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Unit tests
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlinx.coroutines.test)
}
