package dev.nikhil.notepad.sync

/** Where to sync, and who the app is to Google. None of this is secret: anyone can read it from the installed app. */
data class SyncConfig(
    val address: String,
    val webClientId: String,
    val desktopClientId: String,
    /** Google wants it from desktop apps, but does not treat it as a secret. */
    val desktopClientSecret: String,
) {
    companion object {
        /** Null when the app was built without a server. */
        val builtIn: SyncConfig? get() = builtInSyncConfig.takeIf { it.address.isNotEmpty() }
    }
}
