// Hauntspan for Wear OS (spec .kiro/specs/wear): the watch app, Tile and complication data source.
// Same applicationId and signing key as the phone app, so the Wearable Data Layer pairs them.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.watchage.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.watchage"      // must match the phone app
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"  // same as the phone's debug build
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    kotlin { jvmToolchain(17) }

    buildFeatures { compose = true }

    // The phone and the watch share the summary format.
    sourceSets["main"].java.srcDir("../shared/src")

    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)
    // Spec wear round-rooms RR-7: Wear preview annotations and the Compose preview tooling (watch module only, existing versions).
    implementation(libs.wear.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)

    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.protolayout.material)
    implementation(libs.guava.android)
    implementation(libs.wear.complications.data.source)
    implementation(libs.wear.remote.interactions)

    testImplementation(libs.junit)
}
