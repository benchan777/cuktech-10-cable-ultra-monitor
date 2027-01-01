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

class EnergySeriesTest {
    private val graph = GraphData("charging", List(4) { i ->
        val values = DoubleArray(20)
        values[11] = if (i == 3) Double.NaN else 12.0
        values[16] = listOf(0.0,44.957818,44.957818,72.641208)[i]
        values[17] = if (i == 3) 2.0 else 0.0
        Reading(i * 3000L, emptyList(), values, gap = i == 2, estimated = i == 1)
    })
    @Test fun fullRecordingAndReference() {
        val one = graph.energySeries(4)
        assertEquals("61.89%", energyPercent(one.fraction(1)!!))
        assertEquals(27.68339, one.wh.last()-one.wh[1], 1e-8)
        assertEquals(74.641208, graph.energySeries(8).wh.last(), 1e-8)
        assertEquals(2.0, graph.energySeries(7).wh.last(), 1e-8)
        assertEquals("<0.01%", energyPercent(.000001))
        assertEquals(">99.99%", energyPercent(.999999))
        assertNull(EnergySeries(doubleArrayOf(0.0),0.0,0.0).fraction(0))
    }
    @Test fun tooltipUsesEachOutputsFinalWhAndFallsBackToCombined() {
        val rows = listOf(1.0 to 3.0, 4.0 to 6.0).mapIndexed { i, (one,two) ->
            Reading(i*1000L, emptyList(), DoubleArray(20).apply { this[16]=one; this[17]=two })
        }
        val data = GraphData("Both", rows, listOf(Metric("OUT1 Wh","Wh",4,16),Metric("OUT2 Wh","Wh",5,17)),
            intArrayOf(4,7,8,11,16,17))
        val series = data.energySeries(8)
        val lines = data.energyTooltip(0, ALL_TRACES, series, "Combined", true)
        assertEquals(listOf("OUT1  1.000 Wh  (25.00%)","OUT2  3.000 Wh  (50.00%)",
            "Combined  4.000 Wh  (40.00%)"),lines)
        assertEquals(listOf(lines.last()),data.energyTooltip(0,4,series,"Combined",true))
        assertTrue(data.energyTooltip(1,ALL_TRACES,series,"Combined",true).all { it.endsWith("(100.00%)") })
        val missing = graph.energySeries(11)
        assertTrue(graph.energyTooltip(1,0,missing,"Input",false).single().contains("100.00%"))
        assertTrue(graph.energyTooltip(1,0,graph.energySeries(2),"Energy",false).isEmpty())
    }

    @Test fun inputSkipsExcludedAndUnpairedReadings() {
        val input = graph.energySeries(11)
        assertEquals(12.0, input.average, 1e-9)
        assertEquals(12.0, input.peak, 1e-9)
        assertArrayEquals(doubleArrayOf(0.0,.01,.01,.01), input.wh, 1e-9)
    }
}
