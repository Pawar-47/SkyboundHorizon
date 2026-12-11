plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pawar.skyboundhorizon"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pawar.skyboundhorizon"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            // Filament ships arm64-v8a, armeabi-v7a and x86_64 prebuilts.
            // x86_64 is what the CI emulator runs.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the default debug key so the CI artifact installs directly.
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
        }
        // Some OEM ROMs (MIUI in particular) are unreliable when the native libraries are
        // loaded straight out of the APK; extracting them at install avoids that entirely.
        jniLibs {
            useLegacyPackaging = true
        }
    }

    androidResources {
        // SoundPool loads from a file descriptor, which needs these stored, not deflated.
        noCompress += setOf("ogg")
    }

    buildFeatures {
        buildConfig = false
    }
}

dependencies {
    // Only the core AAR: nothing in the game imports com.google.android.filament.utils any
    // more (the sky prefilter was replaced by a CPU mip chain), and a second Filament AAR is
    // the one place a *different* libfilament-jni.so can slip into the APK and make the Java
    // classes call JNI symbols that the packaged library does not export.
    implementation("com.google.android.filament:filament-android:1.56.0")
    implementation("androidx.annotation:annotation:1.9.0")
    testImplementation("junit:junit:4.13.2")
}