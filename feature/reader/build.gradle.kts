import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.multiplatform.library)
}

kotlin {
    android {
        namespace = "dev.nikhil.notepad.reader"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions.jvmTarget.set(JvmTarget.JVM_11)
    }
    jvm {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_11)
    }
    iosArm64()
    iosSimulatorArm64()

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            api(libs.okio)
            api(libs.coroutines.core)
            implementation(libs.ksoup)
            implementation(libs.serialization.json)
        }
        // Android and desktop both have the Java library.
        val javaMain by creating {
            dependsOn(commonMain.get())
        }
        androidMain {
            dependsOn(javaMain)
            dependencies { implementation(libs.pdfium.android) }
        }
        jvmMain {
            dependsOn(javaMain)
            dependencies { implementation(libs.pdfbox) }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
