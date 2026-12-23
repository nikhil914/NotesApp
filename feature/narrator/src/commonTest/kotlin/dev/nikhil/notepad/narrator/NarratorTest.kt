package dev.nikhil.notepad.narrator

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NarratorTest {

    private class FakeProvider(private val failOn: String? = null) : SpeechProvider {
        val finished = mutableListOf<String>()
        override val id = "fake"
        override val group = VoiceGroup.Device
        override suspend fun voices() = listOf(Voice("v", "Voice", "en-US"))
        override suspend fun speak(request: SpeechRequest, onProgress: (IntRange) -> Unit) {
            if (request.text == failOn) throw SpeechException("No connection")
            delay(1_000)
            finished += request.text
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
        narrator.start(Passage("One. Two. Three."))
        advanceTimeBy(1_600)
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
        narrator.start(Passage("One. Two. Three. Four.", from = 6))
        runCurrent()
        assertEquals(1, narrator.state.value.segmentIndex)
        narrator.skip(2)
        advanceUntilIdle()
        assertEquals(listOf("Four."), provider.finished)
    }

    @Test
    fun reportsFailures() = runTest {
        val narrator = Narrator(FakeProvider(failOn = "Two."), this)
        narrator.start(Passage("One. Two."))
        advanceUntilIdle()
        assertEquals(PlaybackStatus.Failed, narrator.state.value.status)
        assertEquals("No connection", narrator.state.value.error)
        assertEquals(1, narrator.state.value.segmentIndex)
    }

    @Test
    fun choosesPausesLikeAReader() {
        val text = "Chapter One\n\nIt rained. She left.\n\n* * *\n\nMilk\nEggs\n\nThe end."
        assertEquals(
            listOf(Pause.Heading, Pause.Sentence, Pause.Scene, Pause.Line, Pause.Heading, Pause.Sentence),
            SpeechSegmenter.split(text).map { it.pause },
        )
    }

    @Test
    fun keepsTheQuotationMarkThatOpensAParagraph() {
        val text = "He left.\n\n\"Come back,\" she said."
        assertEquals(listOf("He left.", "\"Come back,\" she said."), sentences(text))
        assertEquals(Pause.Paragraph, SpeechSegmenter.split(text)[0].pause)
    }

    @Test
    fun keepsWrappedLinesAndQuotesTogether() {
        val wrapped = "It was a long and stormy night and nobody in the\nvillage slept until the morning came at last."
        assertEquals(listOf(wrapped), sentences(wrapped))
        assertEquals(listOf("\"Wait!\" she said.", "He did."), sentences("\"Wait!\" she said. He did."))
    }

    @Test
    fun joinsShortSentencesInOneParagraph() {
        val text = "Yes. No. He went back to the house by the river before it was dark.\n\nOh."
        val joined = SpeechSegmenter.split(text, minLength = 60).map { text.substring(it.start, it.end) }
        assertEquals(listOf(text.substringBefore("\n"), "Oh."), joined)
    }

    @Test
    fun goesOnAfterTheEndButNotAfterStop() = runTest {
        val provider = FakeProvider()
        val narrator = Narrator(provider, this)
        var ended = 0
        narrator.start(Passage("One.")) { ended++ }
        advanceUntilIdle()
        assertEquals(1, ended)
        narrator.start(Passage("One. Two.")) { ended++ }
        runCurrent()
        narrator.stop()
        advanceUntilIdle()
        assertEquals(1, ended)
    }

    @Test
    fun sleepTimerWaitsForTheSentence() = runTest {
        val provider = FakeProvider()
        val narrator = Narrator(provider, this)
        narrator.start(Passage("Word. ".repeat(200)))
        narrator.setSleepTimer(1)
        advanceUntilIdle()
        assertEquals(PlaybackStatus.Paused, narrator.state.value.status)
        assertEquals(null, narrator.state.value.sleepMinutes)
        assertTrue(provider.finished.size in 44..47)
        assertEquals(provider.finished.size, narrator.state.value.segmentIndex)
    }

    @Test
    fun changingTheVoiceKeepsThePlace() = runTest {
        val first = FakeProvider()
        val second = FakeProvider()
        val narrator = Narrator(first, this)
        narrator.start(Passage("One. Two. Three."))
        advanceTimeBy(1_600)
        narrator.setVoice(Voice("w", "W"), second)
        advanceUntilIdle()
        assertEquals(listOf("One."), first.finished)
        assertEquals(listOf("Two.", "Three."), second.finished)
    }

    @Test
    fun goesOnWithTheNextChapterWithoutBecomingIdle() = runTest {
        val provider = FakeProvider()
        val narrator = Narrator(provider, this)
        val chapters = ArrayDeque(listOf(Passage(""), Passage("Two.")))
        var ended = 0
        narrator.start(Passage("One."), next = { chapters.removeFirstOrNull().also { assertTrue(narrator.state.value.isPlaying) } }) { ended++ }
        advanceUntilIdle()
        assertEquals(listOf("One.", "Two."), provider.finished)
        assertEquals(1, ended)
        assertFalse(narrator.state.value.isActive)
    }
}
