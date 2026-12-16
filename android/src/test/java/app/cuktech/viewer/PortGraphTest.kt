package app.cuktech.viewer

import org.junit.Assert.*
import org.junit.Test

class PortGraphTest {
    @Test
    fun inputDefaultsAndQuietWindows() {
        assertEquals(listOf(5, 21, 37, 53), (0..3).map { initialMask(3, it) })
        val g = graph(0.0 to 0.0, 1.0 to 0.0)
        assertTrue(g.hasSignal(1))
        assertFalse(g.hasSignal(1, 0..0))
    }

    @Test
    fun navigatorIncludesRawPeaksAndAdaptiveMinimums() {
        for ((unit, value, span) in listOf(Triple("V", 12.0, .5), Triple("A", 5.0, 1.0), Triple("W", 100.0, 20.0))) {
            val band = Band(Metric("test", unit, 0, 2), value, value + .01,
                GraphScale(value, value + .01, 0, 0), meanMagnitude = value)
            val nav = band.axis(1, true, 8, navigator = true)
            assertTrue(nav.top - nav.bottom >= span)
            assertTrue(nav.labels.none { it.endsWith(".0") })
            val spike = band.copy(high = 200.0).axis(1, true, 8, navigator = true)
            assertTrue(spike.top >= 200 && spike.side(200.0) == 0)
        }
    }

    @Test
    fun panningNeverPinsSmoothedEnergyToPlotEdges() {
        val g = graph(0.0 to 0.0, 1.0 to 0.0, 2.0 to 0.0)
        val band = Band(ports[4], 1.0, 2.0, GraphScale(1.0, 2.0, 0, 0))
        val axis = TraceAxis(band, 0.0, 4.0, 4, false)
        g.rows[1].values[4] = 1.0
        assertEquals(.75f, g.lineY(axis, 1, true), .0001f)
        assertEquals(.875f, axis.y(1.0, .5), .0001f)
        assertEquals(1f, axis.y(.5, 1.0), .0001f)
    }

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

    @Test
    fun adaptivePowerAndCurrentUseVisibleFiniteSamplesOnly() {
        val rows = listOf(0.1, 0.2, 5.0, Double.NaN, 5.0).mapIndexed { i, amps ->
            Reading(i * 1000L, emptyList(), doubleArrayOf(12.0, amps, amps * 20, 0.0, 0.0, 0.0))
        }
        val data = GraphData("adaptive", rows)
        fun check(range: IntRange, amps: Double, watts: Double) {
            for (band in data.bands(range, 6).items) {
                val minimum = if (band.metric.unit == "A") amps else watts
                val axis = band.axis(6, false, 8)
                assertTrue(axis.top - axis.bottom >= minimum)
                assertTrue(axis.bottom >= 0)
                val zero = band.axis(6, true, 8, true)
                assertEquals(0.0, zero.bottom, 0.0)
                val custom = band.copy(fixed = true, focus = GraphScale(1.0, 1.01, 0, 0))
                assertEquals(1.01, custom.axis(6, false, 8).top, 0.0)
            }
        }
        check(0..0, .2, 2.0)
        check(2..4, 1.0, 20.0)
        val high = data.bands(2..4, 4).items.single()
        assertEquals(100.0, high.meanMagnitude, 0.0)
        val fit = high.axis(4, true, 8)
        assertTrue(fit.top - fit.bottom < 20)
        val g = graph(20.0 to 0.0, 21.0 to 0.0)
        val shared = g.sharedPower(g.bands(0..1, 9), 0..1).items
        assertTrue(shared.all { it.meanMagnitude == 21.5 })
        val axes = shared.map { it.axis(9, false, 8) }
        assertEquals(axes.first().bottom, axes.last().bottom, 0.0)
        assertEquals(axes.first().top, axes.last().top, 0.0)
        assertTrue(axes.first().top - axes.first().bottom >= 4.3)
    }
}
