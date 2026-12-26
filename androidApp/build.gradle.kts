import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// Release signing comes from the environment (CI secrets) or from ~/.gradle/gradle.properties.
// Without it the release build is unsigned, so CI can still check it on pull requests.
fun releaseSetting(name: String): String? =
    System.getenv("NOTEPAD_${name.uppercase()}") ?: providers.gradleProperty("notepad.$name").orNull

val keystorePath = releaseSetting("keystore")

android {
    namespace = "dev.nikhil.notepad.android"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.redbrickdev.NoteRead"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 4
        versionName = "1.1.2"
        // The speech library also comes for 32-bit emulators, which nobody needs. The APK for phones leaves out x86_64 too.
        ndk.abiFilters += providers.gradleProperty("notepad.abis").getOrElse("arm64-v8a,armeabi-v7a,x86_64").split(",")
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = releaseSetting("keystore_password")
                keyAlias = releaseSetting("key_alias")
                keyPassword = releaseSetting("key_password")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Interfaces for other programming languages.
    packaging.jniLibs.excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_11)
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.coroutines.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    implementation(libs.filekit.core)
    implementation(libs.filekit.dialogs)
}
