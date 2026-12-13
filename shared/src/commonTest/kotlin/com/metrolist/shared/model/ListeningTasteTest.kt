package com.metrolist.shared.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ListeningTasteTest {
    private fun song(id: String, artist: String) =
        SongItem(id = id, title = id, thumbnail = null, artists = listOf(ArtistTiny(id = artist, name = artist)), album = null)

    private fun play(id: String, artist: String, playTimeMs: Long) =
        TastePlay(id, listOf(artist), ageDays = 1.0, hoursApart = 6, playTimeMs = playTimeMs, durationSec = 200)

    @Test
    fun favoriteArtistsMoveUpAndSkippedOnesMoveDown() {
        val taste = ListeningTaste(listOf(play("a", "liked", 190_000), play("b", "skipped", 5_000)))

        val arranged = taste.arrange(listOf(song("x", "skipped"), song("y", "other"), song("z", "liked")))

        assertEquals(listOf("z", "y", "x"), arranged.map { it.id })
        assertEquals(listOf("a"), taste.favorites)
    }
}
