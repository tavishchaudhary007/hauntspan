// Hauntspan watch face (spec .kiro/specs/wear WR-4): Watch Face Format, resources only, no code.
// Wear OS 6 installs only WFF faces. The pumpkin comes from the :wear module's complication data source.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.watchage.watchface"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.watchage.watchface"
        minSdk = 33          // Wear OS 4, the first with Watch Face Format
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
