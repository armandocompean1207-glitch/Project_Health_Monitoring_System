// Health reports and Android save, email and print actions.

package com.cse3310.projecthealthmonitoringsystem.vitals

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.print.PrintManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.cse3310.projecthealthmonitoringsystem.auth.AccountSession
import com.cse3310.projecthealthmonitoringsystem.monitoring.CurrentUser
import com.cse3310.projecthealthmonitoringsystem.monitoring.phms
import com.cse3310.projecthealthmonitoringsystem.ui.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun HealthReportScreen(patientName: String, types: List<VitalTypeOption>,
    readings: List<VitalReadingItem>, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = CurrentUser.userId
    val vaccinations by remember(owner) { context.phms().vaccinationRepository.observe(owner) }.collectAsState(initial = null as List<com.cse3310.projecthealthmonitoringsystem.data.entity.Vaccination>?)
    var includeVaccinations by remember(owner) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var period by remember(owner) { mutableStateOf(ReadingPeriod.ALL) }
    var from by remember(owner) { mutableLongStateOf(dayBoundary(System.currentTimeMillis() - 29 * 86_400_000L)) }
    var to by remember(owner) { mutableLongStateOf(dayBoundary(System.currentTimeMillis(), true)) }
    var preview by remember(owner) { mutableStateOf<HealthReportSnapshot?>(null) }
    var busy by remember(owner) { mutableStateOf(false) }
    var rangeValid by remember(owner) { mutableStateOf(true) }
    var error by remember(owner) { mutableStateOf<String?>(null) }
    var confirmation by remember(owner) { mutableStateOf<String?>(null) }
    var recipient by rememberSaveable(owner) { mutableStateOf("") }
    var emailOpened by remember(owner) { mutableStateOf(false) }
    var lastAction by remember(owner) { mutableStateOf<String?>(null) }
    val validEmail = recipient.trim().length <= 254 && android.util.Patterns.EMAIL_ADDRESS.matcher(recipient.trim()).matches()
    var download by remember(owner) { mutableStateOf<Pair<HealthReportSnapshot, File>?>(null) }
    fun authorized() = CurrentUser.userId == owner && AccountSession.reminderUser(context) == owner
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val request = download
        download = null
        if (uri != null && request != null) scope.launch {
            busy = true
            try {
                check(authorized() && request.first.owner == owner) { "Please sign in again." }
                withContext(Dispatchers.IO) {
                    check(authorized()) { "Please sign in again." }
                    checkNotNull(context.contentResolver.openOutputStream(uri)).use { output ->
                        request.second.inputStream().use { it.copyTo(output) }
                    }
                }
                android.widget.Toast.makeText(context, "Report saved.", android.widget.Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { error = "Couldn't save the report. Please try again."
            } finally { busy = false }
        }
    }
    // Build the PDF off the main thread, then open the selected Android action.
    fun export(action: String) {
        val report = preview ?: return
        if (busy) return
        if (report.readings.isEmpty()) {
            error = "There are no readings in this report."
            return
        }
        if (action == "Share" && !validEmail) {
            error = "Enter a valid recipient email address."
            return
        }
        val email = recipient.trim()
        lastAction = action
        emailOpened = false
        busy = true
        error = null
        scope.launch {
            try {
                check(authorized() && report.owner == owner) { "Please sign in again." }
                val file = withContext(Dispatchers.IO) { writeHealthReport(context, report) }
                check(authorized()) { "Please sign in again." }
                when (action) {
                    "Download" -> {
                        download = report to file
                        savePdf.launch("PHMS-health-report.pdf")
                    }
                    "Share" -> {
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".healthreports", file)
                        val intent = Intent(Intent.ACTION_SEND)
                        intent.type = "application/pdf"
                        intent.putExtra(Intent.EXTRA_STREAM, uri)
                        intent.putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                        intent.putExtra(Intent.EXTRA_SUBJECT, "PHMS health report")
                        intent.selector = Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", email, null))
                        intent.clipData = ClipData.newRawUri("PHMS health report", uri)
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        check(AccountSession.whileActive(context, owner) {
                            context.startActivity(intent)
                        }) { "Please sign in again." }
                        emailOpened = true
                    }
                    "Print" -> {
                        val manager = context.getSystemService(android.content.Context.PRINT_SERVICE) as PrintManager
                        check(AccountSession.whileActive(context, owner) {
                            manager.print("PHMS health report", HealthReportPrintAdapter(file, ::authorized), null)
                        }) { "Please sign in again." }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: ActivityNotFoundException) {
                error = "No app is available for this action. For email, configure an email app, then retry."
            } catch (failure: Exception) { error = failure.message ?: "Couldn't prepare the report."
            } finally { busy = false }
        }
    }
    PhmsPage {
        PhmsScreenHeader("My Health Report", icon = PhmsIcons.Vitals, onBack = onBack)
        Text("Patient recorded health information.", style = MaterialTheme.typography.bodyMedium)
        ReadingRangeSelector(period, from, to, onValidityChange = { rangeValid = it; if (!it) preview = null }) { selectedPeriod, startDate, endDate ->
            if (!busy) {
                period = selectedPeriod
                from = startDate
                to = endDate
                preview = null
                error = null
            }
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked = includeVaccinations, enabled = !busy, onCheckedChange = {
                includeVaccinations = it
                preview = null
            })
            Text("Include vaccination records", Modifier.weight(1f))
        }
        if (includeVaccinations && vaccinations == null) Text("Loading vaccination records…")
        Button(enabled = !busy && rangeValid && (!includeVaccinations || vaccinations != null) && (period != ReadingPeriod.CUSTOM || from <= to),
            modifier = Modifier.fillMaxWidth(), onClick = {
                val now = System.currentTimeMillis()
                preview = healthReportSnapshot(owner, patientName, readingWindow(period, from, to, now),
                    types, readings, now, vaccinations.orEmpty(), includeVaccinations)
                error = null
            }) { Text(if (preview == null) "Preview report" else "Refresh preview") }
        if (error != null) {
            Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
            if (lastAction == "Share") PhmsOutlinedButton(enabled = !busy && validEmail,
                onClick = { confirmation = "Share" }) { Text("Retry email") }
        }
        if (emailOpened) Text("Email app opened. Complete sending there. PHMS cannot verify whether the email was sent or delivered.")
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val report = preview
        if (report != null) {
            Text("Report preview", style = MaterialTheme.typography.titleLarge)
            Text(report.patientName, style = MaterialTheme.typography.titleMedium)
            Text("Generated ${com.cse3310.projecthealthmonitoringsystem.monitoring.alertDate(report.generatedAt)}")
            Text(report.window.label)
            Text("${report.readings.size} recorded readings", style = MaterialTheme.typography.bodyMedium)
            PhmsTextField(recipient, { recipient = it; emailOpened = false },
                label = { Text("Recipient email") }, singleLine = true, enabled = !busy,
                isError = recipient.isNotEmpty() && !validEmail,
                supportingText = { if (recipient.isNotEmpty() && !validEmail) Text("Enter a valid email address.") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
                modifier = Modifier.fillMaxWidth())
            if (report.readings.isEmpty()) Text("No readings in this period. Choose a different reporting period.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhmsOutlinedButton(enabled = !busy && download == null && report.readings.isNotEmpty(), onClick = { export("Download") }) { Text("Download PDF") }
                PhmsOutlinedButton(enabled = !busy && validEmail && report.readings.isNotEmpty(), onClick = { confirmation = "Share" }) { Text("Share report") }
                PhmsOutlinedButton(enabled = !busy && report.readings.isNotEmpty(), onClick = { confirmation = "Print" }) { Text("Print report") }
            }
            if (report.includeVaccinations) {
                PhmsSectionHeader("Vaccinations")
                if (report.vaccinations.isEmpty()) Text("No vaccination records in this reporting period.")
                report.vaccinations.forEach { record ->
                    PhmsCard(colors = CardDefaults.outlinedCardColors(containerColor = androidx.compose.ui.graphics.Color.White)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            vaccinationReportLines(record).forEach { Text(it) }
                        }
                    }
                }
            }
            report.types.forEach { type ->
                val records = report.readings.filter { it.typeName == type.name }
                PhmsSectionHeader(type.name)
                if (records.isEmpty()) Text("No readings in this period.")
                else {
                    Text("Latest in reporting period: ${readingText(records.first())}", style = MaterialTheme.typography.titleMedium)
                    Text(records.first().recordedAt)
                    val points = records.asReversed().filter { chartValue(it)?.isFinite() == true }
                    if (points.size >= 2) VitalTrendPlot(points, type, Modifier.fillMaxWidth().height(130.dp), showGrid = true)
                    ReadingHistoryRows(records)
                }
            }
        }
    }
    val action = confirmation
    if (action != null) {
        AlertDialog(onDismissRequest = { confirmation = null },
            title = { Text(if (action == "Share") "Share personal health information?" else "Print personal health information?") },
            text = {
                Text((if (action == "Share") "Open an email to ${recipient.trim()} with this PDF attached?\n\n" else "") +
                    "This report contains your name, saved health readings and any vaccination records you selected. Continue only if you trust the recipient or print service.")
            },
            confirmButton = { PhmsTextButton(enabled = !busy && (action != "Share" || validEmail), onClick = { confirmation = null; export(action) }) { Text("Continue") } },
            dismissButton = { PhmsTextButton(onClick = { confirmation = null }) { Text("Cancel") } })
    }
}
