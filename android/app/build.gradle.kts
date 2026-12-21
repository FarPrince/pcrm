plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "dev.pcrm"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.pcrm"
        minSdk = 33
        targetSdk = 36
        versionCode = 6
        versionName = "0.7"
    }

    signingConfigs {
        // android/release.keystore keeps updates installing over the app already on the phone.
        // Without it (it is not in git), the build falls back to this computer's debug key.
        val keystore = rootProject.file("release.keystore")
        if (keystore.exists()) create("release") {
            storeFile = keystore
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        // The build to install: R8 removes unused code and resources, which takes the APK from about 50 MB to a few.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // Only the S25+'s arm64. For the x86_64 emulator: ./gradlew assembleRelease -Pabi=x86_64
            ndk { abiFilters += (findProperty("abi") as String?) ?: "arm64-v8a" }
        }
        debug {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    // 1.5.0 carries the Material 3 Expressive components; the BOM still pins 1.4.0.
    implementation("androidx.compose.material3:material3:1.5.0-rc01")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    // Outlined/filled pairs for the navigation bar and contact buttons; R8 drops the icons not used.
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // Encrypts the database file.
    implementation("net.zetetic:sqlcipher-android:4.9.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")

    testImplementation("junit:junit:4.13.2")
    // The org.json built into Android is only a stub in unit tests; this is the real one.
    testImplementation("org.json:json:20250517")
}
