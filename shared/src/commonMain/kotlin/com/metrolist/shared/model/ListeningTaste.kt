package com.metrolist.shared.model

import kotlin.math.abs
import kotlin.math.pow

/** One play from the history, as far as taste is concerned. */
data class TastePlay(
    val songId: String,
    val artists: List<String>,
    val ageDays: Double,
    /** Hours between this play's time of day and the current one, 0..12. */
    val hoursApart: Int,
    val playTimeMs: Long,
    /** Length of the song in seconds, or a negative value when unknown. */
    val durationSec: Int,
)

private const val HALF_LIFE_DAYS = 21.0
private const val SKIP_MS = 30_000L
private const val FRESH_PLAYS = 80
private const val PULL = 12.0

/**
 * What the listener likes, learned from the history: recent plays weigh more, skipped songs count
 * against their artists, and plays made around this hour of the day weigh a little more.
 */
class ListeningTaste(plays: List<TastePlay>) {
    private val artists = HashMap<String, Double>()
    private val recent = HashSet<String>()

    /** The ids of the songs played most and latest, best first. */
    val favorites: List<String>

    init {
        val songs = HashMap<String, Double>()
        plays.forEachIndexed { index, play ->
            if (index < FRESH_PLAYS) recent.add(play.songId)
            val skipped = play.playTimeMs in 1 until SKIP_MS &&
                play.durationSec > 0 && play.playTimeMs < play.durationSec * 400L
            val weight = 0.5.pow(play.ageDays.coerceAtLeast(0.0) / HALF_LIFE_DAYS) *
                when {
                    skipped -> -0.6
                    abs(play.hoursApart) <= 2 -> 1.3
                    else -> 1.0
                }
            play.artists.forEach { name ->
                val key = name.trim().lowercase()
                artists[key] = (artists[key] ?: 0.0) + weight
            }
            songs[play.songId] = (songs[play.songId] ?: 0.0) + weight
        }
        favorites = songs.entries
            .filter { it.value > 0 }
            .sortedByDescending { it.value }
            .take(12)
            .map { it.key }
    }

    /**
     * Orders suggestions: the source's own order still counts, favorite artists move up, what was
     * just heard is left for later, and one artist does not play twice in a row when avoidable.
     */
    fun arrange(songs: List<SongItem>): List<SongItem> {
        val top = artists.values.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val waiting = songs
            .mapIndexed { place, song ->
                val liking = song.artists
                    .mapNotNull { artists[it.name.trim().lowercase()] }
                    .maxOrNull()
                    ?.let { (it / top).coerceIn(-1.0, 1.0) * PULL }
                    ?: 0.0
                val penalty = if (song.id in recent) 1_000.0 else 0.0
                song to liking - place - penalty
            }
            .sortedByDescending { it.second }
            .mapTo(mutableListOf()) { it.first }
        val arranged = ArrayList<SongItem>(waiting.size)
        while (waiting.isNotEmpty()) {
            val last = arranged.lastOrNull()?.artists?.firstOrNull()?.name
            val at = waiting.indexOfFirst { it.artists.firstOrNull()?.name != last }.coerceAtLeast(0)
            arranged.add(waiting.removeAt(at))
        }
        return arranged
    }
}

/** Deals two songs of [near] for each one of [liked], leaving out repeats. */
fun blendRadios(near: List<SongItem>, liked: List<SongItem>): List<SongItem> {
    val pairs = near.chunked(2)
    return (0 until maxOf(pairs.size, liked.size))
        .flatMap { pairs.getOrNull(it).orEmpty() + listOfNotNull(liked.getOrNull(it)) }
        .distinctBy(SongItem::id)
}
