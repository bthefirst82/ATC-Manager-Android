package com.atcmanager.app.ui.settings

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.atcmanager.app.settings.HistoryRecord
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * The newest period that fits on one time axis, oldest first. [records] is newest first. After a restart the
 * sensor counts from zero until its clock is set, while older measurements stay in its memory.
 */
fun chartRecords(records: List<HistoryRecord>): List<HistoryRecord> {
    val (dated, undated) = records.partition { it.time >= DeviceSettingsViewModel.EARLIEST_REAL_TIME }
    val restart = undated.zipWithNext().indexOfFirst { (newer, older) -> older.time >= newer.time }
    val sinceRestart = if (restart < 0) undated else undated.take(restart + 1)
    val useDated = dated.size > 1 && (records.first() == dated.first() || sinceRestart.size < 2)
    return (if (useDated) dated else sinceRestart).sortedBy { it.time }
}

private val CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private val CSV_COLUMNS = listOf("Time", "Temperature (C)", "Humidity (%)", "Battery (mV)")

/** With a decimal comma, spreadsheets expect a semicolon between the columns. */
private fun csv(rows: List<List<String>>, decimalComma: Boolean) =
    rows.joinToString("\r\n", postfix = "\r\n") { it.joinToString(if (decimalComma) ";" else ",") }

private fun HistoryRecord.csvFields(decimalComma: Boolean): List<String> {
    fun number(value: Double) = "%.2f".format(java.util.Locale.ROOT, value).let { if (decimalComma) it.replace('.', ',') else it }
    val date = if (time < DeviceSettingsViewModel.EARLIEST_REAL_TIME) "$time s after restart"
    else CSV_TIME.format(Instant.ofEpochSecond(time).atOffset(ZoneOffset.UTC)) // the sensor counts in local time
    return listOf(date, number(temperature), number(humidity), "$batteryMv")
}

fun historyCsv(records: List<HistoryRecord>, decimalComma: Boolean): String =
    csv(listOf(CSV_COLUMNS) + records.map { it.csvFields(decimalComma) }, decimalComma)

/** Several sensors in one table; the key is the name and the address, because names can be the same. */
fun allHistoryCsv(sensors: Map<Pair<String, String>, List<HistoryRecord>>, decimalComma: Boolean): String =
    csv(listOf(listOf("Sensor", "Address") + CSV_COLUMNS) + sensors.flatMap { (sensor, records) ->
        val (name, address) = sensor
        records.map { listOf("\"${name.replace("\"", "\"\"")}\"", address) + it.csvFields(decimalComma) }
    }, decimalComma)

/** Lowest and highest value of the scale, at least [minRange] apart so that noise doesn't look like a change. */
fun chartScale(values: List<Double>, minRange: Double): Pair<Double, Double> {
    val extra = ((minRange - (values.max() - values.min())) / 2).coerceAtLeast(0.0)
    return values.min() - extra to values.max() + extra
}

/** One line on its own scale. Touch or drag sideways to read a value. */
@Composable
fun HistoryChart(
    title: String, records: List<HistoryRecord>, value: (HistoryRecord) -> Double, format: (Double) -> String, formatTime: (Long) -> String,
    minRange: Double = 0.0
) {
    var touched by remember(records) { mutableStateOf<HistoryRecord?>(null) }
    val (low, high) = remember(records) { chartScale(records.map(value), minRange) }
    val first = records.first().time
    val duration = (records.last().time - first).coerceAtLeast(1)
    // A break in the line where measurements are missing.
    val maxGap = remember(records) { records.zipWithNext { a, b -> b.time - a.time }.sorted().let { it[it.size / 2] * 5 } }
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val marker = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surfaceContainerHighest

    Column(modifier = Modifier.padding(top = 8.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(touched?.let { "${format(value(it))}, ${formatTime(it.time)}" } ?: "", style = MaterialTheme.typography.bodyMedium)
        }
        Row(modifier = Modifier.height(120.dp).padding(top = 4.dp)) {
            Column(verticalArrangement = Arrangement.SpaceBetween, modifier = Modifier.width(52.dp).fillMaxHeight()) {
                Text(format(high), style = MaterialTheme.typography.labelSmall)
                Text(format(low), style = MaterialTheme.typography.labelSmall)
            }
            Spacer(
                Modifier.weight(1f).fillMaxHeight()
                    .semantics { contentDescription = "$title from ${format(low)} to ${format(high)}" }
                    .pointerInput(records) {
                        fun touch(x: Float) {
                            val time = first + (x / size.width * duration).toLong()
                            touched = records.minBy { abs(it.time - time) }
                        }
                        detectTapGestures { touch(it.x) }
                    }
                    .pointerInput(records) {
                        detectHorizontalDragGestures { change, _ ->
                            val time = first + (change.position.x / size.width * duration).toLong()
                            touched = records.minBy { abs(it.time - time) }
                        }
                    }
                    .drawWithCache {
                        val margin = 6.dp.toPx()
                        val range = (high - low).takeIf { it > 0 } ?: 1.0
                        fun position(record: HistoryRecord) = Offset(
                            ((record.time - first).toDouble() / duration * size.width).toFloat(),
                            (margin + (high - value(record)) / range * (size.height - 2 * margin)).toFloat()
                        )
                        val path = Path()
                        records.forEachIndexed { index, record ->
                            val at = position(record)
                            if (index == 0 || record.time - records[index - 1].time > maxGap) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
                        }
                        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        onDrawBehind {
                            for (y in listOf(margin, size.height - margin)) drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                            drawPath(path, line, style = stroke)
                            touched?.let {
                                val at = position(it)
                                drawLine(marker, Offset(at.x, 0f), Offset(at.x, size.height), 1.dp.toPx())
                                drawCircle(surface, 7.dp.toPx(), at)
                                drawCircle(line, 5.dp.toPx(), at)
                            }
                        }
                    }
            )
        }
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(start = 52.dp)) {
            Text(formatTime(first), style = MaterialTheme.typography.labelSmall)
            Text(formatTime(records.last().time), style = MaterialTheme.typography.labelSmall)
        }
    }
}
