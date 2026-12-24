package app.cuktech.viewer

import org.junit.Assert.*
import org.junit.Test

class RangeStatsTest {
    private val power = Metric.POWER
    private fun row(t: Long, w: Double, gap: Boolean = false) =
        Reading(t, emptyList(), doubleArrayOf(0.0, 0.0, w), gap, estimated = t == 4000L)
    private val graph = GraphData("fixture", listOf(row(0,0.0), row(1000,10.0),
        row(4000,10.0), row(12000,100.0,true), row(13000,Double.NaN)))

    @Test fun clippedWeightedEnergy() {
        val stats = graph.statistics(power, Viewport(500.0, 3000.0))!!
        assertEquals(5.0, stats.minimum, 1e-9)
        assertEquals(10.0, stats.peak, 1e-9)
        assertEquals(28.75 / 3, stats.average, 1e-9)
        assertEquals(28.75 / 3600, stats.energy!!, 1e-9)
        assertEquals(35.0 / 3600, graph.statistics(power, graph.full)!!.energy!!, 1e-9)
    }

    @Test fun missingIntervalsAreNotZeroPower() {
        assertNull(graph.statistics(power, Viewport(4000.0,9000.0)))
        assertNull(graph.statistics(Metric.CURRENT, graph.full)!!.energy)
    }
}
