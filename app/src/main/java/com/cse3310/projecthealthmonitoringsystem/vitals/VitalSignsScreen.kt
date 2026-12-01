// Display and save the current user's vital readings.

package com.cse3310.projecthealthmonitoringsystem.vitals

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cse3310.projecthealthmonitoringsystem.data.entity.Alert
import com.cse3310.projecthealthmonitoringsystem.data.entity.VitalType
import com.cse3310.projecthealthmonitoringsystem.monitoring.CurrentUser
import com.cse3310.projecthealthmonitoringsystem.monitoring.phms
import com.cse3310.projecthealthmonitoringsystem.settings.*
import com.cse3310.projecthealthmonitoringsystem.ui.components.*
import com.cse3310.projecthealthmonitoringsystem.validation.GlucoseContext
import com.cse3310.projecthealthmonitoringsystem.validation.HealthValidation
import com.cse3310.projecthealthmonitoringsystem.validation.VitalAssessment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

data class VitalTypeOption(val id: Long, val name: String, val unit: String,
    val primaryValueLabel: String = "Reading", val secondValueLabel: String? = null,
    val normalMin: Double? = null, val normalMax: Double? = null,
    val secondaryMin: Double? = null, val secondaryMax: Double? = null)
data class VitalEntryRequest(val typeId: Long, val value: Double, val second: Double?, val unit: String,
    val recordedAt: Long, val context: GlucoseContext)
data class VitalReadingItem(val typeName: String, val value: String, val unit: String,
    val secondValue: String? = null, val recordedAt: String, val isAbnormal: Boolean, val timestamp: Long = 0L,
    val contextLabel: String? = null, val readingId: Long = 0L,
    val primaryNumeric: Double? = null, val secondaryNumeric: Double? = null, val notes: String = "")

internal fun vitalNoteText(note: String): String {
    for (context in GlucoseContext.entries) {
        val prefix = "PHMS_GLUCOSE_CONTEXT=${context.name}\n"
        if (note.startsWith(prefix)) return note.removePrefix(prefix)
    }
    return note
}

@Composable
fun VitalSignsRoute(onNotifyContact: (Long) -> Unit = {}) {
    val app = LocalContext.current.phms()
    val repository = app.vitalsRepository
    val userId = CurrentUser.userId
    val prefs = rememberMeasurementPreferences()
    val profile by remember(app, userId) { app.authRepository.observeProfile(userId) }.collectAsState(initial = null)
    val types by remember(repository) { repository.observeVitalTypes() }.collectAsState(emptyList())
    val records by remember(repository, userId) { repository.observeVitalSigns(userId) }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var savedVersion by remember { mutableIntStateOf(0) }
    var savedAlert by remember(userId) { mutableStateOf<Alert?>(null) }

    val typeOptions = types.map { type ->
        VitalTypeOption(
            id = type.vitalTypeId, name = type.name,
            unit = MeasurementUnits.displayUnit(type.name, type.unit, prefs),
            primaryValueLabel = if (type.secondaryLabel != null) "Systolic" else "Reading",
            secondValueLabel = type.secondaryLabel,
            normalMin = MeasurementUnits.displayVital(type.normalMin, type.name, type.unit, prefs),
            normalMax = MeasurementUnits.displayVital(type.normalMax, type.name, type.unit, prefs),
            secondaryMin = type.secondaryMin, secondaryMax = type.secondaryMax
        )
    }
    val readingItems = records.map { record ->
        val vital = record.vital
        val value = MeasurementUnits.displayVital(vital.value, record.typeName, record.unit, prefs)
        val glucoseContext = GlucoseContext.fromNote(vital.note)
        VitalReadingItem(
            typeName = record.typeName,
            value = VitalAssessment.number(value, MeasurementUnits.temperature(record.typeName)),
            unit = MeasurementUnits.displayUnit(record.typeName, record.unit, prefs),
            secondValue = vital.secondaryValue?.let { VitalAssessment.number(it) },
            recordedAt = VitalAssessment.date(vital.recordedAt),
            isAbnormal = vital.isAbnormal, timestamp = vital.recordedAt,
            contextLabel = if (glucoseContext == GlucoseContext.SAVED_RANGE) null else glucoseContext.label,
            readingId = vital.vitalId, primaryNumeric = value, secondaryNumeric = vital.secondaryValue,
            notes = vitalNoteText(vital.note)
        )
    }

    fun saveReading(request: VitalEntryRequest) {
        if (saving) return
        saving = true
        message = null
        saveError = null
        scope.launch {
            try {
                val result = repository.addEnteredVitalSign(userId, request.typeId, request.value,
                    request.unit, request.second, request.recordedAt, request.context)
                if (result == null) {
                    saveError = "This measurement type is no longer available."
                } else {
                    savedVersion++
                    message = if (result.isAbnormal)
                        "Reading saved. Please review your health alert."
                    else "Reading saved."
                    savedAlert = null
                    val alertId = result.alertId
                    if (alertId != null) {
                        // The reading is saved even if its alert cannot be opened.
                        try {
                            savedAlert = app.monitoringRepository.getAlert(userId, alertId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            savedAlert = null
                        }
                        if (savedAlert == null) {
                            message = "Reading saved, but its health alert couldn't be opened. Please review Monitoring."
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saveError = e.message ?: "Couldn't save your reading. Please try again."
            } finally {
                saving = false
            }
        }
    }

    VitalSignsScreen(
        patientName = profile?.name.orEmpty(), vitalTypes = typeOptions, readings = readingItems,
        saving = saving, saveMessage = message, saveError = saveError, savedVersion = savedVersion,
        onMessageShown = { message = null }, onSaveReading = ::saveReading
    )
    val alert = savedAlert
    if (alert != null) {
        AlertDialog(onDismissRequest = { savedAlert = null }, title = { Text("Reading saved - Health alert") },
            text = { Text(com.cse3310.projecthealthmonitoringsystem.monitoring.updatedEmergencyGuidance(alert.message) + "\n\nWould you like to share this with a trusted contact?") },
            confirmButton = { PhmsTextButton(onClick = {
                savedAlert = null
                onNotifyContact(alert.alertId)
            }) { Text("Choose contact") } },
            dismissButton = { PhmsTextButton(onClick = { savedAlert = null }) { Text("Not now") } })
    }
}

@Composable
fun VitalSignsScreen(vitalTypes: List<VitalTypeOption>, readings: List<VitalReadingItem>,
    onSaveReading: (VitalEntryRequest) -> Unit, modifier: Modifier = Modifier,
    saving: Boolean = false, saveMessage: String? = null, savedVersion: Int = 0,
    onMessageShown: () -> Unit = {}, saveError: String? = null, patientName: String = "") {
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var entering by remember { mutableStateOf(false) }
    var trendId by rememberSaveable { mutableStateOf<Long?>(null) }
    var historyId by rememberSaveable { mutableStateOf<Long?>(null) }
    var reporting by rememberSaveable { mutableStateOf(false) }
    val selectableTypes = vitalTypes.filter { supportedVital(it.name) }
    val selected = selectableTypes.firstOrNull { it.id == selectedId } ?: selectableTypes.firstOrNull()
    val filtered = readings.filter { it.typeName == selected?.name }
    val latest = latestRecordedReading(filtered)
    val trendType = selectableTypes.firstOrNull { it.id == trendId }
    val historyType = selectableTypes.firstOrNull { it.id == historyId }
    BackHandler(enabled = (historyType != null || reporting || trendType != null) && !entering) {
        if (historyType != null) {
            historyId = null
        } else if (reporting) {
            reporting = false
        } else {
            trendId = null
        }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(savedVersion) { if (savedVersion > 0) entering = false }
    LaunchedEffect(saveMessage) {
        if (saveMessage != null) {
            snackbar.showSnackbar(saveMessage)
            onMessageShown()
        }
    }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(onSurface = Color(0xFF0F172A),
        onSurfaceVariant = Color(0xFF0F172A), onBackground = Color(0xFF0F172A))) {
        Box(modifier.fillMaxSize()) {
            if (historyType != null) {
                VitalReadingHistory(historyType, readings.filter { it.typeName == historyType.name }) { historyId = null }
            } else if (reporting) {
                HealthReportScreen(patientName, selectableTypes, readings) { reporting = false }
            } else if (trendType != null) {
                VitalTrendDetail(trendType, readings.filter { it.typeName == trendType.name },
                    onBack = { trendId = null }, onAdd = { entering = true }, onSeeAll = { historyId = trendType.id })
            } else PhmsPage(Modifier.padding(bottom = 12.dp)) {
                MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(primaryContainer = androidx.compose.ui.graphics.Color(0xFF065F46),
                    onPrimaryContainer = androidx.compose.ui.graphics.Color.White)) {
                    PhmsScreenHeader("Vital signs", "Your readings, over time.", PhmsIcons.Vitals)
                }
                PhmsOutlinedButton(onClick = { reporting = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Description, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Generate health report")
                }
                PhmsSectionHeader("Readings")
                if (selected == null) {
                    PhmsEmptyStateCard("No measurement types", "Add supported measurements in providers & pharmacies.", PhmsIcons.Vitals)
                } else {
                    PhmsCard(colors = CardDefaults.outlinedCardColors(containerColor = Color.White)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box {
                                PhmsOutlinedButton(onClick = { choosing = true },
                                    modifier = Modifier.fillMaxWidth().testTag("vital-type selector")) {
                                    Icon(vitalIconFor(selected.name), null)
                                    Text(selected.name, Modifier.weight(1f).padding(horizontal = 12.dp))
                                    Icon(Icons.Outlined.ExpandMore, null)
                                }
                                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                                    for (type in selectableTypes) {
                                        DropdownMenuItem(text = { Text(type.name) }, leadingIcon = { Icon(vitalIconFor(type.name), null) },
                                            onClick = {
                                                selectedId = type.id
                                                choosing = false
                                            })
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(primaryContainer = Color(0xFF065F46), onPrimaryContainer = Color.White)) {
                                    PhmsIconBadge(vitalIconFor(selected.name))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Latest ${selected.name.lowercase()}", style = MaterialTheme.typography.bodyMedium)
                                    val latestText = if (latest == null) "No reading yet" else {
                                        val second = latest.secondValue
                                        val value = if (second == null) latest.value else "${latest.value}/$second"
                                        "$value ${latest.unit}"
                                    }
                                    Text(latestText,
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = if (latest?.isAbnormal == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                            latest?.let {
                                Text(it.recordedAt, style = MaterialTheme.typography.bodyMedium)
                                readingComparison(filtered, it)?.let { comparison -> Text(comparison, style = MaterialTheme.typography.bodyMedium) }
                                if (it.isAbnormal) Text("Review your health alert", color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelLarge)
                            }
                            Button(onClick = { entering = true }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Add reading")
                            }
                        }
                    }
                    ReadingHistoryPreview(selected, filtered) { historyId = selected.id }
                }
                Spacer(Modifier.height(12.dp))
                HealthTrends(selectableTypes, readings) { trendId = it.id }
                Spacer(Modifier.height(48.dp))
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).imePadding())
        }
        val entryType = trendType ?: selected
        if (entering && entryType != null) VitalEntryDialog(entryType, saving, saveError, onDismiss = { entering = false }, onSave = onSaveReading)
    }
}
@Composable
private fun HealthTrends(types: List<VitalTypeOption>, readings: List<VitalReadingItem>,
    onOpen: (VitalTypeOption) -> Unit) {
    PhmsSectionHeader("Health trends")
    for (row in types.chunked(2)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (type in row) {
                val history = readings.filter { it.typeName == type.name }
                val latest = latestRecordedReading(history)
                val points = chartReadings(history, 90, System.currentTimeMillis())
                OutlinedCard(onClick = { onOpen(type) }, modifier = Modifier.weight(1f).fillMaxHeight(),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Color(0xFFE8E1D8)),
                    colors = CardDefaults.outlinedCardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(
                            primaryContainer = Color(0xFF065F46), onPrimaryContainer = Color.White)) {
                            PhmsIconBadge(vitalIconFor(type.name))
                        }
                        Text(type.name, modifier = Modifier.heightIn(min = 48.dp),
                            style = MaterialTheme.typography.titleMedium)
                        if (points.isNotEmpty()) VitalTrendPlot(points, type, Modifier.fillMaxWidth().height(60.dp))
                        else Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                            Text("No trend yet", style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(latest?.let(::readingText) ?: "No readings yet",
                            style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            color = if (latest?.isAbnormal == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.weight(1f))
                        PhmsOutlinedButton(onClick = { onOpen(type) }) {
                            Text("View trend", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun VitalTrendDetail(type: VitalTypeOption, readings: List<VitalReadingItem>,
    onBack: () -> Unit, onAdd: () -> Unit, onSeeAll: () -> Unit) {
    val latest = latestRecordedReading(readings)
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(
        background = Color.White, surface = Color.White, surfaceContainer = Color.White,
        primaryContainer = Color(0xFF065F46), onPrimaryContainer = Color.White)) {
        Surface(color = Color.White, modifier = Modifier.fillMaxSize()) {
            PhmsPage {
                PhmsScreenHeader(type.name, icon = vitalIconFor(type.name), onBack = onBack)
                Text("Latest reading", style = MaterialTheme.typography.bodyMedium)
                Text(latest?.let(::readingText) ?: "No reading yet", style = MaterialTheme.typography.headlineMedium,
                    color = if (latest?.isAbnormal == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                latest?.let {
                    Text(it.recordedAt, style = MaterialTheme.typography.bodyMedium)
                    readingComparison(readings, it)?.let { comparison -> Text(comparison, style = MaterialTheme.typography.bodyMedium) }
                }
                Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text("Add reading")
                }
                VitalHistoryChart(readings, type)
                ReadingHistoryPreview(type, readings, onSeeAll)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun VitalEntryDialog(type: VitalTypeOption, saving: Boolean, saveError: String?, onDismiss: () -> Unit,
    onSave: (VitalEntryRequest) -> Unit) {
    var readingText by remember(type.id) { mutableStateOf("") }
    var secondaryReadingText by remember(type.id) { mutableStateOf("") }
    var attempted by remember { mutableStateOf(false) }
    var agreed by remember(type.id) { mutableStateOf(false) }
    val initialRecordedAt = remember(type.id) { System.currentTimeMillis() }
    var recordedAt by remember(type.id) { mutableLongStateOf(initialRecordedAt) }
    var recordedDateValid by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<VitalEntryRequest?>(null) }
    var glucoseContext by remember(type.id) { mutableStateOf(GlucoseContext.SAVED_RANGE) }
    var chooseContext by remember { mutableStateOf(false) }
    val reference = VitalType(type.id, type.name, type.unit, type.normalMin ?: -Double.MAX_VALUE,
        type.normalMax ?: Double.MAX_VALUE, type.secondValueLabel, type.secondaryMin, type.secondaryMax)
    val readingValue = readingText.toDoubleOrNull()
    val secondaryValue = secondaryReadingText.toDoubleOrNull()
    val issue = HealthValidation.vital(type.name, type.unit, readingValue, secondaryValue, type.secondValueLabel != null)
    val changed = readingText.isNotEmpty() || secondaryReadingText.isNotEmpty() || recordedAt != initialRecordedAt ||
        !recordedDateValid || glucoseContext != GlucoseContext.SAVED_RANGE || agreed
    val dismiss = rememberGuardedDismiss(changed, saving, onDismiss)
    fun submit() {
        attempted = true
        if (issue != null || !recordedDateValid || !agreed) return
        val request = VitalEntryRequest(type.id, readingValue!!, secondaryValue, type.unit, recordedAt, glucoseContext)
        // Ask the user to check an abnormal value before saving it.
        if (VitalAssessment.isAbnormal(reference, readingValue, secondaryValue, glucoseContext)) {
            pending = request
        } else {
            onSave(request)
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Add ${type.name.lowercase()}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                PhmsTextField(readingText, { readingText = it }, enabled = !saving,
                    label = { Text("${type.primaryValueLabel} (${type.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = attempted && issue != null && issue.field != "Diastolic",
                    supportingText = { if (attempted && issue != null && issue.field != "Diastolic") Text(issue.message) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                if (type.secondValueLabel != null) PhmsTextField(secondaryReadingText, { secondaryReadingText = it }, enabled = !saving,
                    label = { Text("${type.secondValueLabel} (${type.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = attempted && issue?.field == "Diastolic",
                    supportingText = { if (attempted && issue?.field == "Diastolic") Text(issue.message) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                if (type.name.contains("glucose", true)) {
                    Box {
                        PhmsOutlinedButton(enabled = !saving, onClick = { chooseContext = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(glucoseContext.label)
                        }
                        DropdownMenu(expanded = chooseContext, onDismissRequest = { chooseContext = false }) {
                            for (option in GlucoseContext.entries) {
                                DropdownMenuItem(text = { Text(option.label) },
                                    onClick = {
                                        glucoseContext = option
                                        chooseContext = false
                                    })
                            }
                        }
                    }
                    Text(VitalAssessment.contextHelp(glucoseContext), style = MaterialTheme.typography.bodyMedium)
                }
                PhmsDateInput(recordedAt, { date -> if (date != null) recordedAt = date }, "Date recorded",
                    minDate = 1, maxDate = System.currentTimeMillis(), enabled = !saving, onValidityChange = { recordedDateValid = it })
                Text("Check the units on your device before saving.", style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = agreed, enabled = !saving, onCheckedChange = { agreed = it },
                        modifier = Modifier.testTag("vital agreement"))
                    Text("I agree to PHMS using this information.", Modifier.weight(1f))
                }
            }
        },
        confirmButton = { PhmsTextButton(enabled = !saving && recordedDateValid && agreed, onClick = { submit() }) { Text(if (saving) "Saving…" else "Save reading") } },
        dismissButton = { PhmsTextButton(enabled = !saving, onClick = dismiss) { Text("Cancel") } })
    val request = pending
    if (request != null) {
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Double check this reading") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(VitalAssessment.reading(type.name, request.unit, request.value, request.second))
                    Text("This reading is outside the selected range. Please check it before saving. A health alert will be created.")
                    VitalAssessment.urgentAdvice(type.name, request.unit, request.value, request.second)?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { PhmsTextButton(enabled = !saving, onClick = { pending = null; onSave(request) }) { Text("Save reading") } },
            dismissButton = { PhmsTextButton(onClick = { pending = null }) { Text("Check reading") } })
    }
}

internal fun vitalIconFor(name: String) = when {
    name.contains("temperature", true) -> Icons.Outlined.Thermostat
    name.contains("respiratory", true) -> Icons.Outlined.Air
    name.contains("pain", true) -> Icons.Outlined.SentimentDissatisfied
    name.contains("glucose", true) -> PhmsIcons.Glucose
    name.contains("cholesterol", true) -> Icons.Outlined.Science
    name.contains("pressure", true) -> PhmsIcons.BloodPressure
    else -> PhmsIcons.Vitals
}
