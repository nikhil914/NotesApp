package dev.nikhil.notepad.text

enum class DiffKind { Same, Changed, Added, Removed }

/** One row of a side-by-side comparison. A side is null where the other text has an extra line. */
data class DiffRow(val kind: DiffKind, val leftLine: Int?, val rightLine: Int?)

class DiffResult(val rows: List<DiffRow>) {
    val changeCount: Int by lazy {
        rows.indices.count { rows[it].kind != DiffKind.Same && (it == 0 || rows[it - 1].kind == DiffKind.Same) }
    }
}

/** Compares two texts line by line with Myers' algorithm. */
object LineDiff {

    fun compare(left: Rope, right: Rope, ignoreWhitespace: Boolean = false): DiffResult {
        val ids = HashMap<String, Int>()
        fun number(rope: Rope) = IntArray(rope.lineCount) { line ->
            val content = rope.lineText(line)
            ids.getOrPut(if (ignoreWhitespace) content.trim().replace(SPACES, " ") else content) { ids.size }
        }
        val a = number(left)
        val b = number(right)

        var prefix = 0
        while (prefix < a.size && prefix < b.size && a[prefix] == b[prefix]) prefix++
        var suffix = 0
        while (suffix < a.size - prefix && suffix < b.size - prefix && a[a.size - 1 - suffix] == b[b.size - 1 - suffix]) suffix++

        val rows = ArrayList<DiffRow>(maxOf(a.size, b.size))
        repeat(prefix) { rows += DiffRow(DiffKind.Same, it, it) }
        val matches = matchingLines(a, prefix, a.size - suffix, b, prefix, b.size - suffix)
        var x = prefix
        var y = prefix
        for ((matchX, matchY) in matches) {
            addBlock(rows, x, matchX, y, matchY)
            rows += DiffRow(DiffKind.Same, matchX, matchY)
            x = matchX + 1
            y = matchY + 1
        }
        addBlock(rows, x, a.size - suffix, y, b.size - suffix)
        for (step in suffix downTo 1) rows += DiffRow(DiffKind.Same, a.size - step, b.size - step)
        return DiffResult(rows)
    }

    private fun addBlock(rows: MutableList<DiffRow>, fromX: Int, toX: Int, fromY: Int, toY: Int) {
        val paired = minOf(toX - fromX, toY - fromY)
        repeat(paired) { rows += DiffRow(DiffKind.Changed, fromX + it, fromY + it) }
        for (line in fromX + paired until toX) rows += DiffRow(DiffKind.Removed, line, null)
        for (line in fromY + paired until toY) rows += DiffRow(DiffKind.Added, null, line)
    }

    private fun matchingLines(a: IntArray, fromA: Int, toA: Int, b: IntArray, fromB: Int, toB: Int): List<Pair<Int, Int>> {
        val n = toA - fromA
        val m = toB - fromB
        if (n == 0 || m == 0) return emptyList()
        val limit = minOf(n + m, MAX_DIFFERENCES)
        val furthest = IntArray(2 * limit + 3)
        val origin = limit + 1
        val trace = ArrayList<IntArray>()
        for (d in 0..limit) {
            trace += furthest.copyOfRange(origin - d - 1, origin + d + 2)
            for (k in -d..d step 2) {
                val down = k == -d || (k != d && furthest[origin + k - 1] < furthest[origin + k + 1])
                var x = if (down) furthest[origin + k + 1] else furthest[origin + k - 1] + 1
                var y = x - k
                while (x < n && y < m && a[fromA + x] == b[fromB + y]) { x++; y++ }
                furthest[origin + k] = x
                if (x >= n && y >= m) return backtrack(trace, d, n, m).map { (i, j) -> fromA + i to fromB + j }
            }
        }
        // The texts have too little in common for a useful line match.
        return emptyList()
    }

    private fun backtrack(trace: List<IntArray>, distance: Int, n: Int, m: Int): List<Pair<Int, Int>> {
        val matches = ArrayList<Pair<Int, Int>>()
        var x = n
        var y = m
        for (d in distance downTo 0) {
            val row = trace[d]
            val origin = d + 1
            val k = x - y
            val down = k == -d || (k != d && row[origin + k - 1] < row[origin + k + 1])
            val previousK = if (down) k + 1 else k - 1
            val previousX = if (d == 0) 0 else row[origin + previousK]
            val previousY = if (d == 0) 0 else previousX - previousK
            while (x > previousX && y > previousY) {
                x--
                y--
                matches += x to y
            }
            x = previousX
            y = previousY
        }
        matches.reverse()
        return matches
    }

    /** Keeps memory in check: the search stores about this number squared of integers. */
    private const val MAX_DIFFERENCES = 2_000
    private val SPACES = Regex("\\s+")
}
