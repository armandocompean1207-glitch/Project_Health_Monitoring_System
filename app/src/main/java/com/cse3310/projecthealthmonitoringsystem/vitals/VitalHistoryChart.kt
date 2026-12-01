// Display vital history, trends and date specific controls.

package com.cse3310.projecthealthmonitoringsystem.vitals

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cse3310.projecthealthmonitoringsystem.ui.components.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max

// Use the same colors in chart previews and exported reports.
internal fun vitalChartColors(name: String): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> {
    val colors = when {
        name.contains("pressure", true) -> 0xFFE05260 to 0xFF4169D1
        name.contains("glucose", true) -> 0xFF3979D9 to 0xFF3979D9
        name.contains("temperature", true) -> 0xFFE88A32 to 0xFFE88A32
        name.contains("cholesterol", true) -> 0xFF8B5CD6 to 0xFF8B5CD6
        else -> 0xFF169C85 to 0xFF169C85
    }
    return androidx.compose.ui.graphics.Color(colors.first) to androidx.compose.ui.graphics.Color(colors.second)
}

private fun glucoseGroup(item: VitalReadingItem) = when {
    item.contextLabel?.contains("fasting", true) == true -> 0
    item.contextLabel?.contains("before", true) == true -> 1
    item.contextLabel?.contains("after", true) == true -> 2
    else -> 3
}

internal fun roundedScale(points: List<VitalReadingItem>, name: String = ""): ChartScale {
    val raw = chartScale(points)
    val values = chartValues(points)
    val average = values.average()
    val center = if (average.isFinite()) average else 0.0
    // Keep sparse manual readings in a useful window instead of zooming to fractional units.
    val minimumSpan = when {
        name.contains("temperature", true) -> 2.0
        else -> maxOf(20.0, kotlin.math.abs(center) * .2)
    }
    val span = maxOf(raw.high - raw.low, minimumSpan)
    val desired = span / 4
    val magnitude = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(desired)))
    val fraction = desired / magnitude
    val interval = when {
        fraction <= 1 -> 1.0
        fraction <= 2 -> 2.0
        fraction <= 5 -> 5.0
        else -> 10.0
    }
    val step = interval * magnitude
    val low = kotlin.math.floor(minOf(raw.low, center - span / 2) / step) * step
    return raw.copy(low = low, high = maxOf(low + step * 4, kotlin.math.ceil(raw.high / step) * step))
}

@Composable
internal fun VitalTrendPlot(points: List<VitalReadingItem>, type: VitalTypeOption,
    modifier: Modifier, selected: VitalReadingItem? = null, showGrid: Boolean = false,
    onSelect: ((VitalReadingItem) -> Unit)? = null) {
    val scale = roundedScale(points, type.name)
    val (primary, secondary) = vitalChartColors(type.name)
    val grid = androidx.compose.ui.graphics.Color(0xFFEDF0F2)
    val inset = with(LocalDensity.current) { 10.dp.toPx() }
    val glucose = type.name.contains("glucose", true)
    val shaded = type.name.contains("temperature", true) || type.name.contains("pressure", true)
    Canvas(modifier.semantics {
        contentDescription = "${type.name}, ${points.size} saved readings, ${type.unit}."
    }.pointerInput(points, type.name, onSelect != null) {
        if (onSelect != null) detectTapGestures { tap ->
            val width = size.width.toFloat()
            val height = size.height.toFloat()
            val index = nearestChartReading(points, scale, width, height, inset, tap.x, tap.y)
            if (index != null) onSelect(points[index])
        }
    }) {
        if (showGrid) {
            repeat(5) { row ->
                val y = inset + row * (size.height - inset * 2) / 4
                drawLine(grid, Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
            }
        }
        fun position(item: VitalReadingItem, value: Double): Offset {
            val point = chartPosition(item, value, scale, size.width, size.height, inset)
            return Offset(point.first, point.second)
        }
        if (glucose) {
            for (item in points) {
                val p = position(item, chartValue(item)!!)
                val radius = if (item == selected) 5.dp.toPx() else 3.5.dp.toPx()
                when (glucoseGroup(item)) {
                    1 -> drawRect(primary, Offset(p.x - radius, p.y - radius),
                        androidx.compose.ui.geometry.Size(radius * 2, radius * 2))
                    2 -> {
                        val triangle = androidx.compose.ui.graphics.Path().apply {
                            moveTo(p.x, p.y - radius * 1.3f); lineTo(p.x + radius, p.y + radius)
                            lineTo(p.x - radius, p.y + radius); close()
                        }
                        drawPath(triangle, secondary)
                    }
                    else -> drawCircle(primary, radius, p)
                }
            }
        } else {
            for (second in listOf(false, true)) {
                if (!second || type.secondValueLabel != null) {
                    val series = mutableListOf<Pair<VitalReadingItem, Offset>>()
                    for (item in points) {
                        val value = chartValue(item, second)
                        if (value != null && value.isFinite()) {
                            series.add(item to position(item, value))
                        }
                    }
                    val color = if (second) secondary else primary
                    if (shaded && !second && series.size > 1) {
                        val area = androidx.compose.ui.graphics.Path().apply {
                            moveTo(series.first().second.x, size.height - inset)
                            series.forEach { lineTo(it.second.x, it.second.y) }
                            lineTo(series.last().second.x, size.height - inset); close()
                        }
                        drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(color.copy(alpha = .22f), color.copy(alpha = .01f))))
                    }
                    series.zipWithNext().forEach { (a, b) ->
                        drawLine(color, a.second, b.second, 3.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                    series.forEach { (item, p) ->
                        if (item == selected) drawCircle(androidx.compose.ui.graphics.Color.Black, 5.dp.toPx(), p)
                        drawCircle(color, if (item == selected) 3.5.dp.toPx() else 3.dp.toPx(), p)
                    }
                }
            }
        }
    }
}

@Composable
fun VitalHistoryChart(readings: List<VitalReadingItem>, type: VitalTypeOption) {
    var days by remember(type.id) { mutableIntStateOf(7) }
    var table by remember(type.id) { mutableStateOf(false) }
    var selectedId by remember(type.id, days) { mutableStateOf<Pair<Long, Long>?>(null) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000)
        }
    }
    val points = chartReadings(readings, days, now)
    val scale = roundedScale(points, type.name)
    val (primary, secondary) = vitalChartColors(type.name)
    val selected = points.firstOrNull { (it.readingId to it.timestamp) == selectedId }
    val axisWidth = maxOf(40.dp, 30.dp * LocalDensity.current.fontScale)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (range in listOf(7, 30, 90)) {
                FilterChip(selected = days == range, onClick = { days = range }, label = { Text("${range}D") })
            }
            FilterChip(selected = !table, onClick = { table = false }, label = { Text("Chart") })
            FilterChip(selected = table, onClick = { table = true }, label = { Text("Table") })
        }
        if (points.isEmpty()) Text("No readings in this period. Add a reading or choose a longer period.")
        else if (table) {
            for (item in points.asReversed()) {
                ListItem(headlineContent = { Text(readingText(item)) },
                    supportingContent = { Text(listOfNotNull(item.recordedAt, item.contextLabel).joinToString("\n")) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.White))
                HorizontalDivider()
            }
        } else {
            Text(type.unit, style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.width(axisWidth).height(220.dp).padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.SpaceBetween) {
                    for (i in 0..4) {
                        Text(java.math.BigDecimal.valueOf(scale.high - i * (scale.high - scale.low) / 4)
                            .setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                VitalTrendPlot(points, type, Modifier.weight(1f).height(220.dp), selected, true) {
                    selectedId = it.readingId to it.timestamp
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = axisWidth + 18.dp, end = 10.dp),
                horizontalArrangement = if (scale.span == 0L) Arrangement.Center else Arrangement.SpaceBetween) {
                val format = SimpleDateFormat("MM/dd", Locale.US)
                Text(format.format(Date(points.first().timestamp)), style = MaterialTheme.typography.bodySmall,
                    color = androidx.compose.ui.graphics.Color(0xFF0F172A))
                if (scale.span > 0L) Text(format.format(Date(points.last().timestamp)), style = MaterialTheme.typography.bodySmall,
                    color = androidx.compose.ui.graphics.Color(0xFF0F172A))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    type.secondValueLabel != null -> {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Canvas(Modifier.size(10.dp)) { drawCircle(primary) }
                            Text("Systolic", color = androidx.compose.ui.graphics.Color(0xFF0F172A), style = MaterialTheme.typography.labelLarge)
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Canvas(Modifier.size(10.dp)) { drawCircle(secondary) }
                            Text("Diastolic", color = androidx.compose.ui.graphics.Color(0xFF0F172A), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    type.name.contains("glucose", true) -> {
                        listOf("●" to "Fasting", "■" to "Before meal", "▲" to "After meal", "●" to "Other / unspecified").forEach { (marker, label) ->
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(marker, color = primary,
                                    style = MaterialTheme.typography.labelLarge)
                                Text(label, color = androidx.compose.ui.graphics.Color(0xFF0F172A), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
            selected?.let { item ->
                Text(readingText(item), style = MaterialTheme.typography.headlineMedium,
                    color = if (item.isAbnormal) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                Text(item.recordedAt, style = MaterialTheme.typography.bodyMedium)
                readingComparison(readings, item)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                item.contextLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (item.isAbnormal) Text("Health alert", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelLarge)
                val index = points.indexOf(item)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    PhmsTextButton(enabled = index > 0, onClick = { selectedId = points[index - 1].readingId to points[index - 1].timestamp }) { Text("Previous") }
                    PhmsTextButton(enabled = index < points.lastIndex, onClick = { selectedId = points[index + 1].readingId to points[index + 1].timestamp }) { Text("Next") }
                }
            }
            if (selected == null && points.size > 1) PhmsTextButton(onClick = {
                selectedId = points.last().readingId to points.last().timestamp
            }) { Text("Inspect readings") }
        }
    }
}

internal fun readingText(item: VitalReadingItem) =
    "${item.value}${item.secondValue?.let { " / $it" } ?: ""} ${item.unit}"

internal fun latestRecordedReading(readings: List<VitalReadingItem>) =
    readings.maxWithOrNull(compareBy<VitalReadingItem> { it.timestamp }.thenBy { it.readingId })

internal fun readingComparison(readings: List<VitalReadingItem>, current: VitalReadingItem): String? {
    val history = readings.filter { it.typeName == current.typeName }
        .sortedWith(compareBy<VitalReadingItem> { it.timestamp }.thenBy { it.readingId })
    val index = history.indexOf(current)
    val previous = history.getOrNull(index - 1) ?: return null
    if (current.unit != previous.unit) return null
    val value = chartValue(current) ?: return null
    val before = chartValue(previous) ?: return null
    val precision = if (current.typeName.contains("temperature", true)) 1 else 2
    val primary = com.cse3310.projecthealthmonitoringsystem.ui.components.measurementComparison(value, before, current.unit, precision) ?: return null
    val second = chartValue(current, true)
    val previousSecond = chartValue(previous, true)
    return if (second != null && previousSecond != null)
        "Systolic: $primary\nDiastolic: ${com.cse3310.projecthealthmonitoringsystem.ui.components.measurementComparison(second, previousSecond, current.unit, precision)}"
    else primary
}

internal fun supportedVital(name: String) = name.isNotBlank() &&
    !com.cse3310.projecthealthmonitoringsystem.validation.HealthValidation.retiredVital(name)

internal fun chartReadings(readings: List<VitalReadingItem>, days: Int, now: Long): List<VitalReadingItem> =
    readings.filter { it.timestamp in (now - days * 86_400_000L)..now && chartValue(it)?.isFinite() == true }
        .sortedWith(compareBy<VitalReadingItem> { it.timestamp }.thenBy { it.readingId })

internal fun chartValue(item: VitalReadingItem, secondary: Boolean = false): Double? =
    if (secondary) item.secondaryNumeric ?: item.secondValue?.toDoubleOrNull()
    else item.primaryNumeric ?: item.value.toDoubleOrNull()

// Both chart scales use the same finite primary and secondary values.
private fun chartValues(points: List<VitalReadingItem>): List<Double> {
    val values = mutableListOf<Double>()
    for (item in points) {
        val primary = chartValue(item)
        val secondary = chartValue(item, true)
        if (primary != null && primary.isFinite()) values.add(primary)
        if (secondary != null && secondary.isFinite()) values.add(secondary)
    }
    return values
}

internal data class ChartScale(val low: Double, val high: Double, val first: Long, val span: Long)
internal fun chartScale(points: List<VitalReadingItem>): ChartScale {
    val values = chartValues(points)
    val min = values.minOrNull() ?: 0.0
    val max = values.maxOrNull() ?: 1.0
    val padding = max((max - min) * .12, .5)
    return ChartScale(min - padding, max + padding, points.firstOrNull()?.timestamp ?: 0L,
        ((points.lastOrNull()?.timestamp ?: 0L) - (points.firstOrNull()?.timestamp ?: 0L)).coerceAtLeast(0L))
}
internal fun chartPosition(item: VitalReadingItem, value: Double, scale: ChartScale,
    width: Float, height: Float, inset: Float): Pair<Float, Float> {
    val availableWidth = (width - 2 * inset).coerceAtLeast(1f)
    val availableHeight = (height - 2 * inset).coerceAtLeast(1f)
    val x = if (scale.span == 0L) width / 2 else
        inset + ((item.timestamp - scale.first).toDouble() / scale.span).toFloat() * availableWidth
    val fraction = ((value - scale.low) / (scale.high - scale.low)).toFloat()
    val y = height - inset - fraction * availableHeight
    return x to y
}

// Check both blood-pressure values when finding the closest reading.
internal fun nearestChartReading(points: List<VitalReadingItem>, scale: ChartScale,
    width: Float, height: Float, inset: Float, x: Float, y: Float): Int? {
    var nearest: Int? = null
    var shortestDistance = Double.POSITIVE_INFINITY
    for (index in points.indices) {
        val values = listOfNotNull(chartValue(points[index]), chartValue(points[index], true))
        for (value in values) {
            if (!value.isFinite()) continue
            val position = chartPosition(points[index], value, scale, width, height, inset)
            val dx = position.first - x
            val dy = position.second - y
            val distance = (dx * dx + dy * dy).toDouble()
            if (distance < shortestDistance) {
                nearest = index
                shortestDistance = distance
            }
        }
    }
    return nearest
}

internal enum class ReadingPeriod(val label: String, val days: Int?) {
    WEEK("Last 7 days", 7), MONTH("Last 30 days", 30), QUARTER("Last 90 days", 90),
    ALL("All records", null), CUSTOM("Custom date range", null)
}
internal data class ReadingWindow(val start: Long, val end: Long, val label: String) {
    fun contains(item: VitalReadingItem) = item.timestamp in start..end
}
internal fun readingWindow(period: ReadingPeriod, from: Long, to: Long, now: Long): ReadingWindow {
    val start = when (period) {
        ReadingPeriod.CUSTOM -> from
        ReadingPeriod.ALL -> Long.MIN_VALUE
        else -> now - period.days!! * 86_400_000L
    }
    val end = if (period == ReadingPeriod.CUSTOM) minOf(to, now) else now
    val date = SimpleDateFormat("MM/dd/yyyy", Locale.US)
    val label = if (period == ReadingPeriod.ALL) "All records through ${date.format(Date(end))}"
        else "${date.format(Date(start))} – ${date.format(Date(end))}"
    return ReadingWindow(start, end, label)
}
internal fun dayBoundary(time: Long, end: Boolean = false): Long {
    val calendar = Calendar.getInstance()
    calendar.timeInMillis = time
    calendar.set(Calendar.HOUR_OF_DAY, if (end) 23 else 0)
    calendar.set(Calendar.MINUTE, if (end) 59 else 0)
    calendar.set(Calendar.SECOND, if (end) 59 else 0)
    calendar.set(Calendar.MILLISECOND, if (end) 999 else 0)
    return calendar.timeInMillis
}

@Composable
internal fun ReadingRangeSelector(period: ReadingPeriod, from: Long, to: Long,
    onValidityChange: (Boolean) -> Unit = {}, onChange: (ReadingPeriod, Long, Long) -> Unit) {
    var fromValid by remember { mutableStateOf(true) }
    var toValid by remember { mutableStateOf(true) }
    SideEffect { onValidityChange(period != ReadingPeriod.CUSTOM || (fromValid && toValid && from <= to)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in ReadingPeriod.entries) {
            FilterChip(selected = period == choice, onClick = { onChange(choice, from, to) },
                label = { Text(choice.label, color = Color(0xFF0F172A)) })
        }
    }
    if (period == ReadingPeriod.CUSTOM) {
        PhmsDateInput(from, { date -> if (date != null) onChange(period, dayBoundary(date), to) },
            "From", maxDate = System.currentTimeMillis(), onValidityChange = { fromValid = it })
        PhmsDateInput(to, { date -> if (date != null) onChange(period, from, dayBoundary(date, true)) },
            "To", minDate = from, maxDate = System.currentTimeMillis(), onValidityChange = { toValid = it })
        if (from > to) Text("Choose an end date on or after the start date.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun ReadingHistoryRows(readings: List<VitalReadingItem>) {
    for (item in readings) {
        ListItem(headlineContent = { Text(readingText(item), color = if (item.isAbnormal) MaterialTheme.colorScheme.error else Color(0xFF0F172A)) },
            supportingContent = {
                Column {
                    Text(listOfNotNull(item.recordedAt, item.contextLabel).joinToString("\n"), color = Color(0xFF0F172A))
                    if (item.notes.isNotBlank()) Text(item.notes, color = Color(0xFF0F172A))
                }
            },
            trailingContent = { if (item.isAbnormal) Icon(Icons.Outlined.WarningAmber, "Abnormal reading", tint = MaterialTheme.colorScheme.error) },
            colors = ListItemDefaults.colors(containerColor = Color.White))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    }
}
@Composable
internal fun ReadingHistoryPreview(type: VitalTypeOption, readings: List<VitalReadingItem>, onSeeAll: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Reading history", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        PhmsTextButton(onClick = onSeeAll) { Text("See all") }
    }
    if (readings.isEmpty()) Text("Add your first ${type.name.lowercase()} reading to start your history.")
    ReadingHistoryRows(readings.sortedWith(compareByDescending<VitalReadingItem> { it.timestamp }.thenByDescending { it.readingId }).take(5))
}
@Composable
internal fun VitalReadingHistory(type: VitalTypeOption, readings: List<VitalReadingItem>, onBack: () -> Unit) {
    var period by remember(type.id) { mutableStateOf(ReadingPeriod.ALL) }
    var from by remember(type.id) { mutableLongStateOf(dayBoundary(System.currentTimeMillis() - 6 * 86_400_000L)) }
    var to by remember(type.id) { mutableLongStateOf(dayBoundary(System.currentTimeMillis(), true)) }
    PhmsPage {
        PhmsScreenHeader("${type.name} history", icon = vitalIconFor(type.name), onBack = onBack)
        ReadingRangeSelector(period, from, to) { selectedPeriod, start, end ->
            period = selectedPeriod
            from = start
            to = end
        }
        val window = readingWindow(period, from, to, System.currentTimeMillis())
        val visible = readings.filter(window::contains).sortedWith(
            compareByDescending<VitalReadingItem> { it.timestamp }.thenByDescending { it.readingId })
        Text(window.label, style = MaterialTheme.typography.bodyMedium)
        if (visible.isEmpty()) Text("No readings in this period. Choose a different date range.")
        ReadingHistoryRows(visible)
    }
}
