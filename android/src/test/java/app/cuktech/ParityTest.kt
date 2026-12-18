package app.cuktech

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ParityTest {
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
