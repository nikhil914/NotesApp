package dev.nikhil.notepad.narrator

import kotlinx.coroutines.flow.StateFlow

sealed interface VoicePackState {
    data object Missing : VoicePackState
    data class Downloading(val fraction: Float) : VoicePackState
    data object Installing : VoicePackState
    data object Ready : VoicePackState
    data class Failed(val message: String) : VoicePackState
}

/** Voices that are downloaded once and then work offline. */
interface VoicePack {
    val state: StateFlow<VoicePackState>
    val downloadMegabytes: Int

    /** Goes on where an interrupted download stopped. Failures end up in [state]. */
    suspend fun install()
    suspend fun remove()
}
