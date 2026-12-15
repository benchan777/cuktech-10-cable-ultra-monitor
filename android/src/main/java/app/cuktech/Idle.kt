package app.cuktech

data class IdlePolicy(
    val enabled: Boolean = true,
    val discard: Boolean = true,
    val threshold: Double = 0.1,
    val timeout: Long = 120000,
    val before: Long = 5000,
    val after: Long = 5000,
) {
    fun powered(r: Row) = maxOf(r.one.w, r.two.w) > threshold
}

// Only power reports advance the timer. RSSI and Bluetooth downtime are not idle evidence.
class IdleGate {
    enum class Event {
        WAITING,
        START,
        APPEND,
        FINISH,
    }

    var active = false
    private var previous: Long? = null
    private var candidate: Long? = null
    private var idle: Long? = null
    private var lastPower: Long? = null
    var remaining: Long? = null
        private set

    val label: String
        get() =
            when {
                !active -> "Waiting for activity"
                remaining != null ->
                    "Idle · " +
                        String.format(
                            java.util.Locale.ROOT,
                            "%02d:%02d",
                            remaining!! / 60,
                            remaining!! % 60,
                        )
                else -> "Recording"
            }

    private val pending = ArrayDeque<Row>()

    fun drain() = pending.toList().also { pending.clear() }

    fun accept(r: Row, p: IdlePolicy): Pair<Event, List<Row>> {
        val t = r.tick
        val gap = r.interrupted || previous?.let { t - it !in 1L..2000L } != false
        previous = t
        pending.add(r)
        if (!p.enabled) {
            active = true
            candidate = null
            idle = null
            remaining = null
            lastPower = t
            return Event.APPEND to drain()
        }
        val powered = p.powered(r)
        if (!active) {
            if (gap || !powered) candidate = null
            if (powered && candidate == null) candidate = t
            val start = candidate ?: t
            val expired = mutableListOf<Row>()
            while (pending.isNotEmpty() && start - pending.first().tick > p.before) {
                val old = pending.removeFirst()
                if (!p.discard) expired.add(old)
            }
            if (candidate != null && t - start >= 3000) {
                active = true
                lastPower = t
                candidate = null
                return Event.START to drain()
            }
            return Event.WAITING to expired
        }
        if (powered) {
            lastPower = t
            idle = null
            remaining = null
            return Event.APPEND to drain()
        }
        if (gap || idle == null) idle = t
        val left = p.timeout - (t - idle!!)
        remaining = (left + 999) / 1000
        if (left <= 0) {
            active = false
            remaining = null
            idle = null
            lastPower = null
            pending.clear()
            pending.add(r)
            return Event.FINISH to emptyList()
        }
        if (lastPower == null) lastPower = t
        if (gap || t - lastPower!! <= p.after) return Event.APPEND to drain()
        return Event.APPEND to emptyList()
    }
}

fun Recording.trimmed(policy: IdlePolicy): Recording {
    val start =
        rows.firstOrNull(policy::powered)?.tick
            ?: throw IllegalArgumentException(
                "No output exceeds the activity threshold. Original kept."
            )
    val end = rows.last(policy::powered).tick
    val result = Recording(demo, merged = merged, trimmedCopy = true)
    for (r in rows) if (start - r.tick <= policy.before && r.tick - end <= policy.after) {
        result.add(if (result.rows.isEmpty()) r.copy(interrupted = false) else r)
    }
    require(result.rows.size < rows.size) {
        "No idle time to trim with these buffer settings. Original kept."
    }
    val window = result.rows.first().time..result.rows.last().time
    for (s in signals) if (s.time in window) result.signal(s)
    return result
}
