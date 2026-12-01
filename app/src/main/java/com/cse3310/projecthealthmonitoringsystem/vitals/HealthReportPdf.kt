// Create and print PDF health reports.

package com.cse3310.projecthealthmonitoringsystem.vitals

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.graphics.toArgb

internal data class HealthReportSnapshot(
    val owner: String, val patientName: String, val generatedAt: Long,
    val window: ReadingWindow, val types: List<VitalTypeOption>, val readings: List<VitalReadingItem>,
    val includeVaccinations: Boolean = false,
    val vaccinations: List<com.cse3310.projecthealthmonitoringsystem.data.entity.Vaccination> = emptyList()
)
internal fun healthReportSnapshot(owner: String, name: String, window: ReadingWindow,
    types: List<VitalTypeOption>, readings: List<VitalReadingItem>, now: Long,
    vaccinations: List<com.cse3310.projecthealthmonitoringsystem.data.entity.Vaccination> = emptyList(),
    includeVaccinations: Boolean = false): HealthReportSnapshot {
    val selectedTypes = types.filter { supportedVital(it.name) }
    val selectedReadings = readings.filter { item ->
        selectedTypes.any { it.name == item.typeName } && window.contains(item)
    }
        .sortedWith(compareByDescending<VitalReadingItem> { it.timestamp }.thenByDescending { it.readingId })
    val selectedVaccinations = mutableListOf<com.cse3310.projecthealthmonitoringsystem.data.entity.Vaccination>()
    val dates = com.cse3310.projecthealthmonitoringsystem.data.repository.VaccinationDates
    // Include only curr user's vaccinations inside the reporting period
    if (includeVaccinations) {
        for (record in vaccinations) {
            if (record.userId != owner || dates.parse(record.receivedDate) == null) continue
            if (window.start != Long.MIN_VALUE && record.receivedDate < dates.iso(window.start)) continue
            if (record.receivedDate > dates.iso(minOf(window.end, now))) continue
            selectedVaccinations.add(record)
        }
        selectedVaccinations.sortWith(
            compareByDescending<com.cse3310.projecthealthmonitoringsystem.data.entity.Vaccination> { it.receivedDate }
                .thenByDescending { it.vaccinationId })
    }
    return HealthReportSnapshot(owner, name.ifBlank { "Name not provided" }, now, window,
        selectedTypes, selectedReadings, includeVaccinations, selectedVaccinations)
}

// Display units come from the Vital Signs screen.
internal fun writeHealthReport(context: Context, report: HealthReportSnapshot): File {
    val directory = File(context.cacheDir, "health_reports").apply { mkdirs() }
    val file = File(directory, "PHMS_health_report-${java.util.UUID.randomUUID()}.pdf")
    val document = PdfDocument()
    val ink = Color.rgb(15, 23, 42)
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textSize = 11f; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    var pageNumber = 0
    var page: PdfDocument.Page? = null
    var cursorY = 0f
    fun finishPage() {
        val currentPage = page
        if (currentPage != null) {
            currentPage.canvas.drawText("PHMS - Patient recorded information - Page $pageNumber", 36f, 816f, textPaint)
            document.finishPage(currentPage)
        }
        page = null
    }
    fun startNewPage() {
        finishPage()
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
        page!!.canvas.drawColor(Color.WHITE)
        page!!.canvas.drawRect(36f, 24f, 559f, 28f, Paint().apply { color = Color.rgb(6, 95, 70) })
        page!!.canvas.drawText("PHMS - My Health Report", 36f, 48f, textPaint)
        cursorY = 72f
    }
    fun ensureSpace(height: Float) { if (page == null || cursorY + height > 790f) startNewPage() }
    fun writeLine(value: String, heading: Boolean = false) {
        textPaint.textSize = if (heading) 15f else 11f
        textPaint.typeface = Typeface.create("sans-serif", if (heading) Typeface.BOLD else Typeface.NORMAL)
        for (paragraph in value.split('\n')) {
            var remaining = paragraph
            do {
                ensureSpace(if (heading) 23f else 17f)
                val count = if (remaining.isEmpty()) 0 else textPaint.breakText(remaining, true, 523f, null).coerceAtLeast(1)
                page!!.canvas.drawText(remaining.take(count), 36f, cursorY, textPaint)
                cursorY += if (heading) 23f else 17f
                remaining = remaining.drop(count)
            } while (remaining.isNotEmpty())
        }
        textPaint.textSize = 11f
        textPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    try {
        startNewPage()
        val dateFormatter = SimpleDateFormat("MM/dd/yyyy · h:mm a", Locale.US)
        writeLine("Patient: ${report.patientName}", true)
        writeLine("Generated: ${dateFormatter.format(Date(report.generatedAt))}")
        writeLine("Reporting period: ${report.window.label}")
        writeLine("Patient recorded health information.")
        writeLine("Abnormal indicators reflect existing saved records, not a new assessment.")
        for (type in report.types) {
            cursorY += 12
            ensureSpace(80f)
            writeLine(type.name, true)
            val records = report.readings.filter { it.typeName == type.name }
            if (records.isEmpty()) writeLine("No recorded readings in this period.")
            else {
                writeLine("Latest in reporting period: ${readingText(records.first())}")
                writeLine(records.first().recordedAt)
                val points = records.asReversed().filter { chartValue(it)?.isFinite() == true }
                if (points.size >= 2) {
                    ensureSpace(170f)
                    drawReportChart(page!!.canvas, points, type, cursorY, textPaint)
                    cursorY += 166f
                }
                writeLine("Measurement history", true)
                for (item in records) {
                    writeLine("${readingText(item)} · ${item.recordedAt}${if (item.isAbnormal) " · ABNORMAL" else ""}")
                    item.contextLabel?.let { writeLine("Context: $it") }
                    if (item.notes.isNotBlank()) writeLine("Notes: ${item.notes}")
                }
            }
        }
        if (report.includeVaccinations) {
            cursorY += 12
            writeLine("Vaccinations", true)
            if (report.vaccinations.isEmpty()) writeLine("No vaccination records in this reporting period.")
            for (record in report.vaccinations) {
                ensureSpace(70f)
                vaccinationReportLines(record).forEach { writeLine(it) }
                cursorY += 8
            }
        }
        finishPage()
        file.outputStream().use { document.writeTo(it) }
        return file
    } catch (failure: Throwable) {
        file.delete()
        throw failure
    } finally { document.close() }
}

private fun drawReportChart(canvas: Canvas, points: List<VitalReadingItem>, type: VitalTypeOption,
    top: Float, label: Paint) {
    val scale = roundedScale(points, type.name)
    val (primary, secondary) = vitalChartColors(type.name)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f; strokeCap = Paint.Cap.ROUND }
    val left = 83f
    val width = 464f
    val height = 104f
    fun point(item: VitalReadingItem, value: Double): PointF {
        val position = chartPosition(item, value, scale, width, height, 5f)
        return PointF(left + position.first, top + position.second)
    }
    for (i in 0..4) {
        val yy = top + 5 + i * (height - 10) / 4
        paint.color = Color.rgb(235, 238, 241)
        canvas.drawLine(left, yy, left + width, yy, paint)
        canvas.drawText(java.math.BigDecimal.valueOf(scale.high - i * (scale.high - scale.low) / 4)
            .setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(), 36f, yy + 4, label)
    }
    for (second in listOf(false, true)) {
        if (!second || type.secondValueLabel != null) {
            val series = mutableListOf<PointF>()
            for (item in points) {
                val value = chartValue(item, second)
                if (value != null && value.isFinite()) series.add(point(item, value))
            }
            paint.color = (if (second) secondary else primary).toArgb()
            if (!type.name.contains("glucose", true)) series.zipWithNext().forEach { (a, b) ->
                canvas.drawLine(a.x, a.y, b.x, b.y, paint)
            }
            series.forEach { canvas.drawCircle(it.x, it.y, 2.5f, paint) }
        }
    }

    val date = SimpleDateFormat("MM/dd/yyyy", Locale.US)
    canvas.drawText(date.format(Date(points.first().timestamp)), left, top + 126f, label)
    val end = date.format(Date(points.last().timestamp))
    canvas.drawText(end, left + width - label.measureText(end), top + 126f, label)
    canvas.drawText(type.unit + if (type.secondValueLabel != null) " · Coral: systolic · Blue: diastolic" else "",
        36f, top + 148f, label)
}

internal fun vaccinationReportLines(record: com.cse3310.projecthealthmonitoringsystem.data.entity.Vaccination): List<String> {
    val dates = com.cse3310.projecthealthmonitoringsystem.data.repository.VaccinationDates
    val lines = mutableListOf(record.name, "Received: ${dates.label(record.receivedDate)}")
    if (record.doseNumber != null) lines.add("Dose: ${record.doseNumber}")
    if (record.providerOrPharmacy.isNotBlank()) lines.add("Provider or pharmacy: ${record.providerOrPharmacy}")
    if (record.location.isNotBlank()) lines.add("Location: ${record.location}")
    if (record.nextDoseDate != null) lines.add("User entered next dose date: ${dates.label(record.nextDoseDate)}")
    if (record.notes.isNotBlank()) lines.add("Notes: ${record.notes}")
    return lines
}
internal class HealthReportPrintAdapter(private val file: File, private val authorized: () -> Boolean) : PrintDocumentAdapter() {
    override fun onLayout(oldAttributes: PrintAttributes?, newAttributes: PrintAttributes?,
        cancellationSignal: CancellationSignal?, callback: LayoutResultCallback, extras: android.os.Bundle?) {
        if (cancellationSignal?.isCanceled == true) callback.onLayoutCancelled()
        else if (!authorized()) callback.onLayoutFailed("Please sign in again.")
        else callback.onLayoutFinished(PrintDocumentInfo.Builder("PHMS health report.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true)
    }
    override fun onWrite(pages: Array<out PageRange>?, destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?, callback: WriteResultCallback) {
        if (cancellationSignal?.isCanceled == true) { callback.onWriteCancelled(); return }
        if (!authorized()) { callback.onWriteFailed("Please sign in again."); return }
        try {
            file.inputStream().use { source -> java.io.FileOutputStream(destination.fileDescriptor).use { source.copyTo(it) } }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (_: Exception) { callback.onWriteFailed("Couldn't print the report.") }
    }
}
