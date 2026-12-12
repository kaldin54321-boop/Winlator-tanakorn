package com.winlator.store.xbox

/** One game from the Microsoft Store catalog, with how this account can play it. */
data class XboxGame(
    val id: String,
    val title: String,
    val heroUrl: String? = null,
    val posterUrl: String? = null,
    val publisher: String = "",
    val developer: String = "",
    val description: String = "",
    val sizeBytes: Long = 0L,
    val market: String = "US",
    /** "owned", "gamepass" or "" (neither). */
    val access: String = "",
    /** Has a PC (MSIXVC) package that can be installed. */
    val pc: Boolean = true,
    /** Can be streamed with Xbox Cloud Gaming on this account. */
    val cloud: Boolean = false,
    /** The product that streams when it is not this one (the console edition of a PC game). */
    val cloudId: String? = null,
) {
    val owned get() = access == "owned"
    val gamePass get() = access == "gamepass"
    val storeUrl get() = "https://www.xbox.com/games/store/$id"
}

/**
 * One card per game: Microsoft lists a game's console and PC editions as separate products, so a
 * cloud-only product whose title matches a PC game is folded into it.
 */
internal fun mergeEditions(games: List<XboxGame>): List<XboxGame> {
    fun key(title: String) = title.lowercase().replace(Regex("[^a-z0-9]+"), "")
    val cloudOnly = games.filter { !it.pc && it.cloud }.groupBy { key(it.title) }
    val folded = HashSet<String>()
    val merged = games.mapNotNull { game ->
        when {
            !game.pc -> game
            game.cloud -> game
            else -> cloudOnly[key(game.title)]?.firstOrNull()?.let { console ->
                folded.add(console.id)
                game.copy(cloud = true, cloudId = console.id)
            } ?: game
        }
    }
    return merged.filter { it.id !in folded }
}
