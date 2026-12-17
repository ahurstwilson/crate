package app.crate.feature.sampler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PadSlidesTest {
    private class Log : PadSlides.Out {
        val events = mutableListOf<String>()
        override fun down(pad: Int) { events += "down $pad" }
        override fun up(pad: Int) { events += "up $pad" }
    }

    @Test fun slidingLetsGoOfTheOldNoteAndPlaysTheNew() {
        val s = PadSlides(); val log = Log()
        s.land(0, 0, log)
        assertFalse(s.move(0, 0, log))          // still on the same pad: nothing happens
        assertTrue(s.move(0, 1, log))
        s.move(0, 2, log)
        s.move(0, 1, log)                       // and back down again
        s.lift(0, log)
        assertEquals(listOf("down 0", "up 0", "down 1", "up 1", "down 2", "up 2", "down 1", "up 1"), log.events)
        assertFalse(s.isHeld(1))
    }

    @Test fun twoFingersSlideOnTheirOwn() {
        val s = PadSlides(); val log = Log()
        s.land(0, 0, log)
        s.land(1, 12, log)
        s.move(0, 1, log)
        s.move(1, 13, log)
        s.lift(0, log)
        assertTrue(s.isHeld(13))
        s.lift(1, log)
        assertEquals(listOf("down 0", "down 12", "up 0", "down 1", "up 12", "down 13", "up 1", "up 13"), log.events)
    }

    @Test fun aPadAnotherFingerHoldsIsNotLetGoOrPlayedAgain() {
        val s = PadSlides(); val log = Log()
        s.land(0, 5, log)
        s.land(1, 6, log)
        s.move(1, 5, log)                       // slides onto the pad finger 0 holds
        s.move(1, 4, log)                       // and off again: pad 5 keeps playing
        assertTrue(s.isHeld(5))
        assertEquals(listOf("down 5", "down 6", "up 6", "down 4"), log.events)
    }

    @Test fun offTheGridLetsGoAndComingBackPlays() {
        val s = PadSlides(); val log = Log()
        s.land(0, 3, log)
        s.move(0, -1, log)
        assertEquals(-1, s.padOf(0))
        s.move(0, 7, log)
        s.liftAll(log)
        assertEquals(listOf("down 3", "up 3", "down 7", "up 7"), log.events)
    }

    @Test fun landingOffTheGridThenSlidingOnPlays() {
        val s = PadSlides(); val log = Log()
        s.land(0, -1, log)
        s.move(0, 2, log)
        s.lift(0, log)
        assertEquals(listOf("down 2", "up 2"), log.events)
    }
}
