// Create, edit, filter and delete the current user's  notes.

package com.cse3310.projecthealthmonitoringsystem.notes

import com.cse3310.projecthealthmonitoringsystem.ui.components.PhmsTextField as OutlinedTextField

import com.cse3310.projecthealthmonitoringsystem.ui.components.PhmsTextButton as TextButton
import com.cse3310.projecthealthmonitoringsystem.ui.components.PhmsOutlinedButton as OutlinedButton
import com.cse3310.projecthealthmonitoringsystem.ui.components.PhmsCard as OutlinedCard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cse3310.projecthealthmonitoringsystem.data.entity.Note
import com.cse3310.projecthealthmonitoringsystem.monitoring.CurrentUser
import com.cse3310.projecthealthmonitoringsystem.monitoring.phms
import com.cse3310.projecthealthmonitoringsystem.ui.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
enum class NoteCategory(val label: String) {
    DOCTOR_APPOINTMENT("Doctor Appointment"), MEDICATION("Medication"),
    DIET("Diet"), VITAL_SIGNS("Vital Signs"), GENERAL("General")
}

fun noteCategory(body: String): NoteCategory {
    // Read old categories without changing the saved note.
    if (body.startsWith("[PHMS:RECIPES]\n")) return NoteCategory.DIET
    if (body.startsWith("[PHMS:HEALTH]\n")) return NoteCategory.GENERAL
    for (category in NoteCategory.entries) {
        if (body.startsWith("[PHMS:${category.name}]\n")) return category
    }
    return NoteCategory.GENERAL
}

fun noteContent(body: String): String {
    if (body.startsWith("[PHMS:RECIPES]\n")) return body.removePrefix("[PHMS:RECIPES]\n")
    if (body.startsWith("[PHMS:HEALTH]\n")) return body.removePrefix("[PHMS:HEALTH]\n")
    val category = noteCategory(body)
    return body.removePrefix("[PHMS:${category.name}]\n")
}

fun categorizedContent(category: NoteCategory, content: String): String = "[PHMS:${category.name}]\n$content"

private fun dateLabel(time: Long) = SimpleDateFormat("MM/dd/yyyy · h:mm a", Locale.US).format(Date(time))
private fun categoryIcon(category: NoteCategory) = when (category) {
    NoteCategory.DOCTOR_APPOINTMENT -> PhmsIcons.Appointments
    NoteCategory.MEDICATION -> PhmsIcons.Medication
    NoteCategory.DIET -> PhmsIcons.Diet
    NoteCategory.VITAL_SIGNS -> PhmsIcons.Vitals
    NoteCategory.GENERAL -> PhmsIcons.Notes
}
@Composable
fun NotesScreen(onBack: () -> Unit) {
    val repository = LocalContext.current.phms().notesRepository
    val userId = CurrentUser.userId
    val notes by remember(repository, userId) { repository.observeNotes(userId) }.collectAsState(initial = null as List<Note>?)
    var query by rememberSaveable(userId) { mutableStateOf("") }
    var filter by rememberSaveable(userId) { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable(userId) { mutableStateOf<Long?>(null) }
    var editing by rememberSaveable(userId) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selected = notes?.firstOrNull { it.noteId == selectedId }
    val scope = rememberCoroutineScope()

    fun save(title: String, body: String, category: NoteCategory) {
        if (busy) return
        if (title.isBlank() || body.isBlank()) {
            error = "Enter a title and note content."
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                val encoded = categorizedContent(category, body)
                val id = selectedId
                if (id == null) {
                    selectedId = repository.createNote(userId, title, encoded)
                } else {
                    check(repository.editNote(userId, id, title, encoded)) { "This note is no longer available." }
                }
                editing = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't save your note. Please try again."
            } finally {
                busy = false
            }
        }
    }
    fun closeNote() {
        selectedId = null
        editing = false
        error = null
    }

    fun deleteNote() {
        val note = selected ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                check(repository.deleteNote(userId, note.noteId)) { "This note is no longer available." }
                closeNote()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't delete the note."
            } finally {
                confirmDelete = false
                busy = false
            }
        }
    }

    BackHandler(enabled = selectedId != null && (!editing || selected == null)) { closeNote() }

    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(
        primaryContainer = androidx.compose.ui.graphics.Color(0xFF065F46),
        onPrimaryContainer = androidx.compose.ui.graphics.Color.White)) {
        // Wait for a saved note before restoring its editor.
        if (editing && (selectedId == null || selected != null)) {
            key(userId, selectedId) {
                NoteEditor(selected, busy, error, onCancel = {
                    editing = false
                    error = null
                }, onSave = ::save)
            }
        } else if (selectedId != null) {
            PhmsPage {
                PhmsScreenHeader("Your note", icon = PhmsIcons.Notes, onBack = ::closeNote)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (selected == null) {
                    if (notes == null) CircularProgressIndicator()
                    else PhmsEmptyStateCard("Note unavailable", "This note may have been removed.",
                        PhmsIcons.Notes, actionLabel = "Back to notes", onAction = ::closeNote)
                } else {
                    val category = noteCategory(selected.body)
                    val content = noteContent(selected.body)
                    PhmsIconBadge(categoryIcon(category))
                    Text(selected.title, style = MaterialTheme.typography.headlineLarge)
                    NoteDates(selected)
                    Text(category.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(content.ifBlank { "No content added." }, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(enabled = !busy, onClick = { editing = true }) { Text("Edit note") }
                        OutlinedButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("Delete note") }
                    }
                }
            }
        } else {
            val searchText = query.trim()
            val selectedCategory = if (filter == null) null else noteCategory("[PHMS:$filter]\n")
            val visible = notes.orEmpty().filter { note ->
                val matchesCategory = selectedCategory == null || noteCategory(note.body) == selectedCategory
                val matchesSearch = note.title.contains(searchText, true) || noteContent(note.body).contains(searchText, true)
                matchesCategory && matchesSearch
            }
            val categories = mutableListOf<NoteCategory>()
            for (note in visible) {
                val category = noteCategory(note.body)
                if (category !in categories) categories.add(category)
            }
            Column(Modifier.fillMaxSize().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PhmsScreenHeader("Notes", "Keep questions, recipes and reminders close.", PhmsIcons.Notes, onBack)
                OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Search notes") }, leadingIcon = { Icon(PhmsIcons.Search, null) })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("All") })
                    for (category in NoteCategory.entries) {
                        FilterChip(selected = filter == category.name, onClick = { filter = category.name },
                            label = { Text(category.label) }, leadingIcon = { NoteCategoryIcon(category) })
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (notes == null) item { CircularProgressIndicator() }
                    else if (visible.isEmpty()) item {
                        if (query.isNotBlank() || filter != null) {
                            PhmsEmptyStateCard("No matching notes", "Try another search or category.",
                                PhmsIcons.Search, actionLabel = "Clear filters", onAction = {
                                    query = ""
                                    filter = null
                                })
                        } else {
                            PhmsEmptyStateCard("A place for your thoughts", "Save a recipe, a health question, or a reminder for later.",
                                PhmsIcons.Notes)
                        }
                    }
                    for (categoryGroup in categories) {
                        item(key = "category_${categoryGroup.name}") {
                            Text(categoryGroup.label, style = MaterialTheme.typography.titleMedium)
                        }
                        items(visible.filter { noteCategory(it.body) == categoryGroup }, key = { it.noteId }) { note ->
                            val category = noteCategory(note.body)
                            val content = noteContent(note.body)
                            OutlinedCard(onClick = {
                                selectedId = note.noteId
                                error = null
                            }, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    PhmsIconBadge(categoryIcon(category))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(note.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("${category.label} · ${dateLabel(note.editedAt)}", style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (content.isNotBlank()) Text(content, style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(PhmsIcons.Next, null)
                                }
                            }
                        }
                    }
                }
                Button(onClick = {
                    selectedId = null
                    editing = true
                    error = null
                }, modifier = Modifier.fillMaxWidth()) { Text("+ New note") }
            }
        }

        if (confirmDelete && selected != null) {
            AlertDialog(onDismissRequest = { if (!busy) confirmDelete = false },
                title = { Text("Delete this note?") }, text = { Text("“${selected.title}” will be permanently deleted.") },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = ::deleteNote) { Text(if (busy) "Deleting…" else "Delete") }
                }, dismissButton = { TextButton(enabled = !busy, onClick = { confirmDelete = false }) { Text("Cancel") } })
        }
    }
}

@Composable
private fun NoteCategoryIcon(category: NoteCategory) {
    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.CircleShape,
        color = androidx.compose.ui.graphics.Color(0xFF065F46)) {
        Icon(categoryIcon(category), null, Modifier.padding(4.dp).size(20.dp),
            tint = androidx.compose.ui.graphics.Color.White)
    }
}

@Composable
private fun NoteDates(note: Note) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Created ${dateLabel(note.createdAt)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Updated ${dateLabel(note.editedAt)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NoteEditor(note: Note?, busy: Boolean, error: String?, onCancel: () -> Unit,
    onSave: (String, String, NoteCategory) -> Unit) {
    val savedTitle = note?.title.orEmpty()
    val savedBody = if (note == null) "" else noteContent(note.body)
    val savedCategory = if (note == null) NoteCategory.GENERAL else noteCategory(note.body)
    var title by rememberSaveable { mutableStateOf(savedTitle) }
    var body by rememberSaveable { mutableStateOf(savedBody) }
    var categoryName by rememberSaveable { mutableStateOf(savedCategory.name) }
    val category = noteCategory("[PHMS:$categoryName]\n")
    val changed = title != savedTitle || body != savedBody || category != savedCategory
    val dismiss = rememberGuardedDismiss(changed, busy, onCancel)
    BackHandler { dismiss() }
    Column(Modifier.fillMaxSize().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PhmsScreenHeader(if (note == null) "New note" else "Edit note", icon = PhmsIcons.Notes, onBack = dismiss)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(title, { title = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Title") },
                isError = title.isBlank(), supportingText = { if (title.isBlank()) Text("A title is required.") }, enabled = !busy)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in NoteCategory.entries) {
                    FilterChip(selected = category == option, onClick = { categoryName = option.name }, enabled = !busy,
                        label = { Text(option.label) }, leadingIcon = { NoteCategoryIcon(option) })
                }
            }
            OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                label = { Text("Content") }, enabled = !busy,
                isError = body.isBlank(), supportingText = { if (body.isBlank()) Text("Note content is required.") })
            if (note != null) NoteDates(note)
        }
        Button(enabled = !busy && title.isNotBlank() && body.isNotBlank(), onClick = { onSave(title.trim(), body, category) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Saving.." else "Save note")
        }
    }
}
