plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.baseplateos.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.baseplateos.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildFeatures {
        compose = true
    }

    // PRoot is an Android-native executable stored in jniLibs. Keep native
    // files extracted in nativeLibraryDir so ProcessBuilder can execute it.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // PRoot and its loader are ELF executables stored in the native
            // library directory; preserve their symbols and ELF metadata.
            keepDebugSymbols += setOf("**/libproot.so", "**/libproot-loader.so")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.apache.commons:commons-compress:1.27.1")
    // Termux terminal-view and terminal-emulator modules (Apache-2.0 exception).
    implementation("com.termux.termux-app:terminal-view:0.118.0")
    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
