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
            packageVersion = "1.2.2"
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

/** The files of the Microsoft Store package: the app, its manifest and its icons. */
val storePackageFiles by tasks.registering(Sync::class) {
    dependsOn("createDistributable")
    from(layout.buildDirectory.dir("compose/binaries/main/app/NoteRead"))
    from("store/package")
    val values = mapOf(
        // Partner Center gives these to the app, under Product identity.
        "identity" to providers.gradleProperty("notepad.store.identity").getOrElse("NoteRead"),
        "publisher" to providers.gradleProperty("notepad.store.publisher").getOrElse("CN=NoteRead"),
        "publisherName" to providers.gradleProperty("notepad.store.publisher_name").getOrElse("nikhil914"),
        "version" to compose.desktop.application.nativeDistributions.packageVersion,
    )
    inputs.properties(values)
    from("store/AppxManifest.xml") {
        expand(values) { escapeBackslash = true }
    }
    into(layout.buildDirectory.dir("store/files"))
}

/** The newest Windows SDK on this computer. Its tools make the package. */
val windowsSdk: String by lazy {
    val folders = File("C:/Program Files (x86)/Windows Kits/10/bin").listFiles { folder -> File(folder, "x64/makeappx.exe").exists() }
    val newest = folders.orEmpty().maxByOrNull { folder -> folder.name.split('.').joinToString("") { it.padStart(6, '0') } }
    newest?.let { "$it/x64" } ?: "."
}

/** Lists the icon sizes, so that Windows finds the right one. */
val storePackageIndex by tasks.registering(Exec::class) {
    dependsOn(storePackageFiles)
    val index = layout.buildDirectory.file("store/resources.pri")
    outputs.file(index)
    inputs.dir("store")
    commandLine(
        "$windowsSdk/makepri.exe", "new", "/o", "/pr", file("store/package"), "/cf", file("store/priconfig.xml"),
        "/mn", layout.buildDirectory.file("store/files/AppxManifest.xml").get().asFile, "/of", index.get().asFile,
    )
}

/** Makes the package to upload to Partner Center. It is not signed, the Microsoft Store does that. */
val packageMsix by tasks.registering(Exec::class) {
    group = "compose desktop"
    description = "Makes the package for the Microsoft Store. Needs Windows and its SDK."
    dependsOn(storePackageFiles, storePackageIndex)
    val files = layout.buildDirectory.dir("store/files").get().asFile
    val index = layout.buildDirectory.file("store/resources.pri").get().asFile
    val version = compose.desktop.application.nativeDistributions.packageVersion
    val mapping = layout.buildDirectory.file("store/files.txt").get().asFile
    // The index is added by a list, because Sync would remove it from the folder.
    doFirst {
        val lines = files.walkTopDown().filter { it.isFile }.map { "\"$it\" \"${it.relativeTo(files)}\"" }
        mapping.writeText((listOf("[Files]") + lines + "\"$index\" \"resources.pri\"").joinToString("\r\n"))
    }
    commandLine("$windowsSdk/makeappx.exe", "pack", "/o", "/f", mapping, "/p", layout.buildDirectory.file("store/NoteRead-$version.msix").get().asFile)
}
