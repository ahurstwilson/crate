package app.crate.feature.sampler

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keys, chord shapes and the piano (16 Dec). */
class KeysTest {
    @Test fun theFirstChordIsUnchanged() {
        for (d in -10..10) assertArrayEquals(intArrayOf(d, d + 2, d + 4), Notes.chord(d))
        for (d in -10..10) assertArrayEquals(Notes.chord(d), Notes.chord(d, 0))
    }

    @Test fun everyChordShapeStaysInTheNoteSet() {
        for (minor in listOf(false, true)) for (home in 0 until 12) {
            val set = Notes.noteSet(home, minor)
            for (shape in Notes.SHAPES.indices) for (d in -14..14) for (n in Notes.chord(d, shape)) {
                assertTrue(set[Math.floorMod(home + Notes.semitones(n, minor), 12)])
            }
        }
    }

    @Test fun chordShapesHaveTheirSizes() {
        assertEquals(listOf(3, 4, 3, 2), Notes.SHAPES.indices.map { Notes.chord(0, it).size })
        assertTrue(Notes.SHAPES.all { it.second.size <= Notes.MAX_CHORD })
        // "Open" spreads over more than an octave.
        assertTrue(Notes.semitones(Notes.chord(0, 2).last(), false) > 12)
        // A shape number from a newer file falls back safely (to the last shape).
        assertEquals(2, Notes.chord(0, 99).size)
    }

    @Test fun noteSetHasSevenNotes() {
        val c = Notes.noteSet(0, false)
        assertEquals(7, c.count { it })
        assertFalse(c[1]); assertTrue(c[4])                 // bright: E is in, C# isn't
        assertTrue(Notes.noteSet(9, true).contentEquals(c)) // the dark set on A shares its notes
    }

    @Test fun namesAndBlackKeys() {
        assertEquals("C", Notes.noteName(0)); assertEquals("F#", Notes.noteName(6)); assertEquals("B", Notes.noteName(-1))
        assertEquals(listOf(1, 3, 6, 8, 10), (0 until 12).filter { Notes.isBlack(it) })
    }

    @Test fun homeNoteFollowsThePickThenTheSlice() {
        assertEquals(7, Notes.home(sliceKey = 2, target = 19))  // a pick (G, dark) wins
        assertEquals(2, Notes.home(sliceKey = 14, target = -1)) // else the slice's own
        assertEquals(-1, Notes.home(sliceKey = -1, target = 5)) // not known: the slice's note isn't
        assertEquals(19, Notes.keyOf(7, true))
        assertEquals(11, Notes.keyOf(-1, false))
    }

    @Test fun pickingAHomeNoteMovesTheShortWay() {
        assertEquals(2, Notes.move(0, 2)); assertEquals(-1, Notes.move(0, 11)); assertEquals(-6, Notes.move(0, 6))
        // A picked home note plays the slice's root on it: every pad moves by the same amount.
        val slice = 3 // a D# slice, bright
        val pick = Notes.keyOf(0, false)
        val moved = (0..10).map { Notes.pitch(it, slice, pick) - Notes.pitch(it, slice, -1) }.toSet()
        assertEquals(setOf(-3), moved)
    }

    @Test fun pianoPlacesNotesFromTheHomeNote() {
        assertEquals(9, Notes.pianoKey(9, 0))
        assertEquals(21, Notes.pianoKey(9, 12))
        assertEquals(1, Notes.pianoKey(9, 16)) // past the top, it wraps round
        assertEquals(23, Notes.pianoKey(0, -1)) // just below home: the top B
    }

    @Test fun kitRemembersAPickedHomeNote() {
        val k = Kit(matchKey = 4, homePicked = true)
        val back = Kit.fromData(k.toJson().toString())
        assertEquals(4, back.matchKey)
        assertTrue(back.homePicked)
        // Older kits, and kits following a record, open as before.
        assertFalse(Kit.fromData("{}").homePicked)
        assertFalse(Kit.fromData(Kit(matchKey = 21, matchName = "A – B").toJson().toString()).homePicked)
        assertFalse(Kit().toJson().has("homePicked"))
    }
}
