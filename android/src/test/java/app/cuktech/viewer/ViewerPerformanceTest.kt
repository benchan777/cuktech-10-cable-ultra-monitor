package app.cuktech.viewer

import app.cuktech.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.system.measureNanoTime

class ViewerPerformanceTest {
    @Test fun reusedBufferIgnoresOldTailAndMissingValues() {
        val rows = List(3000) { i ->
            val x = if (i % 5 == 0) Double.NaN else (i % 41).toDouble()
            Reading(i * 1000L, emptyList(), doubleArrayOf(x, x, x, x, x, x))
        }
        val data = GraphData("test", rows)
        data.allBands
        for (range in listOf(21..1820, 47..800, 0..3, 0..0)) {
            val sorted = range.map { rows[it].values[0] }.filter { it.isFinite() }.sorted()
            val band = data.bands(range, 1).items.single()
            if (sorted.isEmpty()) assertEquals(1.0, band.high, 0.0)
            else assertEquals(graphScale(sorted.toDoubleArray()), band.focus)
        }
    }

    @Test fun recordingSizes() {
        for (n in listOf(3600, 30000, 100000)) {
            val rec = Recording()
            val idle = Port(0.0, 0.0)
            repeat(n) { i ->
                rec.rows.add(Row(i*1000L, i*1000L, Port(12.0, 1.7 + i%7*.01), idle, null, wh1=i*.005))
            }
            val start = System.nanoTime()
            val profiles = openRecording(rec, "synthetic")
            val open = System.nanoTime() - start
            val data = profiles[0]
            assertEquals(n, data.rows.size)
            assertTrue(profiles.all { it.samples === data.samples && it.workspace === data.workspace })
            assertEquals(6, data.workspace.bySource.size)
            val scratch = data.workspace.scratch
            val firstOutput = profiles[1].allBands.items.first { it.metric.column == 2 }
            assertEquals(data.allBands.items.first { it.metric.column == 0 }.focus, firstOutput.focus)
            assertSame(scratch, profiles[1].workspace.scratch)
            assertEquals(1, data.activePorts())
            val pan = measureNanoTime {
                repeat(10) { offset ->
                    val range = offset until (offset + n*4/5)
                    val bands = data.sharedPower(data.bands(range, 7), range)
                    assertTrue(bands.items.all { it.high >= 21.0 })
                    assertEquals(0, bands.clipped)
                }
            }
            assertSame(scratch, data.workspace.scratch)
            var comparisons = 0
            val points = rec.rows.windowPoints((n - 60)*1000L, true, { comparisons++; it.time }) {
                Point(it.time, it.one.w, null, false)
            }
            assertEquals(60, points.size)
            assertTrue(comparisons <= 18)
            var count = 0
            data.traceIndices(data.rows.indices, data.full, 0, 500f) { count++ }
            assertTrue(count <= 4 * 501)
            println("samples=$n openMs=${open/1e6} panMs=${pan/1e7} vertices=$count")
        }
    }
}
