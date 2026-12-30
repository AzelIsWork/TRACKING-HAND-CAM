package id.pelacaktangan

import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    private val e = Engine()
    private var t = 1000L

    /** Putar gestur selama [ms] pada ~10 fps, seperti di HP kelas pemula. */
    private fun play(g: Gesture?, ms: Long, x: Float = .5f, y: Float = .5f, x2: Float = x, y2: Float = y): List<Command> {
        val out = mutableListOf<Command>(); val n = (ms / 100).toInt().coerceAtLeast(1)
        for (i in 1..n) {
            t += 100; val k = i / n.toFloat()
            val pinch = g == Gesture.PINCH || g == Gesture.OK
            out += e.update(t, g?.let { Hand(it, pinch, it == Gesture.POINT) }, x + (x2 - x) * k, y + (y2 - y) * k)
        }
        return out
    }
    private fun wake() { play(Gesture.PALM, 1500); assertTrue(e.active); play(Gesture.OTHER, 400) }

    @Test fun startsPausedAndIgnoresGestures() {
        assertEquals(emptyList<Command>(), play(Gesture.VICTORY, 2000) + play(Gesture.PINCH, 300) + play(Gesture.POINT, 300))
    }
    @Test fun palmTogglesOnceUntilReleased() {
        assertEquals(listOf(Command.Changed), play(Gesture.PALM, 5000)); assertTrue(e.active)
        play(Gesture.FIST, 400); play(Gesture.PALM, 1200); assertTrue(e.active); play(Gesture.PALM, 600); assertFalse(e.active)
    }
    @Test fun briefPalmDoesNothing() { play(Gesture.PALM, 600); play(Gesture.OTHER, 300); play(Gesture.PALM, 600); assertFalse(e.active) }

    @Test fun shortPinchTapsWhereItStarted() {
        wake(); play(Gesture.POINT, 1500, .5f, .5f)
        val c = play(Gesture.PINCH, 300) + play(Gesture.POINT, 300)
        assertEquals(1, c.size); val tap = c[0] as Command.Tap
        assertEquals(.5f, tap.x, .02f); assertEquals(.5f, tap.y, .02f)
    }
    @Test fun shortOkAlsoTaps() { wake(); play(Gesture.POINT, 500); assertTrue((play(Gesture.OK, 300) + play(Gesture.POINT, 200)).single() is Command.Tap) }
    @Test fun movedPinchSwipes() {
        wake(); play(Gesture.POINT, 500, .5f, .7f)
        val s = (play(Gesture.PINCH, 700, .5f, .7f, .5f, .35f) + play(Gesture.POINT, 200, .5f, .35f)).single() as Command.Swipe
        assertTrue("$s", s.y1 - s.y2 > .3f)
    }
    @Test fun heldPinchNeverGrabs() { wake(); play(Gesture.POINT, 500); assertTrue((play(Gesture.PINCH, 2000) + play(Gesture.POINT, 300)).isEmpty()) }
    @Test fun closingHandThroughPinchGrabsWithoutTapping() {
        wake(); play(Gesture.POINT, 500)
        val c = play(Gesture.PINCH, 200) + play(Gesture.FIST, 600); assertTrue("$c", c.first() is Command.GrabStart)
        val d = play(Gesture.PINCH, 100) + play(Gesture.OTHER, 200) + play(Gesture.PINCH, 100) + play(Gesture.OTHER, 300)
        assertTrue("$d", d.none { it is Command.Tap || it is Command.Swipe } && d.count { it is Command.GrabEnd } == 1)
    }
    @Test fun loosePinchNeedsTwoFrames() {
        wake(); play(Gesture.POINT, 500)
        fun loose() = Hand(Gesture.PINCH, true, false, false, firm = false)
        t += 100; val a = e.update(t, loose(), .5f, .5f) + play(Gesture.POINT, 300); assertTrue("$a", a.isEmpty())
        val b = (1..3).flatMap { t += 100; e.update(t, loose(), .5f, .5f) } + play(Gesture.POINT, 200); assertTrue("$b", b.single() is Command.Tap)
    }
    @Test fun fistGrabsWhereAimedWithoutJumping() {
        wake(); play(Gesture.POINT, 1000, .5f, .5f)
        val c = play(Gesture.FIST, 500, .54f, .56f) // pangkal telunjuk bergeser saat mengepal
        val a = c.first() as Command.GrabStart; assertEquals(.5f, a.x, .02f); assertEquals(.5f, a.y, .02f)
        assertTrue("$c", c.drop(1).all { it is Command.GrabMove && kotlin.math.abs(it.x - .5f) < .02f })
        // Salah baca sebagai jempol, dan hilang sekejap, tidak menjatuhkan benda.
        assertTrue((play(Gesture.THUMB_UP, 500, .54f, .56f) + play(null, 400) + play(Gesture.OTHER, 100, .54f, .56f) + play(Gesture.FIST, 300, .54f, .56f)).all { it is Command.GrabMove })
        assertTrue(play(Gesture.PALM, 1000, .54f, .56f).single() is Command.GrabEnd); assertTrue(e.active)
    }
    @Test fun fistWithoutAimingDoesNothing() { wake(); play(Gesture.OTHER, 1000); assertTrue(play(Gesture.FIST, 2000).isEmpty()) }
    @Test fun lostHandDropsGrab() { wake(); play(Gesture.POINT, 500); play(Gesture.FIST, 500); assertTrue(play(null, 1200).single() is Command.GrabEnd); assertFalse(e.grabbing) }
    @Test fun flickerAfterTapIsNotDoubleTap() {
        wake(); play(Gesture.POINT, 500)
        assertEquals(1, (play(Gesture.PINCH, 200) + play(Gesture.POINT, 100) + play(Gesture.PINCH, 100) + play(Gesture.POINT, 300)).size)
    }
    @Test fun lostHandCancelsPinch() { wake(); play(Gesture.PINCH, 300); assertTrue((play(null, 600) + play(Gesture.POINT, 300)).isEmpty()) }

    @Test fun okCyclesModesWithoutTapping() {
        wake()
        for (m in listOf(Mode.MEDIA, Mode.SLIDES, Mode.CURSOR)) {
            assertEquals(listOf(Command.Changed), play(Gesture.OK, 3000) + play(Gesture.OTHER, 400)); assertEquals(m, e.mode)
        }
    }
    @Test fun abortedOkIsNotLongPress() { wake(); assertTrue((play(Gesture.OK, 800) + play(Gesture.OTHER, 300)).isEmpty()) }

    @Test fun opensAppOnceAfterHold() {
        wake(); assertTrue(play(Gesture.VICTORY, 500).isEmpty())
        assertEquals(listOf(Command.OpenApp(0)), play(Gesture.VICTORY, 3000)); play(Gesture.OTHER, 300)
        assertEquals(listOf(Command.OpenApp(1)), play(Gesture.HORNS, 1200)); play(Gesture.OTHER, 300)
        assertEquals(listOf(Command.Listen), play(Gesture.CALL, 3000))
    }
    @Test fun thumbsPerMode() {
        wake(); assertEquals(listOf(Command.Back), play(Gesture.THUMB_UP, 1000)); play(Gesture.OTHER, 300)
        assertEquals(listOf(Command.Home), play(Gesture.THUMB_DOWN, 1000)); play(Gesture.OTHER, 300)
        play(Gesture.OK, 1500); play(Gesture.OTHER, 300)
        val v = play(Gesture.THUMB_UP, 2000); assertTrue("$v", v.size in 3..5 && v.all { it == Command.Volume(true) }); play(Gesture.OTHER, 300)
        assertEquals(listOf(Command.PlayPause), play(Gesture.PINCH, 1500)); play(Gesture.OTHER, 300)
        assertEquals(listOf(Command.NextTrack), play(Gesture.VICTORY, 1500)); play(Gesture.OTHER, 300)
        play(Gesture.OK, 1500); play(Gesture.OTHER, 300)
        assertEquals(listOf(Command.Slide(true)), play(Gesture.THUMB_UP, 1500)); play(Gesture.OTHER, 300)
        assertEquals(listOf(Command.Slide(false)), play(Gesture.THUMB_DOWN, 1500))
    }
    @Test fun oneFrameFlickerIsIgnored() {
        wake(); val c = mutableListOf<Command>()
        repeat(12) { c += play(Gesture.POINT, 200); c += play(Gesture.VICTORY, 100) }
        assertTrue("$c", c.isEmpty())
    }
    @Test fun cursorReachesCorners() {
        wake(); play(Gesture.POINT, 2500, .1f, .1f); assertEquals(0f, e.cursorX, .02f); assertEquals(0f, e.cursorY, .02f)
        play(Gesture.POINT, 2500, .9f, .9f); assertEquals(1f, e.cursorX, .02f); assertEquals(1f, e.cursorY, .02f)
    }
}
