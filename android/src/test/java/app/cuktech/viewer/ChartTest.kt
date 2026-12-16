package app.cuktech.viewer

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ChartTest {
    @Test
    fun independentLimits() {
        val band = Band(Metric.VOLTAGE, 20.0, 25.0, GraphScale(20.0, 25.0, 0, 0))
        val a = TraceAxis(band, 19.0, 25.2, 6, false)
        val draft = automaticAxes()
        assertNull(draft.limits(a))
        draft[0] = "15"
        assertEquals(AxisLimits(15.0, 25.2), draft.limits(a))
        assertTrue(draft.limits(TraceAxis(band, 1.0, 3.0, 6, false))!!.valid())
        draft[0] = ""
        draft[1] = "21"
        assertEquals(AxisLimits(19.0, 21.0), draft.limits(a))
        draft[0] = "22"
        assertFalse(draft.limits(a)!!.valid())
        assertEquals("24.1235", displayNumber(24.12345678))
        assertNotEquals("0", displayNumber(1.2e-9))
        assertEquals("0", displayNumber(0.0))
    }

    @Test
    fun scalesUseCorrectExtremes() {
        val random = Random(12)
        for (i in 0..50) {
            val n = if (i == 0) 65535 else random.nextInt(251, 8600)
            val data =
                DoubleArray(n) { j ->
                    when (i % 4) {
                        0 -> random.nextDouble()
                        1 -> random.nextInt(48).toDouble()
                        2 -> -j.toDouble()
                        else -> if (j % 2 == 0) j.toDouble() else n - j.toDouble()
                    }
                }
            val ref = data.sortedArray()
            val limit = n / 50
            data.sortTails(limit)
            for (j in 0..limit) {
                assertEquals(ref[j], data[j], 0.0)
                assertEquals(ref[n - 1 - j], data[n - 1 - j], 0.0)
            }
        }
    }

    @Test
    fun timelineAndAllTraces() {
        val d = readGraph(javaClass.getResourceAsStream("/mac.csv")!!.reader(), "test")
        val focus = d.section(.8, .3)
        assertEquals(.5, focus.width / d.full.width, 1e-6)
        assertEquals(.3, focus.start / d.full.width, 1e-6)
        for (mask in 1..ALL_TRACES) {
            for (m in tileOrder) assertTrue(toggleTrace(mask, m) in 1..ALL_TRACES)
            val v = d.visible(focus)
            val bands = d.bands(v, mask)
            assertEquals(Integer.bitCount(mask), bands.items.size)
            for (band in bands.items) for (full in listOf(false, true)) {
                val axis = band.axis(mask, full, 7)
                assertTrue(axis.step > 0)
                assertEquals(8, axis.labels.distinct().size)
                for (i in v) {
                    val value = d.rows[i].values[band.metric.column]
                    if (full || axis.side(value) == 0) assertTrue(value in axis.bottom..axis.top)
                    assertTrue(axis.y(value) in 0f..1f)
                }
            }
        }
        assertEquals(d.full, d.section(-1.0, 2.0))
        assertEquals(d.minSpan, d.section(.4, .4).width, 1e-6)
    }

    @Test
    fun visiblePeaksAndOffscaleCounts() {
        val rows =
            List(4376) { i ->
                val v = if (i >= 4373) .003 else (14666 + i % 27) / 1000.0
                Reading(i * 1000L, emptyList(), doubleArrayOf(v, v, v, 1.0, i * .004, i * .00028))
            }
        val g = GraphData("test", rows)
        val bands = g.bands(rows.indices, DEFAULT_TRACES)
        assertEquals(3, bands.clipped)
        val v = bands.items.first()
        val a = v.axis(DEFAULT_TRACES, false, 8)
        assertTrue(a.top-a.bottom >= .5)
        assertTrue(a.bottom <= 14.666 && a.top >= 14.692)
        assertEquals(1, a.side(.003))
        assertEquals(0, v.axis(DEFAULT_TRACES, true, 8).side(.003))
        val keep = mutableListOf<Int>()
        g.traceIndices(rows.indices, g.full, 0, 58f) { keep.add(it) }
        assertEquals(4375, keep.last())
        assertTrue(keep.zipWithNext().all { (x, y) -> x < y })
        fun bin(i: Int) = (g.full.fraction(rows[i].ms) * 58f).toInt()
        for ((_, indices) in rows.indices.groupBy(::bin)) {
            val actual = keep.filter { it in indices }
            assertEquals(
                indices.maxOf { rows[it].values[0] },
                actual.maxOf { rows[it].values[0] },
                0.0,
            )
            assertEquals(
                indices.minOf { rows[it].values[0] },
                actual.minOf { rows[it].values[0] },
                0.0,
            )
        }
    }
}
