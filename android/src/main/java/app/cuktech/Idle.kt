package app.cuktech

data class IdlePolicy(
    val enabled: Boolean = true,
    val discard: Boolean = true,
    val threshold: Double = 0.1,
    val timeout: Long = 120000,
    val before: Long = 5000,
    val after: Long = 5000,
    val confirmation: Long = 3000,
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
            if (candidate != null && t - start >= p.confirmation) {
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
            // Carry only uncommitted standby readings into the next pre-roll.
            if (p.discard) {
                while (pending.size > 1 && t - pending.first().tick > p.before) pending
                    .removeFirst()
            } else {
                pending.clear()
                pending.add(r)
            }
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

internal enum class ActivitySetting(
    val label: String,
    val key: String,
    val initial: String,
    val presets: List<String>,
    val max: Int,
) {
    Threshold(
        "Activity threshold",
        "idleThreshold",
        "0.1",
        listOf("0", "0.01", "0.05", "0.1", "0.2", "0.5", "1"),
        140,
    ),
    Confirmation(
        "Start confirmation",
        "idleConfirmation",
        "3",
        listOf("0", "1", "3", "5", "10", "30"),
        300,
    ),
    Timeout("Idle timeout", "idleTimeout", "120", listOf("30", "60", "120", "300", "600"), 3600),
    Before("Before activity", "idleBefore", "5", listOf("0", "2", "5", "10", "15"), 600),
    After("After activity", "idleAfter", "5", listOf("0", "2", "5", "10", "15"), 600);

    val minimum
        get() = if (this == Timeout) 1 else 0

    val hint
        get() =
            if (this == Threshold) "0–140 W, up to 3 decimal places"
            else "$minimum–$max seconds or m:ss"

    fun parse(raw: String): String? {
        val v = raw.trim().replace(',', '.')
        if (this == Threshold) {
            if (!Regex("(?:[0-9]+(?:[.][0-9]{1,3})?|[.][0-9]{1,3})").matches(v)) return null
            val n = v.toDoubleOrNull() ?: return null
            return if (n in 0.0..max.toDouble()) n.toString().removeSuffix(".0") else null
        }
        val pair = v.split(':')
        if (pair.size > 2 || pair.any { it.isEmpty() || !it.all { ch -> ch in '0'..'9' } })
            return null
        val a = pair.first().toIntOrNull()?.takeIf { it <= max } ?: return null
        val seconds =
            if (pair.size == 1) a
            else {
                if (pair.last().length != 2) return null
                val b = pair.last().toInt()
                if (b >= 60) return null
                a * 60 + b
            }
        return seconds.takeIf { it in minimum..max }?.toString()
    }

    fun display(v: String): String {
        if (this == Threshold) return "$v W"
        val t = v.toInt()
        return when {
            t < 60 -> "$t s"
            t % 60 == 0 -> "${t/60} min"
            else -> "${t/60} min ${t%60} s"
        }
    }
}
