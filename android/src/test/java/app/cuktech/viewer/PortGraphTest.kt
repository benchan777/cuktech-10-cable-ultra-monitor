package app.cuktech.viewer

import org.junit.Assert.*
import org.junit.Test

class PortGraphTest {
    private val ports =
        listOf(
            Metric("OUT1", "W", 0, 4),
            Metric("OUT2", "W", 1, 7),
            Metric("Combined", "W", 2, 8),
            Metric("Input", "W", 3, 11),
            Metric("OUT1 Wh", "Wh", 4, 16),
            Metric("OUT2 Wh", "Wh", 5, 17),
        )

    private fun graph(vararg samples: Pair<Double, Double>) =
        GraphData(
            "test",
            samples.mapIndexed { i, (a, b) ->
                Reading(
                    i * 1000L,
                    emptyList(),
                    doubleArrayOf(a, b, a + b, a + b + 1, 0.0, 0.0),
                    i == 2,
                )
            },
            ports,
        )

    @Test
    fun initialTracesAndDuplicates() {
        val idle = graph(0.0 to 0.0)
        assertFalse(idle.hasSignal(initialMask(0, idle.activePorts())))
        val one = graph(1.0 to 0.0)
        assertEquals(17, initialMask(0, one.activePorts()))
        assertEquals(1, one.plotMask(5))
        val two = graph(0.0 to 5.0)
        assertEquals(34, initialMask(0, two.activePorts()))
        assertEquals(2, two.plotMask(6))
        assertEquals(4, two.plotMask(4))
        val both = graph(2.0 to 0.0, 0.0 to 3.0)
        assertEquals(7, initialMask(0, both.activePorts()))
        assertEquals(7, both.plotMask(7))
    }

    @Test
    fun sharedScaleAndGaps() {
        val g = graph(10.0 to 1.0, 12.0 to 1.0, 20.0 to 3.0)
        val axes =
            g.sharedPower(g.bands(g.rows.indices, 15), g.rows.indices).items.map {
                it.axis(15, true, 7, true)
            }
        assertEquals(1, axes.labelAxes().size)
        assertTrue(axes.all { it.bottom == 0.0 && it.top == axes.first().top && it.top >= 24 })
        assertEquals(11.0, g.smoothed(1, 0), 0.0)
        assertEquals(20.0, g.smoothed(2, 0), 0.0)
        assertEquals(12.0, g.rows[1].values[0], 0.0)
    }
}
