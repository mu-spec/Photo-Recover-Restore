plugins {
    id("com.android.application")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

android {
    namespace = "app.photorecovery.photo_recovery"
    // Locked by the project (MASTER_PRD): do not inherit silently from the
    // toolchain. compileSdk/targetSdk must move together; minSdk is Android 7.0.
    compileSdk = 36
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        // Permanent Play application ID (must never change after first publish).
        applicationId = "app.photorecovery.photo_recovery"
        minSdk = 24
        targetSdk = 36
        // 64-bit only (MASTER_PRD lock): exclude armeabi-v7a and x86 from
        // every APK/AAB this project produces.
        ndk {
            abiFilters.addAll(listOf("arm64-v8a", "x86_64"))
        }
        // Uses the version code from pubspec.yaml. When using split APKs, 1000 * ABI_VERSION
        // is added automatically by Flutter. (https://developer.android.com/studio/build/configure-apk-splits#configure-APK-versions)
        // You can force using the value of versionCode by specifying the `-P force-version-code-ignoring-abi=true`
        // flag during build.
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    packaging {
        jniLibs {
            // Ship native libraries uncompressed and 16 KB zip-aligned
            // (AGP >= 8.5.1 emits PAGE_ALIGNMENT_16K). Owner verifies the
            // release bundle alignment before first publish; this setting
            // alone does not prove compatibility.
            useLegacyPackaging = false
        }
    }

    buildTypes {
        release {
            // TODO: Add your own signing config for the release build.
            // Signing with the debug keys for now, so `flutter run --release` works.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

flutter {
    source = "../.."
}

dependencies {
    // Kotlin coroutines (background I/O + scan orchestration). The Pigeon-
    // generated Kotlin also depends on kotlinx-coroutines.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // SAF tree traversal (DocumentFile) for granted-folder walks/carving.
    implementation("androidx.documentfile:documentfile:1.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
