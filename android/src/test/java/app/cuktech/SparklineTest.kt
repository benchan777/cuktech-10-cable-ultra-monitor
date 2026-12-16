package app.cuktech

import org.junit.Assert.*
import org.junit.Test

class SparklineTest {
    @Test
    fun preservesPeaksAndDiscontinuitiesWithinBudget() {
        val rows = List(10000) { i ->
            val t = i * 1000L + if (i >= 7000) 6000L else 0L
            Row(t, t, Port(10.0, if (i == 22) 3.0 else 1.0),
                Port(5.0, if (i == 27) 4.0 else 1.0), null, interrupted = i == 4500)
        }
        val points = powerPreview(rows)
        assertTrue(points.size <= 577)
        assertEquals(0f, points.first().x)
        assertEquals(1f, points.last().x)
        assertTrue(points.zipWithNext().all { (a, b) -> a.x < b.x })
        assertEquals(30f, points.maxOf { it.one })
        assertEquals(20f, points.maxOf { it.two })
        assertEquals(2, points.count { it.gap })
        assertTrue(powerPreview(rows.take(1)).isEmpty())
        assertTrue(powerPreview(listOf(rows.first(), rows.first())).isEmpty())
    }
}
