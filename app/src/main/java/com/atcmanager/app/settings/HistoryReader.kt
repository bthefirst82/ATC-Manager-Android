package com.atcmanager.app.settings

private const val MAX_SETBACKS = 4

/**
 * The firmware numbers the records (1 = newest) but never repeats one that got lost, so ask again for what is missing.
 * [fetch] gets the records after index `after` up to and including index `last`, as far as they exist and arrive.
 */
suspend fun readWholeHistory(count: Int, fetch: suspend (after: Int, last: Int) -> Map<Int, HistoryRecord>): List<HistoryRecord> {
    val records = sortedMapOf<Int, HistoryRecord>()
    var setbacks = 0
    while (true) {
        val newest = records.keys.lastOrNull() ?: 0
        val missing = (1..newest).firstOrNull { it !in records }
        if (missing == null && newest >= count) break
        val from = missing ?: (newest + 1)
        val last = if (missing == null) count else records.keys.first { it > missing }
        // Starts at a record that is already known: a new measurement in the sensor shifts all numbers.
        val received = fetch(maxOf(from - 2, 0), last)
        if (received.any { (index, record) -> records[index]?.let { it != record } == true }) {
            records.clear()
            setbacks++
        } else {
            val added = received.keys.any { it !in records }
            records.putAll(received)
            // The known record came back with nothing after it: this is really the end.
            if (!added && missing == null && (newest == 0 || newest in received)) break
            if (!added) setbacks++
        }
        check(setbacks < MAX_SETBACKS) { "the history did not arrive completely, move closer and try again" }
    }
    return records.values.toList()
}
