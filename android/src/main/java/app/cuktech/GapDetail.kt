package app.cuktech

/** Plot bounds can be wall time while integration always uses the recorded interval. */
internal data class GapDetail(val start: Long, val end: Long, val duration: Long, val wh: Double?) {
    val label get() = (duration / 1000.0).f(3).trimEnd('0').trimEnd('.') + " s gap"
    val impact get() = wh?.let { "Combined · " + it.f(4) + " Wh estimated and included" }
        ?: "Excluded from energy totals"
}
