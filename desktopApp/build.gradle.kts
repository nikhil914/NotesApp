import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(kotlin("test"))
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
    implementation(libs.filekit.core)
    runtimeOnly("com.k2fsa.sherpa.onnx:sherpa-onnx-native-lib-${speechPlatform()}:${libs.versions.sherpa.get()}@jar")
}

/** The speech library has a separate file for each system. */
fun speechPlatform(): String {
    val system = System.getProperty("os.name").lowercase()
    val isArm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
    return when {
        system.startsWith("windows") -> if (isArm) "win-arm64" else "win-x64"
        system.startsWith("mac") -> if (isArm) "osx-aarch64" else "osx-x64"
        else -> if (isArm) "linux-aarch64" else "linux-x64"
    }
}

compose.desktop {
    application {
        mainClass = "dev.nikhil.notepad.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            fileAssociation(mimeType = "text/plain", extension = "txt", description = "Text document")
            packageName = "NoteRead"
            packageVersion = "1.1.2"
            description = "A simple text editor with power tools"
            vendor = "nikhil914"
            // Used by the native file dialogs, and by downloads over HTTPS.
            modules("jdk.unsupported", "jdk.security.auth", "jdk.crypto.ec")

            windows {
                iconFile.set(project.file("icons/notepad.ico"))
                menu = true
                menuGroup = "NoteRead"
                shortcut = true
                dirChooser = true
                // Installs without administrator rights.
                perUserInstall = true
                // Lets a newer installer replace an older version. Never change it.
                upgradeUuid = "663c2bb0-1f79-41e7-bb07-08608ed298ff"
            }
            macOS {
                iconFile.set(project.file("icons/notepad.icns"))
                bundleID = "dev.nikhil.notepad"
            }
            linux {
                iconFile.set(project.file("icons/notepad.png"))
                packageName = "noteread"
            }
        }
    }
}
