import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.multiplatform.library)
}

// The server and the Google client IDs come from the environment (CI) or from ~/.gradle/gradle.properties.
// Without them the app has no sync. See docs/sync-setup.md.
fun syncSetting(name: String): Provider<String> =
    providers.environmentVariable("NOTEPAD_SYNC_${name.uppercase()}")
        .orElse(providers.gradleProperty("notepad.sync.$name"))
        .orElse("")

abstract class WriteSyncConfig : DefaultTask() {
    @get:Input
    abstract val settings: MapProperty<String, String>

    @get:OutputDirectory
    abstract val folder: DirectoryProperty

    @TaskAction
    fun write() {
        val lines = settings.get().map { (name, value) ->
            require(value.none { it in "\"\\$\n" }) { "notepad.sync settings can not have quotes, backslashes or dollar signs." }
            "    $name = \"${value.trim()}\","
        }
        folder.file("BuiltInSyncConfig.kt").get().asFile.writeText(
            "package dev.nikhil.notepad.sync\n\ninternal val builtInSyncConfig = SyncConfig(\n${lines.joinToString("\n")}\n)\n",
        )
    }
}

val writeSyncConfig = tasks.register<WriteSyncConfig>("writeSyncConfig") {
    settings.put("address", syncSetting("url"))
    settings.put("webClientId", syncSetting("web_client_id"))
    settings.put("desktopClientId", syncSetting("desktop_client_id"))
    settings.put("desktopClientSecret", syncSetting("desktop_client_secret"))
    folder.set(layout.buildDirectory.dir("generated/syncConfig"))
}

kotlin {
    android {
        namespace = "dev.nikhil.notepad.sync"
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
        commonMain {
            kotlin.srcDir(writeSyncConfig)
            dependencies {
                api(libs.okio)
                api(libs.coroutines.core)
                implementation(libs.serialization.json)
            }
        }
        // Android and desktop both have the Java library.
        val javaMain by creating {
            dependsOn(commonMain.get())
        }
        androidMain {
            dependsOn(javaMain)
            dependencies {
                implementation(libs.androidx.credentials)
                implementation(libs.androidx.credentials.play)
                implementation(libs.google.id)
            }
        }
        jvmMain {
            dependsOn(javaMain)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.okio.fakefilesystem)
        }
    }
}
