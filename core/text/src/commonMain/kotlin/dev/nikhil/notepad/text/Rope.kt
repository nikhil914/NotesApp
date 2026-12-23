package dev.nikhil.notepad.text

/**
 * Immutable text stored as a balanced tree of small strings.
 *
 * Edits copy only the path to the changed leaf, so inserting into a file of many megabytes costs
 * about the same as inserting into a short note. Every version stays valid after later edits,
 * which gives undo, background search and background saving a consistent snapshot for free.
 *
 * Lines are separated by `\n` only. [LineEnding] handles other conventions at load and save time.
 */
class Rope private constructor(private val root: Node) {

    val length: Int get() = root.length

    /** Number of lines. An empty text has one line. */
    val lineCount: Int get() = root.newlines + 1

    fun isEmpty(): Boolean = length == 0

    operator fun get(index: Int): Char {
        if (index < 0 || index >= length) throw IndexOutOfBoundsException("index $index, length $length")
        var node = root
        var offset = index
        while (node is Branch) {
            if (offset < node.left.length) {
                node = node.left
            } else {
                offset -= node.left.length
                node = node.right
            }
        }
        return (node as Leaf).text[offset]
    }

    /** Returns a new text where `[start, end)` is replaced by [text]. */
    fun replace(start: Int, end: Int, text: Rope): Rope {
        checkRange(start, end)
        if (start == end && text.isEmpty()) return this
        val (head, rest) = split(root, start)
        val (_, tail) = split(rest, end - start)
        return Rope(join(join(head, text.root), tail))
    }

    fun replace(start: Int, end: Int, text: String): Rope = replace(start, end, of(text))

    fun slice(start: Int, end: Int): Rope {
        checkRange(start, end)
        if (start == 0 && end == length) return this
        val (_, rest) = split(root, start)
        return Rope(split(rest, end - start).first)
    }

    fun substring(start: Int, end: Int): String {
        checkRange(start, end)
        if (start == end) return ""
        val out = StringBuilder(end - start)
        forEachChunk(start, end) { chunk, from, to -> out.append(chunk, from, to) }
        return out.toString()
    }

    /** Visits the leaves that overlap `[start, end)` in order, without copying them. */
    fun forEachChunk(start: Int = 0, end: Int = length, visit: (chunk: String, from: Int, to: Int) -> Unit) {
        checkRange(start, end)
        if (start < end) visitChunks(root, start, end, visit)
    }

    /** Offset of the first character of [line] (zero-based). */
    fun lineStart(line: Int): Int {
        if (line < 0 || line >= lineCount) throw IndexOutOfBoundsException("line $line, count $lineCount")
        if (line == 0) return 0
        var node = root
        var remaining = line
        var offset = 0
        while (node is Branch) {
            if (remaining <= node.left.newlines) {
                node = node.left
            } else {
                remaining -= node.left.newlines
                offset += node.left.length
                node = node.right
            }
        }
        val text = (node as Leaf).text
        var index = -1
        repeat(remaining) { index = text.indexOf('\n', index + 1) }
        return offset + index + 1
    }

    /** Offset just after the last character of [line], not counting its line break. */
    fun lineEnd(line: Int): Int = if (line == lineCount - 1) length else lineStart(line + 1) - 1

    fun lineText(line: Int): String = substring(lineStart(line), lineEnd(line))

    /** Zero-based line that contains [offset]. */
    fun lineAt(offset: Int): Int {
        if (offset < 0 || offset > length) throw IndexOutOfBoundsException("offset $offset, length $length")
        var node = root
        var rest = offset
        var line = 0
        while (node is Branch) {
            if (rest <= node.left.length) {
                node = node.left
            } else {
                rest -= node.left.length
                line += node.left.newlines
                node = node.right
            }
        }
        return line + (node as Leaf).text.countNewlines(0, rest)
    }

    override fun toString(): String = substring(0, length)

    /** Compares content, whatever the tree shape. */
    fun contentEquals(other: Rope): Boolean {
        if (this === other || root === other.root) return true
        if (length != other.length || lineCount != other.lineCount) return false
        var offset = 0
        var same = true
        forEachChunk { chunk, from, to ->
            if (same) {
                same = other.substring(offset, offset + to - from) == chunk.substring(from, to)
                offset += to - from
            }
        }
        return same
    }

    internal val height: Int get() = root.height

    private fun checkRange(start: Int, end: Int) {
        if (start < 0 || end < start || end > length) {
            throw IndexOutOfBoundsException("range $start..$end, length $length")
        }
    }

    /** Collects text in pieces, for loading files without building one huge string. */
    class Builder {
        private val leaves = ArrayList<Node>()
        private val pending = StringBuilder()

        fun append(text: CharSequence): Builder {
            var from = 0
            while (from < text.length) {
                val take = minOf(LEAF_SIZE - pending.length, text.length - from)
                pending.append(text, from, from + take)
                from += take
                if (pending.length == LEAF_SIZE) flush()
            }
            return this
        }

        fun append(char: Char): Builder {
            pending.append(char)
            if (pending.length == LEAF_SIZE) flush()
            return this
        }

        fun build(): Rope {
            flush()
            return if (leaves.isEmpty()) EMPTY else Rope(balanced(leaves, 0, leaves.size))
        }

        private fun flush() {
            if (pending.isEmpty()) return
            leaves += Leaf(pending.toString())
            pending.clear()
        }
    }

    private sealed class Node {
        abstract val length: Int
        abstract val newlines: Int
        abstract val height: Int
    }

    private class Leaf(val text: String) : Node() {
        override val length get() = text.length
        override val newlines = text.countNewlines(0, text.length)
        override val height get() = 0
    }

    private class Branch(val left: Node, val right: Node) : Node() {
        override val length = left.length + right.length
        override val newlines = left.newlines + right.newlines
        override val height = maxOf(left.height, right.height) + 1
    }

    companion object {
        private const val LEAF_SIZE = 1024

        val EMPTY = Rope(Leaf(""))

        fun of(text: String): Rope = when {
            text.isEmpty() -> EMPTY
            text.length <= LEAF_SIZE -> Rope(Leaf(text))
            else -> Builder().append(text).build()
        }

        private fun balanced(nodes: List<Node>, from: Int, to: Int): Node {
            if (to - from == 1) return nodes[from]
            val middle = (from + to) ushr 1
            return Branch(balanced(nodes, from, middle), balanced(nodes, middle, to))
        }

        private fun join(left: Node, right: Node): Node {
            if (left.length == 0) return right
            if (right.length == 0) return left
            if (left is Leaf && right is Leaf) {
                return if (left.length + right.length <= LEAF_SIZE) Leaf(left.text + right.text) else Branch(left, right)
            }
            // A short leaf goes down to its neighbour, so repeated small edits do not fragment the tree.
            val leftIsSmall = left is Leaf && left.length < LEAF_SIZE / 2
            val rightIsSmall = right is Leaf && right.length < LEAF_SIZE / 2
            return when {
                left is Branch && (left.height > right.height + 1 || rightIsSmall) ->
                    rebalance(left.left, join(left.right, right))
                right is Branch && (right.height > left.height + 1 || leftIsSmall) ->
                    rebalance(join(left, right.left), right.right)
                else -> Branch(left, right)
            }
        }

        private fun rebalance(left: Node, right: Node): Node = when {
            left is Branch && left.height > right.height + 1 -> {
                val inner = left.right
                if (left.left.height >= inner.height || inner !is Branch) {
                    rebalance(left.left, Branch(inner, right))
                } else {
                    Branch(Branch(left.left, inner.left), Branch(inner.right, right))
                }
            }
            right is Branch && right.height > left.height + 1 -> {
                val inner = right.left
                if (right.right.height >= inner.height || inner !is Branch) {
                    rebalance(Branch(left, inner), right.right)
                } else {
                    Branch(Branch(left, inner.left), Branch(inner.right, right.right))
                }
            }
            else -> Branch(left, right)
        }

        private fun split(node: Node, at: Int): Pair<Node, Node> = when {
            at <= 0 -> EMPTY.root to node
            at >= node.length -> node to EMPTY.root
            node is Leaf -> Leaf(node.text.substring(0, at)) to Leaf(node.text.substring(at))
            else -> {
                node as Branch
                if (at <= node.left.length) {
                    val (a, b) = split(node.left, at)
                    a to join(b, node.right)
                } else {
                    val (a, b) = split(node.right, at - node.left.length)
                    join(node.left, a) to b
                }
            }
        }

        private fun visitChunks(node: Node, start: Int, end: Int, visit: (String, Int, Int) -> Unit) {
            when (node) {
                is Leaf -> visit(node.text, start, end)
                is Branch -> {
                    val middle = node.left.length
                    if (start < middle) visitChunks(node.left, start, minOf(end, middle), visit)
                    if (end > middle) visitChunks(node.right, maxOf(start - middle, 0), end - middle, visit)
                }
            }
        }
    }
}

private fun String.countNewlines(from: Int, to: Int): Int {
    var count = 0
    for (index in from until to) if (this[index] == '\n') count++
    return count
}
