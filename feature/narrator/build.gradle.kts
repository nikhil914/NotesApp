import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.multiplatform.library)
}

kotlin {
    android {
        namespace = "dev.nikhil.notepad.narrator"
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
            api(libs.coroutines.core)
            implementation(libs.serialization.json)
        }
        // Android and desktop both have the Java library.
        val javaMain by creating {
            dependsOn(commonMain.get())
            dependencies { implementation(libs.commons.compress) }
        }
        androidMain {
            dependsOn(javaMain)
            dependencies { implementation("${libs.sherpa.android.get()}@aar") }
        }
        jvmMain {
            dependsOn(javaMain)
            dependencies { implementation("${libs.sherpa.jvm.get()}@jar") }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
