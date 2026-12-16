package app.crate.feature.records

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TempoMathTest {
    @Test fun tapTempoFindsTheBpm() {
        val t = TapTempo()
        // 120 BPM = 500 ms a beat, with ±15 ms of human wobble.
        val wobble = listOf(0, 12, -8, 15, -14, 5, -3, 9, -11, 2, 7, -6)
        wobble.forEachIndexed { i, w -> t.tap(10_000L + i * 500L + w) }
        val bpm = t.bpm()!!
        assertTrue("got $bpm", abs(bpm - 120) < 0.8)
        assertTrue(t.spread()!! < 2.0)
    }

    @Test fun tapTempoNeedsFourTapsAndRestartsAfterAPause() {
        val t = TapTempo()
        repeat(3) { t.tap(1000L + it * 500) }
        assertNull(t.bpm())
        t.tap(10_000) // long pause: starts again
        assertEquals(1, t.count)
    }

    @Test fun rangesAndPercent() {
        assertEquals(8, rangeFor(3.4))
        assertEquals(8, rangeFor(-8.0))
        assertEquals(16, rangeFor(8.1))
        assertEquals(24, rangeFor(-20.0))
        assertNull(rangeFor(30.0))
        assertEquals("+3.4%", pct(3.41))
        assertEquals("−1.7%", pct(-1.68))
        assertEquals("0%", pct(0.01))
    }

    @Test fun semitonesForAPitchChange() {
        assertEquals(0.58, semitones(3.4), 0.01)
        assertEquals(12.0, semitones(100.0), 1e-9)
    }

    @Test fun matchFromThePlan() {
        // Plan mock-up: deck 1 at 122.0 and 0%, deck 2 at 118.0 → about +3.4%.
        val m = PitchGuide.matches(122.0, 0.0, 118.0, Speed.S33).first()
        assertEquals(3.39, m.percent, 0.01)
        assertEquals(8, m.range)
        assertEquals(Match.Timing.SAME, m.timing)
        assertFalse(m.speedChanged)
    }

    @Test fun matchCorrectsForAPitchedPlayingDeck() {
        // Deck 1 at 120 pitched +2% sounds like 122.4.
        val m = PitchGuide.matches(120.0, 2.0, 120.0, null).first()
        assertEquals(2.0, m.percent, 1e-9)
    }

    @Test fun halfTimeIsOfferedInsteadOfAHugeChange() {
        val options = PitchGuide.matches(140.0, 0.0, 72.0, null)
        assertEquals(94.4, options.first().percent, 0.1) // the plain match is useless
        assertNull(options.first().range)
        val half = options.first { it.timing == Match.Timing.HALF }
        assertEquals(-2.8, half.percent, 0.1)
    }

    @Test fun fortyFiveAtThirtyThreeTrick() {
        // A 45 at 160 BPM against 120: play it at 33 (×0.741 → 118.5), then +1.25%.
        val options = PitchGuide.matches(120.0, 0.0, 160.0, Speed.S45)
        val trick = options.first { it.speedChanged }
        assertEquals(Speed.S33, trick.speed)
        assertEquals(1.25, trick.percent, 0.01)
        assertEquals(8, trick.range)
    }

    @Test fun meetHalfwayMovesBothAboutTheSame() {
        val (a, b) = PitchGuide.meetHalfway(122.0, 118.0)
        assertEquals(-1.65, a, 0.02)
        assertEquals(1.68, b, 0.02)
        assertEquals(122 * (1 + a / 100), 118 * (1 + b / 100), 1e-6)
    }

    @Test fun faderWordsReadPlainly() {
        assertEquals("right at the middle (the click)", faderWords(0.01))
        assertEquals("about half way from the middle towards +", faderWords(0.42))
        assertEquals("about a quarter of the way from the middle towards −", faderWords(-0.25))
    }

    @Test fun suggestionsAreClosestFirst() {
        val bpms = listOf("a" to 124.0, "b" to 140.0, "c" to 121.0, "d" to 61.0, "e" to 0.0)
        val s = suggestNext(122.0, bpms, { it.second }, { null })
        // d (61) matches exactly at half time, so it beats a (124, −1.6%); b needs the ±16 range.
        assertEquals(listOf("c", "d", "a", "b"), s.map { it.item.first })
        assertEquals(Match.Timing.HALF, s[1].match.timing)
    }

    @Test fun trainerScores() {
        assertEquals(100, TrainerScore.points(0.0))
        assertEquals(80, TrainerScore.points(0.5))
        assertEquals(0, TrainerScore.points(5.0))
        assertNotNull(PitchGuide.secondsPerBeatSlip(0.5))
        assertEquals(120.0, PitchGuide.secondsPerBeatSlip(0.5)!!, 1e-9)
    }
}

class DiscogsParseTest {
    private val item = JSONObject(
        """
        {"id": 123, "instance_id": 999, "date_added": "2024-01-02T03:04:05-08:00",
         "basic_information": {"id": 123, "title": "Disco LP", "year": 1979,
           "artists": [{"name": "Someone (2)", "anv": "", "join": "&"}, {"name": "Other", "anv": "", "join": ""}],
           "labels": [{"name": "Label (3)", "catno": "LBL 001"}],
           "formats": [{"name": "Vinyl", "qty": "1", "descriptions": ["LP", "Album", "33 ⅓ RPM"]}]}}
        """,
    )

    @Test fun collectionItem() {
        val r = DiscogsParse.collectionItem(item)
        assertEquals(999L, r.instanceId)
        assertEquals(123L, r.releaseId)
        assertEquals("Someone & Other", r.artist)
        assertEquals("Disco LP", r.title)
        assertEquals("Label", r.label)
        assertEquals(Speed.S33, r.speed)
        assertEquals("Vinyl, LP, Album, 33 ⅓ RPM", r.format)
    }

    @Test fun covers() {
        // From the collection list (Discogs' "no picture" placeholder counts as none).
        val with = JSONObject(item.toString()).apply { getJSONObject("basic_information").put("cover_image", "https://i.discogs.com/abc/cover.jpeg") }
        assertEquals("https://i.discogs.com/abc/cover.jpeg", DiscogsParse.collectionItem(with).coverUrl)
        assertEquals("", DiscogsParse.collectionItem(item).coverUrl)
        assertEquals("", DiscogsParse.coverFrom("https://st.discogs.com/images/spacer.gif"))
        // From a release: the primary picture, else the first.
        val rel = JSONObject("""{"images": [{"type": "secondary", "uri": "https://i.discogs.com/2.jpeg"}, {"type": "primary", "uri": "https://i.discogs.com/1.jpeg"}]}""")
        assertEquals("https://i.discogs.com/1.jpeg", DiscogsParse.releaseCover(rel))
        assertEquals("", DiscogsParse.releaseCover(JSONObject("{}")))
        // Kept with the record; records without one save as before.
        val r = DiscogsParse.collectionItem(with)
        assertEquals(r.coverUrl, Record.fromJson(JSONObject(r.toJson().toString())).coverUrl)
        assertFalse(DiscogsParse.collectionItem(item).toJson().has("coverUrl"))
    }

    @Test fun speeds() {
        assertEquals(Speed.S45, DiscogsParse.speedFrom(listOf("12\"", "45 RPM")))
        assertNull(DiscogsParse.speedFrom(listOf("33 ⅓ RPM", "45 RPM")))
        assertNull(DiscogsParse.speedFrom(listOf("LP")))
    }

    private val release = JSONObject(
        """
        {"tracklist": [
          {"position": "", "type_": "heading", "title": "Side One"},
          {"position": "A1", "type_": "track", "title": "Boogie", "duration": "6:12"},
          {"position": "A2", "type_": "index", "title": "Medley", "sub_tracks": [
             {"position": "A2a", "type_": "track", "title": "Part 1"},
             {"position": "A2b", "type_": "track", "title": "Part 2"}]},
          {"position": "B1", "type_": "track", "title": "Slow One", "artists": [{"name": "Guest", "join": ""}]}
        ]}
        """,
    )

    @Test fun tracksSkipHeadingsAndExpandMedleys() {
        val tracks = DiscogsParse.tracks(release)
        assertEquals(listOf("A1", "A2a", "A2b", "B1"), tracks.map { it.position })
        assertEquals(listOf("A", "A", "A", "B"), tracks.map { it.side })
        assertEquals("Guest", tracks[3].artist)
    }

    @Test fun reimportKeepsBpms() {
        val r = DiscogsParse.collectionItem(item)
        DiscogsParse.mergeTracks(r, DiscogsParse.tracks(release))
        r.tracks[0].bpm = 122.0
        r.tracks[0].bpmTaps = 12
        r.tracks[3].speed = Speed.S45
        // A made-up track with a BPM that Discogs later drops is kept too.
        r.tracks.add(Track("C9", "Gone", bpm = 100.0))
        DiscogsParse.mergeTracks(r, DiscogsParse.tracks(release))
        assertEquals(122.0, r.tracks.first { it.position == "A1" }.bpm, 0.0)
        assertEquals(12, r.tracks.first { it.position == "A1" }.bpmTaps)
        assertEquals(Speed.S45, r.tracks.first { it.position == "B1" }.speed)
        assertTrue(r.tracks.any { it.title == "Gone" })
        assertEquals(5, r.tracks.size)
    }

    @Test fun collectionRoundTrip() {
        val r = DiscogsParse.collectionItem(item)
        DiscogsParse.mergeTracks(r, DiscogsParse.tracks(release))
        r.tracks[1].bpm = 118.5
        val c = Collection(discogsUser = "x", records = mutableListOf(r))
        c.trainer.add(TrainerRound(1, "a", "b", 2.0, 2.2, 0.24, 90))
        val back = Collection.fromJson(JSONObject(c.toJson().toString()))
        assertEquals(1, back.records.size)
        assertEquals(118.5, back.records[0].tracks[1].bpm, 0.0)
        assertEquals(Speed.S33, back.records[0].speed)
        assertTrue(back.records[0].tracklistLoaded)
        assertEquals(90, back.trainer[0].points)
    }
}
