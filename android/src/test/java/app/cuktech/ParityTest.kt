package app.cuktech

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ParityTest {
    @Test fun liveAndSavedGapsAgreeWithRecorder() {
        val rec = Recording()
        val port = Port(9.0, 1.0)
        for (t in listOf(0L, 2000L, 7000L, 8000L, 14000L))
            rec.add(Row(t, t, port, port, null, interrupted = t == 8000L))
        val live = rec.rows.map { Point(it.time, it.one.v, it.two.v, it.interrupted, it) }
        val saved = app.cuktech.viewer.openRecording(rec, "Gaps").first()
        for (ms in listOf(1000.0, 2000.0, 4000.0, 7000.0, 7500.0, 10000.0)) {
            val gap = live.gapAt(ms, 0)
            val imported = saved.gapAt(ms)
            assertEquals(gap?.duration, imported?.duration)
            if (gap?.wh != null) assertEquals(gap.wh, imported!!.wh!!, 1e-9)
            else assertNull(imported?.wh)
        }
        assertNull(live.gapAt(4000.0, 2))
        assertEquals(.025, live.gapAt(4000.0, 0)!!.wh!!, 1e-9)
        assertEquals(7.0, rec.excluded, 1e-9)
        assertEquals(5.0, rec.seconds - rec.covered - rec.excluded, 1e-9)
    }

    @Test fun standbyKeepsPowerLossAndHidesEfficiency() {
        val off = Port(0.0, 0.0)
        val on = Port(5.0, 0.01)
        val standby = Row(0, 0, off, off, Port(15.0, 0.01))
        val rec = Recording().apply { add(standby) }
        val average = rec.rolling(0, 0)
        assertEquals("—%", liveEfficiencyText(standby, average))
        assertEquals("0.15 W", liveLossText(average))
        assertEquals("— W", liveLossText(null))
        val active = standby.copy(one = on)
        assertEquals("—%", liveEfficiencyText(active, null))
        val recent = 80.0 to 0.01
        assertEquals("—%", liveEfficiencyText(standby, recent))
        assertEquals("—%", liveEfficiencyText(null, recent))
        assertEquals("80.0%", liveEfficiencyText(active, recent))
        assertEquals("80.0%", liveEfficiencyText(standby.copy(two = on), recent))
    }

    @Test fun standbyIncludesSmallReadingsButRespectsMissingAndExpiredInput() {
        val off = Port(0.0, 0.0)
        val low = Row(0, 0, off, off, Port(5.0, 0.01))
        val r = Recording().apply { add(low) }
        assertEquals("0.05 W", liveLossText(r.rolling(0, 0)))
        assertNull(r.rolling(5000, 0))
        assertNull(r.rolling(1000, 1))
        r.add(low.copy(time = 1000, tick = 1000, input = null))
        assertNull(r.rolling(1000, 0))
        r.add(low.copy(time = 2000, tick = 2000, input = off))
        assertEquals("0.00 W", liveLossText(r.rolling(2000, 0)))
        r.add(low.copy(time = 3000, tick = 3000, one = Port(5.0, 0.01)))
        assertNull(r.rolling(3000, 0))
    }

    @Test fun previewPowerUsesTimeWeightsAndExcludesBreaks() {
        val rows = listOf(Point(0, 0.0, 4.0), Point(1000, 8.0, 4.0),
            Point(4000, 8.0, 0.0), Point(5000, 50.0, 50.0, true), Point(11000, 0.0, 0.0))
        assertEquals(7.0 to 2.5, averagePower(rows))
        assertNull(averagePower(rows.takeLast(2)))
        assertEquals(50.0, chartCeiling(0, 36.1, false), 0.0)
    }

    @Test fun scaleAndEfficiency() {
        assertEquals(5.0, chartCeiling(0,0.0,true),0.0)
        assertTrue(chartCeiling(0,32.0,true) > 32)
        assertEquals(1.0, chartCeiling(0,0.0,false),0.0)
        assertEquals(0.001, chartCeiling(1,0.0,true),0.0)
        assertNull(sessionEfficiency(0.00049,0.0))
        assertEquals(0.0, sessionEfficiency(0.0005,0.0)!!,0.0)
        assertEquals(90.0, sessionEfficiency(1.0,0.9)!!,0.0001)
    }

    @Test fun sparsePreview() {
        val a = PreviewPoint(0f,1f,0f,false)
        val b = a.copy(x=1f)
        assertTrue(previewGaps(listOf(a,b)).isEmpty())
        assertTrue(previewGaps(listOf(a,a.copy(gap=true))).isEmpty())
        assertEquals(listOf(0f..1f),previewGaps(listOf(a,b.copy(gap=true))))
    }

    @Test fun cancelAndComplete() {
        val recording = Recording()
        repeat(300) { i ->
            val t = i * 1000L
            recording.add(Row(t,t,Port(5.0,1.0),Port(0.0,0.0),null))
        }
        val export = CsvTransfer(true)
        val out = StringBuilder()
        assertThrows(CancellationException::class.java) {
            recording.writeCsv(out) {
                if (it >= 128) export.cancel()
                export.check(it.toLong(),300)
            }
        }
        assertEquals(129,out.count { it == '\n' })
        val success = CsvTransfer(true)
        val full = StringBuilder()
        recording.writeCsv(full) { success.check(it.toLong(),300) }
        success.complete()
        success.cancel()
        assertFalse(success.cancelled)
        assertEquals(1f,success.fraction)
        assertEquals(recording.csv(),full.toString())
        val input = CsvTransfer(false)
        input.check(10,-1)
        assertNull(input.fraction)
        input.cancel()
        assertThrows(CancellationException::class.java) { input.complete() }
    }
}
