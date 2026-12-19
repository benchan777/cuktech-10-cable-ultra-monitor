package app.cuktech.viewer

import java.io.StringWriter
import org.junit.Assert.*
import org.junit.Test

class GraphTest {
    @Test fun inspectIntervalsWithoutInventingSamples() {
        val values = DoubleArray(20)
        val data = GraphData("test", listOf(
            Reading(0, emptyList(), values),
            Reading(2000, emptyList(), values),
            Reading(7000, emptyList(), values.copyOf().apply { this[16] = .01; this[17] = .02 }, estimated = true),
            Reading(8000, emptyList(), values, gap = true),
            Reading(8001, emptyList(), values, gap = true)
        ))
        assertNull(data.gapAt(1000.0))
        assertNull(data.gapAt(2000.0))
        assertEquals(.03, data.gapAt(3000.0)!!.wh!!, 1e-9)
        assertNull(data.gapAt(7000.0))
        assertNull(data.gapAt(7100.0)!!.wh)
        assertNull(data.gapAt(8000.5))
    }

    val header = "Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)"

    fun graph(vararg times: Long) =
        readGraph(
            (header + "\n" + times.joinToString("\r\n") { "5,1,5,5,0,0," + it }).reader(),
            "Test",
        )

    @Test
    fun timeReadouts() {
        assertEquals("0s", graphDuration(0))
        assertEquals("59s", graphDuration(59))
        assertEquals("1m 0s", graphDuration(60))
        assertEquals("4m 34s", graphDuration(274))
        assertEquals("1h 8m 51s", graphDuration(4131))
        assertEquals("25h 0m 0s", graphDuration(90000))
        val one = graph(8500)
        assertEquals(VisibleTimes(9, 9), one.visibleTimes(one.full))
        val d = graph(3000, 4000, 5700, 11001)
        assertEquals(VisibleTimes(3, 11), d.visibleTimes(d.full))
        val zoom = d.transform(d.full, 2f, .5f, .5f)
        assertEquals(VisibleTimes(5, 9), d.visibleTimes(zoom))
        assertEquals(VisibleTimes(3, 7), d.visibleTimes(d.centered(1, zoom)))
        assertEquals(VisibleTimes(5, 7), d.visibleTimes(d.section(.25, .50)))
        val fractional = d.visibleTimes(Viewport(4900.0, 3500.0))
        assertEquals(4L, fractional.width)
        assertEquals(VisibleTimes(7, 11), d.visibleTimes(Viewport(7501.0, 3500.0)))
        assertEquals(listOf(5L, 7L, 9L), (0..2).map { fractional.tick(it, 2) })
        assertEquals(9L, one.visibleTimes(one.full).tick(0, 0))
    }

    @Test
    fun exportedMacFile() {
        val d = readGraph(javaClass.getResourceAsStream("/mac.csv")!!.reader(), "Mac")
        assertEquals(140, d.rows.size)
        assertEquals("23.0165", d.rows[1].raw[Metric.POWER.column])
        assertEquals("1.934", d.rows[3].raw[Metric.CURRENT.column])
        assertEquals("11.901", d.rows[3].raw[Metric.VOLTAGE.column])
        assertEquals("0.031972", d.rows[1].raw[Metric.ENERGY.column])
        assertEquals("0.002686", d.rows[1].raw[Metric.CAPACITY.column])
        assertEquals("6.15357", d.rows[1].raw[Metric.RESISTANCE.column])
        assertEquals(3, d.nearest(14250.0))
        assertEquals(0, d.nearest(-1000.0))
        assertEquals(139, d.nearest(1000000.0))
    }

    @Test
    fun allColumnsIncludingNegativeZero() {
        val d =
            readGraph(
                (header + "\n-5.000,-1.20,-6,-4.167,-5.0e-3,-0.000000,0").reader(),
                "older.csv",
            )
        assertEquals(
            listOf("5.000", "1.20", "6", "4.167", "5.0e-3", "0.000000", "0"),
            d.rows.first().raw,
        )
        assertTrue(d.rows.first().values.all { it >= 0 })
        assertTrue(
            d.bands(d.rows.indices, ALL_TRACES).items.all {
                it.axis(ALL_TRACES, true, 6).bottom >= 0
            }
        )
    }

    @Test
    fun largeAndroidFile() {
        val out = StringWriter()
        out.appendLine(header)
        repeat(65535) { out.appendLine("0,0,0,0,0,0.000000," + it * 120000L) }
        val d = readGraph(out.toString().reader(), "Max")
        assertEquals(65535, d.rows.size)
        assertEquals(7864080000L, d.rows.last().ms)
        assertEquals(40000, d.nearest(4800000000.0))
        assertEquals("0.000000", d.rows.last().raw[Metric.CAPACITY.column])
        val w = d.transform(d.full, 1000000f, 1f, 1f)
        assertEquals(65533..65534, d.visible(w))
    }

    @Test
    fun irregularTiming() {
        val d = graph(0, 1, 100, 300, 2000)
        assertEquals(2, d.nearest(120.0))
        assertEquals(3, d.nearest(201.0))
        val w = d.transform(d.full, 2f, .25f, .25f)
        assertEquals(250.0, w.start, 1e-6)
        assertEquals(1000.0, w.width, 1e-6)
        assertEquals(3..3, d.visible(w))
        val pan = d.transform(w, 1f, .25f, .5f)
        assertEquals(0.0, pan.start, 1e-6)
        assertEquals(d.full, d.transform(pan, .1f, .5f, .5f))
        val gap = d.transform(d.full, 500f, .5f, .5f)
        assertTrue(d.visible(gap).all { d.rows[it].ms.toDouble() in gap.start..gap.end })
        assertEquals("1:01:01.025", elapsed(3661025L))
    }

    @Test
    fun allZoomLevels() {
        val d = graph(*LongArray(1101) { it * 1000L })
        for (i in 0..1100 step 11) {
            var w = d.full
            repeat(14) {
                val anchor = w.fraction(d.rows[i].ms)
                w = d.transform(w, 2f, anchor, anchor)
                assertTrue(i in d.visible(w))
                assertTrue(w.start >= 0 && w.end <= d.full.end && w.width >= 1000)
            }
        }
    }

    @Test
    fun scaleIsolatesSparseDistantValuesOnly() {
        val v = DoubleArray(4376) { if (it >= 4373) 0.003 else (14666 + it % 27) / 1000.0 }
        val range = graphScale(v)
        assertEquals(GraphScale(14.666, 14.692, 3, 0), range)
        assertEquals(0.003, v.last(), 0.0)
        assertEquals(3, graphScale(DoubleArray(v.size) { -v[it] }).above)
        assertEquals(0, graphScale(doubleArrayOf(0.003, 14.68)).outside)
        assertEquals(0, graphScale(DoubleArray(1000) { it * 0.000001 }).outside)
        assertEquals(0, graphScale(DoubleArray(1000) { if (it == 0) 0.0 else 5.0 }).outside)
        assertEquals(0, graphScale(DoubleArray(1000) { if (it < 100) 0.0 else it * .001 }).outside)
    }

    @Test
    fun single() {
        val d = graph(0)
        assertEquals(0..0, d.visible(d.full))
        assertEquals(d.full, d.transform(d.full, 5f, .2f, .4f))
        val file = "\uFEFF" + header + "\r\n\"5.000\",1,5,5,0,0,0"
        assertEquals("5.000", readGraph(file.reader(), "f").rows.single().raw[0])
    }

    @Test
    fun invalid() {
        for (s in
            listOf(
                "",
                header,
                "other,file\n1,2",
                header + "\n1,2,3",
                header + "\n1,2,NaN,0,0,0,1",
                header + "\n1,2,3,4,5,6,-10",
                "a".repeat(1024),
            )) {
            assertThrows(IllegalArgumentException::class.java) { readGraph(s.reader(), "bad") }
        }
        assertThrows(IllegalArgumentException::class.java) { graph(0, 100, 100) }
        assertThrows(IllegalArgumentException::class.java) { graph(0, 100, 90) }
    }
}
