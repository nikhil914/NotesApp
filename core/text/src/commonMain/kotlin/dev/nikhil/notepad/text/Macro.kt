package dev.nikhil.notepad.text

/** One recorded step: either inserted text or an action. */
sealed interface MacroStep {
    data class Insert(val text: String) : MacroStep
    data class Run(val action: EditorAction) : MacroStep
}

/** Records what the user does and joins typed characters into words, so macros stay readable. */
class MacroRecorder {
    private val steps = ArrayList<MacroStep>()

    var isRecording: Boolean = false
        private set

    fun start() {
        steps.clear()
        isRecording = true
    }

    fun stop(): List<MacroStep> {
        isRecording = false
        return steps.toList()
    }

    fun record(step: MacroStep) {
        if (!isRecording) return
        val last = steps.lastOrNull()
        if (step is MacroStep.Insert && last is MacroStep.Insert) {
            steps[steps.lastIndex] = MacroStep.Insert(last.text + step.text)
        } else {
            steps += step
        }
    }
}

/** Plays [steps] up to [times] times. Stops early when a round no longer changes anything. */
fun EditorCommands.play(steps: List<MacroStep>, times: Int = 1) {
    repeat(times) {
        val textBefore = document.text
        val caretsBefore = document.carets
        for (step in steps) when (step) {
            is MacroStep.Insert -> type(step.text)
            is MacroStep.Run -> run(step.action)
        }
        document.closeUndoGroup()
        if (document.text === textBefore && document.carets == caretsBefore) return
    }
}
