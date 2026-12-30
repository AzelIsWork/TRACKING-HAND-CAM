package id.pelacaktangan

import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.PathMeasure
import android.graphics.Point
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [29])
class DraggerTest {
    private val sent = mutableListOf<Pair<StrokeDescription, GestureResultCallback>>()
    private val d = Dragger({ g, cb -> sent += g.getStroke(0) to cb; true }, { Point(720, 1600) })
    private fun done() { sent.last().second.onCompleted(null); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun ends(s: StrokeDescription): List<Float> { val m = PathMeasure(s.path, false); val a = FloatArray(2); val b = FloatArray(2); m.getPosTan(0f, a, null); m.getPosTan(m.length, b, null); return (a + b).toList() }

    @Test fun strokesConnectAndFinish() {
        d.start(100.4f, 200.6f); assertEquals(1, sent.size); assertTrue(sent[0].first.willContinue()); assertTrue(sent[0].first.duration >= 600)
        d.move(300.2f, 500.7f); assertEquals(1, sent.size) // menunggu potongan pertama selesai
        done(); d.move(400f, 5000f); done(); d.end(410f, 900f); done(); done()
        val moves = sent.map { it.first }.filter { PathMeasure(it.path, false).length > 0 }.map(::ends)
        assertEquals(listOf(100f, 201f, 300f, 501f), moves[0]); assertEquals(listOf(300f, 501f, 400f, 1598f), moves[1]); assertEquals(listOf(400f, 1598f, 410f, 900f), moves[2])
        assertFalse(sent.last().first.willContinue()); assertTrue(sent.dropLast(1).all { it.first.willContinue() })
        val n = sent.size; done(); assertEquals(n, sent.size); assertFalse(d.active)
    }
    @Test fun cancelledDragStops() { d.start(10f, 10f); sent.last().second.onCancelled(null); d.move(50f, 50f); assertEquals(1, sent.size); assertFalse(d.active) }
}
