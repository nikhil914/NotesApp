package dev.nikhil.notepad.narrator

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NarratorTest {

    private class FakeProvider(private val failOn: String? = null) : SpeechProvider {
        val finished = mutableListOf<String>()
        override val id = "fake"
        override val needsNetwork = false
        override suspend fun voices() = listOf(Voice("v", "Voice", "en-US"))
        override suspend fun speak(text: String, voice: Voice?, rate: Float, onProgress: (IntRange) -> Unit) {
            if (text == failOn) throw SpeechException("No connection")
            delay(1_000)
            finished += text
        }
    }

    private fun sentences(text: String, maxLength: Int = 400) =
        SpeechSegmenter.split(text, maxLength).map { text.substring(it.start, it.end) }

    @Test
    fun splitsSentences() {
        assertEquals(
            listOf("Dr. Rao paid 3.50.", "\"Really?\"", "Yes!", "Title", "Next"),
            sentences("Dr. Rao paid 3.50. \"Really?\" Yes!\nTitle\n\nNext"),
        )
        assertEquals(listOf("你好。", "再见。"), sentences("你好。再见。"))
        assertEquals(emptyList(), sentences(" \n\n "))
    }

    @Test
    fun splitsLongSentencesAtSpaces() {
        val parts = sentences("word ".repeat(100), maxLength = 42)
        assertTrue(parts.all { it.length <= 42 && !it.startsWith(" ") })
        assertEquals(100, parts.sumOf { it.split(' ').size })
    }

    @Test
    fun pausesAndResumesAtTheSameSentence() = runTest {
        val provider = FakeProvider()
        val narrator = Narrator(provider, this)
        narrator.start("One. Two. Three.")
        advanceTimeBy(1_500)
        narrator.pause()
        advanceUntilIdle()
        assertEquals(listOf("One."), provider.finished)
        assertEquals(PlaybackStatus.Paused, narrator.state.value.status)
        narrator.resume()
        advanceUntilIdle()
        assertEquals(listOf("One.", "Two.", "Three."), provider.finished)
        assertEquals(PlaybackStatus.Idle, narrator.state.value.status)
    }

    @Test
    fun startsAtAnOffsetAndSkips() = runTest {
        val provider = FakeProvider()
        val narrator = Narrator(provider, this)
        narrator.start("One. Two. Three. Four.", fromOffset = 6)
        runCurrent()
        assertEquals(1, narrator.state.value.segmentIndex)
        narrator.skip(2)
        advanceUntilIdle()
        assertEquals(listOf("Four."), provider.finished)
    }

    @Test
    fun reportsFailures() = runTest {
        val narrator = Narrator(FakeProvider(failOn = "Two."), this)
        narrator.start("One. Two.")
        advanceUntilIdle()
        assertEquals(PlaybackStatus.Failed, narrator.state.value.status)
        assertEquals("No connection", narrator.state.value.error)
        assertEquals(1, narrator.state.value.segmentIndex)
    }
}
