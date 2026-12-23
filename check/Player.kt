package music

/** Plays a list of songs, one after the other. */
class Player(private val songs: List<String>) {
    private var index = 0

    val current: String?
        get() = songs.getOrNull(index)

    fun next(): Boolean {
        if (index + 1 >= songs.size) return false
        index++
        return true
    }

    fun shuffle(seed: Long = 42) =
        Player(songs.shuffled(Random(seed)))
}

fun main() {
    val player = Player(listOf("Dawn", "Rain", "Home"))
    do {
        println("Now playing: ${player.current}")
    } while (player.next())
}
