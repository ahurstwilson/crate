package app.crate.feature.records

import org.json.JSONObject

/** What an online lookup found for one track. */
data class Found(val source: String, val artist: String, val title: String, val bpm: Double, val key: Int)

/**
 * Picking the right result from Deezer and GetSongBPM answers. No network or Android here,
 * so it can be tested.
 */
object LookupMatch {
    /** The title as it is, then without bracketed bits like "(12" Version)". */
    fun titleTries(title: String): List<String> {
        val plain = title.replace(Regex("\\s*[(\\[].*?[)\\]]"), "").trim()
        return listOf(title, plain).filter { it.isNotBlank() }.distinct()
    }

    fun normal(s: String?): String =
        (s ?: "").lowercase().replace(Regex("[(\\[].*?[)\\]]"), " ").replace("&", " and ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().removePrefix("the ").trim()

    fun sameArtist(a: String, b: String?): Boolean {
        val x = normal(a)
        val y = normal(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        // "Chic" in "Chic feat. Someone" is fine; very short names must match exactly.
        return minOf(x.length, y.length) >= 4 && (x.contains(y) || y.contains(x))
    }

    fun sameTitle(a: String, b: String?): Boolean {
        val x = normal(a)
        val y = normal(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.startsWith("$y ") || y.startsWith("$x "))
    }

    /** The matching hit in a Deezer search answer, or null. */
    fun deezerHit(answer: JSONObject, artist: String, title: String): JSONObject? =
        answer.optJSONArray("data").objects()
            .firstOrNull { sameArtist(artist, it.optJSONObject("artist")?.optString("name")) && sameTitle(title, it.optString("title")) }

    /** The matching hit in a GetSongBPM search answer ("search" is an object with "error" when nothing matched). */
    fun getSongHit(answer: JSONObject, artist: String, title: String): JSONObject? =
        answer.optJSONArray("search").objects()
            .firstOrNull { sameArtist(artist, it.optJSONObject("artist")?.optString("name")) && sameTitle(title, it.optString("title")) }

    /** BPM and key from a GetSongBPM song (from a search hit, or the "song" of a song answer). */
    fun getSongFound(song: JSONObject, artist: String): Found = Found(
        "GetSongBPM",
        song.optJSONObject("artist")?.optString("name")?.ifBlank { null } ?: artist,
        song.optString("title"),
        song.optString("tempo").toDoubleOrNull()?.takeIf { it in 30.0..300.0 } ?: 0.0,
        Keys.parse(song.optString("key_of")),
    )
}
