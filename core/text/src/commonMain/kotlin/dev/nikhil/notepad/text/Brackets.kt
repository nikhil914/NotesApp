package dev.nikhil.notepad.text

/** Finds the partner of the bracket next to a caret. Brackets inside strings are not special. */
object Brackets {
    private const val OPEN = "([{"
    private const val CLOSE = ")]}"
    private const val MAX_DISTANCE = 20_000

    /** Offsets of the bracket and its partner, or null when there is none nearby. */
    fun matchAt(rope: Rope, offset: Int): Pair<Int, Int>? {
        for (at in intArrayOf(offset - 1, offset)) {
            if (at !in 0 until rope.length) continue
            val partner = partnerOf(rope, at) ?: continue
            return at to partner
        }
        return null
    }

    private fun partnerOf(rope: Rope, at: Int): Int? {
        val char = rope[at]
        val forward = char in OPEN
        if (!forward && char !in CLOSE) return null
        val partner = if (forward) CLOSE[OPEN.indexOf(char)] else OPEN[CLOSE.indexOf(char)]
        val from = if (forward) at else maxOf(0, at - MAX_DISTANCE)
        val to = if (forward) minOf(rope.length, at + MAX_DISTANCE) else at + 1
        val nearby = rope.substring(from, to)
        var depth = 0
        for (index in if (forward) nearby.indices else nearby.indices.reversed()) {
            when (nearby[index]) {
                char -> depth++
                partner -> if (--depth == 0) return from + index
            }
        }
        return null
    }
}
