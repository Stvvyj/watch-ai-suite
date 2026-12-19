plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.watchai.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.watchai.app"
        minSdk = 29
        targetSdk = 35
        versionCode = (System.getenv("WATCHAI_VERSION_CODE")?.toIntOrNull()) ?: 10200
        versionName = System.getenv("WATCHAI_VERSION_NAME") ?: "1.2.0"
    }

    signingConfigs {
        create("otaRelease") {
            val ksPath = System.getenv("WATCHAI_KEYSTORE_PATH") ?: "${rootDir}/watchai-ota.jks"
            val ksFile = file(ksPath)
            if (ksFile.exists()) {
                storeFile = ksFile
                storePassword = System.getenv("WATCHAI_KEYSTORE_PASS") ?: "watchai2026ota"
                keyAlias = System.getenv("WATCHAI_KEY_ALIAS") ?: "watchai"
                keyPassword = System.getenv("WATCHAI_KEY_PASS") ?: "watchai2026ota"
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
            val otaSigning = signingConfigs.getByName("otaRelease")
            signingConfig = if (otaSigning.storeFile != null) otaSigning else signingConfigs.getByName("debug")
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
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
