package app.cuktech.viewer

import app.cuktech.*
import org.junit.Assert.*
import org.junit.Test

class CableTest {
    @Test
    fun cableExport() {
        val rec = Recording()
        val p = Port(15.0, 1.52)
        for (t in listOf(0L, 1000L, 6000L)) rec.add(
            Row(
                1700000000000 + t,
                t,
                p,
                p,
                if (t == 1000L) null else p,
                battery1 = 52,
                interrupted = t == 6000L,
            )
        )
        val csv = rec.csv()
        val pages = openRecording(csv.reader(), "test")
        assertEquals(4, pages.size)
        val copy = rec.snapshot()
        rec.rows.clear()
        val direct = openRecording(copy, "test")
        assertEquals(csv, buildString { copy.writeCsv(this) })
        pages.forEachIndexed { index, page ->
            assertEquals(page.metrics, direct[index].metrics)
            page.rows.forEachIndexed { i, row ->
                val native = direct[index].rows[i]
                assertEquals(row.gap, native.gap)
                assertEquals(row.ms, native.ms)
                assertArrayEquals(row.values, native.values, 0.0)
            }
        }
        assertEquals("52", pages[1].rows[0].raw[3])
        assertTrue(pages[2].rows[0].values[3].isNaN())
        assertTrue(pages[3].rows[1].values[0].isNaN())
        assertEquals(1, pages[0].nearest(3500.0))
        assertTrue(pages[0].rows.last().gap)
        assertEquals(copy.rows.last().wh1, pages[1].rows.last().values[4], 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            openRecording((csv + csv.lines()[1]).reader(), "bad")
        }
        val fixture =
            openRecording(javaClass.getResourceAsStream("/processed.csv")!!.reader(), "fixture")
                .single()
        assertEquals("0.000300", fixture.rows[3].raw[4])
    }

    @Test
    fun dense() {
        val rows =
            List(65535) { i ->
                Reading(i * 1000L, List(6) { "0" }, DoubleArray(6) { if (i == 501) 98.0 else 0.0 })
            }
        val data = GraphData("dense", rows)
        for (i in 0..5) {
            val picked = mutableListOf<Int>()
            data.traceIndices(rows.indices, data.full, i, 300f) { picked.add(it) }
            assertTrue(501 in picked)
        }
        assertEquals(501, data.peak)
        val w = data.transform(Viewport(0.0, 100000.0), 2f, .25f, .25f)
        assertEquals(Viewport(12500.0, 50000.0), w)
    }
}
