// Track meals, food nutrition and weight for the current user.

package com.cse3310.projecthealthmonitoringsystem.diet

import android.app.TimePickerDialog
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cse3310.projecthealthmonitoringsystem.data.entity.*
import com.cse3310.projecthealthmonitoringsystem.data.repository.DietRepository
import com.cse3310.projecthealthmonitoringsystem.monitoring.CurrentUser
import com.cse3310.projecthealthmonitoringsystem.monitoring.phms
import com.cse3310.projecthealthmonitoringsystem.settings.*
import com.cse3310.projecthealthmonitoringsystem.ui.components.*
import com.cse3310.projecthealthmonitoringsystem.validation.HealthValidation
import com.cse3310.projecthealthmonitoringsystem.vitals.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun dateText(date: Long): String {
    return SimpleDateFormat("MM/dd/yyyy · h:mm a", Locale.US).format(Date(date))
}
internal fun mealTime(date: Long, hour: Int, minute: Int): Long {
    require(hour in 0..23 && minute in 0..59)
    val calendar = Calendar.getInstance()
    calendar.timeInMillis = date
    calendar.set(Calendar.HOUR_OF_DAY, hour)
    calendar.set(Calendar.MINUTE, minute)
    return calendar.timeInMillis
}

private fun formatNumber(value: Double): String {
    return String.format(Locale.US, "%.1f", value)
}
private data class FoodInput(
    val name: String,
    val calories: String,
    val protein: String,
    val sugar: String
) {
    val calorieNumber = calories.toIntOrNull()
    val proteinNumber = protein.toDoubleOrNull()
    val sugarNumber = sugar.toDoubleOrNull()
    val nameError = HealthValidation.name(name, "Food name")
    val calorieError = if (calorieNumber == null) "Enter the calories."
        else HealthValidation.calories(calorieNumber)
    val proteinError = if (proteinNumber == null) "Enter protein in grams."
        else HealthValidation.grams(proteinNumber)
    val sugarError = if (sugarNumber == null) "Enter sugar in grams."
        else HealthValidation.grams(sugarNumber)
    val isValid = nameError == null && calorieError == null && proteinError == null && sugarError == null

    fun toFood(userId: String, mealId: Long, foodId: Long = 0): Food {
        return Food(
            foodId = foodId,
            userId = userId,
            dietEntryId = mealId,
            name = name.trim(),
            calories = requireNotNull(calorieNumber),
            proteinGrams = requireNotNull(proteinNumber),
            sugarGrams = requireNotNull(sugarNumber)
        )
    }
}

@Composable
fun DietWeightScreen(onBack: () -> Unit, initialTab: Int = 0) {
    val context = LocalContext.current
    val userId = CurrentUser.userId
    val repository = context.phms().dietRepository
    val displayUnit = rememberMeasurementPreferences().weightUnit
    val preferences = remember(userId) { context.getSharedPreferences("nutrition_goals", Context.MODE_PRIVATE) }

    val meals by remember(repository, userId) {
        repository.observeDietEntries(userId)
    }.collectAsState(emptyList())
    val weights by remember(repository, userId) {
        repository.observeWeights(userId)
    }.collectAsState(emptyList())

    var selectedDay by rememberSaveable(userId) { mutableLongStateOf(System.currentTimeMillis()) }
    val dailyCalories by remember(repository, userId, selectedDay) {
        repository.observeDailyCalorieTotal(userId, selectedDay)
    }.collectAsState(0)

    var calorieGoal by remember(userId) { mutableIntStateOf(preferences.getInt("calories_$userId", 0)) }
    var selectedTab by rememberSaveable(userId) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var openForm by remember(userId) { mutableStateOf("") }
    var selectedMeal by remember(userId) { mutableStateOf<DietEntry?>(null) }
    var selectedFood by remember(userId) { mutableStateOf<Food?>(null) }
    var mealIdForFood by remember(userId) { mutableLongStateOf(0) }
    var mealToDelete by remember(userId) { mutableStateOf<DietEntry?>(null) }
    var selectedWeight by remember(userId) { mutableStateOf<Weight?>(null) }
    var weightToDelete by remember(userId) { mutableStateOf<Weight?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val formIsOpen = openForm.isNotEmpty()

    // Confirm before discarding an edited form.
    val parentGuard = LocalNavigationGuard.current
    val localGuard = remember { NavigationGuard() }
    val navigationGuard = parentGuard ?: localGuard

    LaunchedEffect(openForm) {
        if (formIsOpen) {
            scrollState.scrollTo(0)
        }
    }

    // Keep the form open and show a message if saving fails.
    fun save(action: suspend () -> Unit) {
        if (saving) {
            return
        }
        saving = true
        message = ""
        scope.launch {
            try {
                action()
                openForm = ""
                mealToDelete = null
                weightToDelete = null
                message = "Changes saved."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Failed to save. Please try again."
            } finally {
                saving = false
            }
        }
    }

    fun saveMeal(type: String, notes: String, firstFood: FoodInput, date: Long) {
        save {
            val meal = selectedMeal
            if (meal == null) {
                val entry = DietEntry(userId = userId, mealType = type, eatenAt = date, notes = notes)
                repository.addDietEntry(userId, entry, listOf(firstFood.toFood(userId, 0)))
            } else {
                val updated = meal.copy(mealType = type, notes = notes, eatenAt = date)
                check(repository.editDietEntry(userId, updated)) { "Meal could not be updated." }
            }
            selectedDay = date
        }
    }

    fun saveFood(input: FoodInput) {
        save {
            val oldFood = selectedFood
            val foodId = oldFood?.foodId ?: 0L
            val food = input.toFood(userId, mealIdForFood, foodId)
            if (oldFood == null) {
                checkNotNull(repository.addFood(userId, food)) { "Meal not found." }
            } else {
                check(repository.editFood(userId, food)) { "Food could not be updated." }
            }
        }
    }

    fun saveWeight(value: Double, unit: WeightUnit, date: Long) {
        save {
            val previous = selectedWeight
            if (previous == null) {
                repository.addWeight(userId, Weight(
                    userId = userId, value = value, unit = unit, recordedAt = date
                ))
            } else {
                val updated = previous.copy(value = value, unit = unit, recordedAt = date)
                check(repository.editWeight(userId, updated)) { "Weight could not be updated." }
            }
        }
    }

    fun deleteFood() {
        val food = selectedFood
        if (food != null) {
            save {
                val foods = repository.getFoods(userId, food.dietEntryId)
                check(foods.size > 1) {
                    "A meal must keep at least one food. Delete the meal to remove its last food."
                }
                check(repository.deleteFood(userId, food.foodId)) { "Food not found." }
            }
        }
    }
    CompositionLocalProvider(LocalNavigationGuard provides navigationGuard) {
        PhmsPage(scrollState = scrollState) {
            PhmsScreenHeader("Diet and Weight", "Track your meals and weight in one place.", PhmsIcons.Diet) {
                if (formIsOpen) {
                    navigationGuard.request { openForm = "" }
                } else {
                    onBack()
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                val titles = listOf("Diet", "Weight")
                for (index in titles.indices) {
                    val title = titles[index]
                    Tab(
                        selected = selectedTab == index,
                        enabled = !saving,
                        onClick = {
                            navigationGuard.request {
                                openForm = ""
                                selectedTab = index
                            }
                        },
                        text = { Text(title) },
                        icon = { Icon(if (index == 0) PhmsIcons.Diet else PhmsIcons.Weight, null) }
                    )
                }
            }

            if (message.isNotEmpty()) Text(message)

            key(openForm, selectedMeal?.dietEntryId, mealIdForFood, selectedFood?.foodId, selectedWeight?.weightId) {
                when (openForm) {
                    "goal" -> NumberForm("Daily calorie goal", "Calories (kcal)", saving,
                        initialValue = if (calorieGoal > 0) calorieGoal.toString() else "",
                        onCancel = { openForm = "" }) { value, _, _ ->
                        calorieGoal = value.toInt()
                        preferences.edit().putInt("calories_$userId", calorieGoal).apply()
                        openForm = ""
                    }
                    "weight" -> NumberForm(if (selectedWeight == null) "Record weight" else "Edit weight",
                        "Weight", saving, isWeight = true, weight = selectedWeight,
                        onCancel = { openForm = "" }, onSave = ::saveWeight)
                    "meal" -> MealForm(selectedMeal, selectedDay, saving,
                        onCancel = { openForm = "" }, onSave = ::saveMeal)
                    "food" -> FoodForm(selectedFood, saving,
                        onCancel = { openForm = "" },
                        onSave = ::saveFood, onDelete = ::deleteFood)
                }
            }

            if (selectedTab == 0) {
                PhmsDateInput(selectedDay, { newDate ->
                    if (newDate != null) selectedDay = newDate
                }, "Change day", enabled = !saving && !formIsOpen)

                PhmsCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Daily intake", style = MaterialTheme.typography.titleMedium)
                        Text("$dailyCalories kcal", style = MaterialTheme.typography.headlineMedium)
                        if (calorieGoal > 0) {
                            LinearProgressIndicator(
                                progress = { (dailyCalories.toFloat() / calorieGoal).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Of your $calorieGoal kcal goal · ${dailyCalories * 100L / calorieGoal}%")
                        } else {
                            Text("Set your daily calorie goal to see progress.")
                        }
                        OutlinedButton(enabled = !saving && !formIsOpen, onClick = { openForm = "goal" }) {
                            Text(if (calorieGoal > 0) "Change calorie goal" else "Set calorie goal")
                        }
                    }
                }

                Button(onClick = {
                    selectedMeal = null
                    openForm = "meal"
                }, enabled = !saving && !formIsOpen, modifier = Modifier.fillMaxWidth()) {
                    Text("+ Add meal")
                }

                PhmsSectionHeader("Meal history", supportingText = "All your recorded meals, newest first.")
                if (meals.isEmpty()) {
                    PhmsEmptyStateCard("Start your food journal", "Add a meal to begin tracking your food.", PhmsIcons.Diet)
                }
                for (meal in meals) {
                    PhmsCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(meal.entry.mealType, style = MaterialTheme.typography.titleMedium)
                            Text(dateText(meal.entry.eatenAt))
                            var mealCalories = 0
                            var mealProtein = 0.0
                            var mealSugar = 0.0
                            for (food in meal.foods) {
                                mealCalories += food.calories
                                mealProtein += food.proteinGrams
                                mealSugar += food.sugarGrams
                            }
                            Text("$mealCalories kcal")
                            Text(String.format(Locale.US, "Meal nutrients: %.2f g protein · %.2f g sugar",
                                mealProtein, mealSugar))
                            if (meal.entry.notes.isNotBlank()) Text(meal.entry.notes)
                            for (food in meal.foods) {
                                FoodRow(food, !saving && !formIsOpen) {
                                    selectedFood = food
                                    mealIdForFood = meal.entry.dietEntryId
                                    openForm = "food"
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(enabled = !saving && !formIsOpen, onClick = {
                                    selectedMeal = meal.entry
                                    openForm = "meal"
                                }) { Text("Open entry") }
                                OutlinedButton(enabled = !saving && !formIsOpen, onClick = {
                                    selectedFood = null
                                    mealIdForFood = meal.entry.dietEntryId
                                    openForm = "food"
                                }) { Text("Add food") }
                                OutlinedButton(enabled = !saving && !formIsOpen,
                                    onClick = {
                                        message = ""
                                        mealToDelete = meal.entry
                                    }) { Text("Delete") }
                            }
                        }
                    }
                }
            } else {
                val unitLabel = if (displayUnit == WeightUnit.LB) "lbs" else "kg"
                val latest = weights.firstOrNull()
                if (latest != null) {
                    PhmsCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Latest weight", style = MaterialTheme.typography.titleMedium)
                            val current = DietRepository.convert(latest.value, latest.unit, displayUnit)
                            Text("${formatNumber(current)} $unitLabel", style = MaterialTheme.typography.headlineMedium)
                            Text(dateText(latest.recordedAt))
                            val previous = weights.getOrNull(1)
                            if (previous != null) {
                                val oldValue = DietRepository.convert(previous.value, previous.unit, displayUnit)
                                val change = measurementComparison(current - oldValue, 0.0, unitLabel)
                                    ?: "No change since the previous measurement."
                                Text(change)
                                OutlinedButton(enabled = !saving && !formIsOpen, onClick = {
                                    android.widget.Toast.makeText(context, change, android.widget.Toast.LENGTH_LONG).show()
                                }) { Text("Calculate weight change") }
                            }
                        }
                    }
                }
                Button(onClick = {
                    selectedWeight = null
                    openForm = "weight"
                }, enabled = !saving && !formIsOpen,
                    modifier = Modifier.fillMaxWidth()) { Text("+ Add weight") }

                if (weights.isEmpty()) {
                    PhmsEmptyStateCard("See your weight over time", "Record your first weight.", PhmsIcons.Weight)
                } else {
                    // Convert the saved weights to the selected unit for the chart.
                    val chartData = mutableListOf<VitalReadingItem>()
                    for (weight in weights) {
                        val value = DietRepository.convert(weight.value, weight.unit, displayUnit)
                        val reading = VitalReadingItem("Weight", value.toString(), unitLabel,
                            recordedAt = dateText(weight.recordedAt), isAbnormal = false,
                            timestamp = weight.recordedAt, readingId = weight.weightId,
                            primaryNumeric = value)
                        chartData.add(reading)
                    }
                    VitalHistoryChart(chartData, VitalTypeOption(-1L, "Weight", unitLabel))
                    PhmsSectionHeader("Weight log", supportingText = "Your recorded weights in $unitLabel.")
                    for (weight in weights) {
                        PhmsCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp)) {
                                val value = DietRepository.convert(weight.value, weight.unit, displayUnit)
                                Text("${formatNumber(value)} $unitLabel", style = MaterialTheme.typography.titleMedium)
                                Text(dateText(weight.recordedAt))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled = !saving && !formIsOpen, onClick = {
                                        selectedWeight = weight
                                        openForm = "weight"
                                    }) { Text("Edit") }
                                    OutlinedButton(enabled = !saving && !formIsOpen,
                                        onClick = {
                                            message = ""
                                            weightToDelete = weight
                                        }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            }
        }

        val weight = weightToDelete
        if (weight != null) {
            AlertDialog(
                onDismissRequest = { if (!saving) weightToDelete = null },
                title = { Text("Delete this weight?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("This removes the weight recorded on ${dateText(weight.recordedAt)}.")
                        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !saving, onClick = {
                        save {
                            check(repository.deleteWeight(userId, weight.weightId)) { "Weight not found." }
                        }
                    }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(enabled = !saving, onClick = { weightToDelete = null }) { Text("Cancel") }
                }
            )
        }

        val meal = mealToDelete
        if (meal != null) {
            AlertDialog(
                onDismissRequest = { if (!saving) mealToDelete = null },
                title = { Text("Delete this meal?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("This removes the meal and all of its foods.")
                        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !saving, onClick = {
                        save {
                            check(repository.deleteDietEntry(userId, meal.dietEntryId)) { "Meal not found." }
                        }
                    }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(enabled = !saving, onClick = { mealToDelete = null }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun FoodRow(food: Food, enabled: Boolean, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(food.name)
            Text("${food.calories} kcal · ${food.proteinGrams} g protein · ${food.sugarGrams} g sugar")
        }
        OutlinedButton(onClick = onEdit, enabled = enabled) { Text("Edit") }
    }
}

@Composable
private fun FormCard(title: String, busy: Boolean, valid: Boolean,
    onCancel: () -> Unit, onSave: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    PhmsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onSave, enabled = !busy && valid) { Text("Save") }
                OutlinedButton(onClick = onCancel, enabled = !busy) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun InputField(text: String, onChange: (String) -> Unit, label: String,
    enabled: Boolean, error: String? = null) {
    PhmsTextField(text, onChange, label = { Text(label) }, enabled = enabled,
        singleLine = true, isError = error != null,
        supportingText = { if (error != null) Text(error) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth())
}

@Composable
private fun FoodFields(input: FoodInput, enabled: Boolean,
    onName: (String) -> Unit, onCalories: (String) -> Unit,
    onProtein: (String) -> Unit, onSugar: (String) -> Unit) {
    PhmsTextField(input.name, onName, label = { Text("Food name") }, enabled = enabled,
        modifier = Modifier.fillMaxWidth(), isError = input.nameError != null,
        supportingText = {
            val error = input.nameError
            if (error != null) Text(error)
        })
    InputField(input.calories, onCalories, "Calories (kcal)", enabled, input.calorieError)
    InputField(input.protein, onProtein, "Protein (g)", enabled, input.proteinError)
    InputField(input.sugar, onSugar, "Sugar (g)", enabled, input.sugarError)
}

@Composable
private fun MealForm(entry: DietEntry?, day: Long, busy: Boolean,
    onCancel: () -> Unit, onSave: (String, String, FoodInput, Long) -> Unit) {
    val context = LocalContext.current
    var choosingTime by remember { mutableStateOf(false) }
    var mealType by rememberSaveable { mutableStateOf(entry?.mealType ?: "Breakfast") }
    var notes by rememberSaveable { mutableStateOf(entry?.notes ?: "") }
    var foodName by rememberSaveable { mutableStateOf("") }
    var calories by rememberSaveable { mutableStateOf("") }
    var protein by rememberSaveable { mutableStateOf("0") }
    var sugar by rememberSaveable { mutableStateOf("0") }
    val firstDate = rememberSaveable { entry?.eatenAt ?: day }
    var date by rememberSaveable { mutableLongStateOf(firstDate) }
    var validDate by remember { mutableStateOf(true) }
    val food = FoodInput(foodName, calories, protein, sugar)
    val changed = mealType != (entry?.mealType ?: "Breakfast") || notes != (entry?.notes ?: "") ||
        date != firstDate || !validDate || foodName.isNotEmpty() || calories.isNotEmpty() ||
        protein != "0" || sugar != "0"
    val dismiss = rememberGuardedDismiss(changed, busy, onCancel)
    BackHandler { dismiss() }
    val valid = validDate && HealthValidation.name(mealType, "Meal") == null &&
        (entry != null || food.isValid)

    FormCard(if (entry == null) "Add meal" else "Edit meal", busy, valid, dismiss,
        { onSave(mealType.trim(), notes.trim(), food, date) }) {
        PhmsTextField(mealType, { mealType = it }, label = { Text("Meal type") }, enabled = !busy)
        PhmsDateInput(date, { if (it != null) date = it }, "Meal date",
            minDate = 1, maxDate = 4102444799999L,
            enabled = !busy, onValidityChange = { validDate = it })
        OutlinedButton(enabled = !busy, onClick = { choosingTime = true }) {
            Text("Meal time: ${SimpleDateFormat("h:mm a", Locale.US).format(Date(date))}")
        }
        if (entry == null) {
            FoodFields(food, !busy, { foodName = it }, { calories = it },
                { protein = it }, { sugar = it })
        }
        PhmsTextField(notes, { notes = it }, label = { Text("Notes (optional)") }, enabled = !busy)
        if (entry != null) Text("Edit foods from the meal card.")
    }
    if (choosingTime) {
        DisposableEffect(Unit) {
            val calendar = Calendar.getInstance()
            calendar.timeInMillis = date
            val picker = TimePickerDialog(context, { _, hour, minute ->
                date = mealTime(date, hour, minute)
                choosingTime = false
            }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE),
                android.text.format.DateFormat.is24HourFormat(context))
            picker.setOnCancelListener { choosingTime = false }
            picker.show()
            onDispose { picker.dismiss() }
        }
    }
}

@Composable
private fun FoodForm(food: Food?, busy: Boolean, onCancel: () -> Unit,
    onSave: (FoodInput) -> Unit, onDelete: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(food?.name ?: "") }
    var calories by rememberSaveable { mutableStateOf(food?.calories?.toString() ?: "") }
    var protein by rememberSaveable { mutableStateOf(food?.proteinGrams?.toString() ?: "0") }
    var sugar by rememberSaveable { mutableStateOf(food?.sugarGrams?.toString() ?: "0") }
    var confirmDelete by remember { mutableStateOf(false) }
    val input = FoodInput(name, calories, protein, sugar)
    val changed = name != (food?.name ?: "") || calories != (food?.calories?.toString() ?: "") ||
        protein != (food?.proteinGrams?.toString() ?: "0") ||
        sugar != (food?.sugarGrams?.toString() ?: "0")
    val dismiss = rememberGuardedDismiss(changed, busy, onCancel)
    BackHandler { dismiss() }

    FormCard(if (food == null) "Add food" else "Edit food", busy, input.isValid, dismiss,
        { onSave(input) }) {
        FoodFields(input, !busy, { name = it }, { calories = it },
            { protein = it }, { sugar = it })
        if (food != null) {
            OutlinedButton(onClick = { confirmDelete = true }, enabled = !busy) { Text("Delete food") }
        }
    }
    if (confirmDelete && food != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmDelete = false },
            title = { Text("Delete this food?") },
            text = { Text("This removes the food from your meal.") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun NumberForm(title: String, label: String, busy: Boolean,
    isWeight: Boolean = false, initialValue: String = "", weight: Weight? = null,
    onCancel: () -> Unit, onSave: (Double, WeightUnit, Long) -> Unit) {
    val savedText = weight?.value?.toString() ?: initialValue
    var text by rememberSaveable { mutableStateOf(savedText) }
    val preferredUnit = rememberMeasurementPreferences().weightUnit
    val firstUnit = rememberSaveable { weight?.unit ?: preferredUnit }
    var unit by rememberSaveable { mutableStateOf(firstUnit) }
    val firstDate = rememberSaveable { weight?.recordedAt ?: System.currentTimeMillis() }
    var date by rememberSaveable { mutableLongStateOf(firstDate) }
    var validDate by remember { mutableStateOf(true) }
    val value = text.toDoubleOrNull()
    val changed = text != savedText || (isWeight && (unit != firstUnit || date != firstDate || !validDate))
    val dismiss = rememberGuardedDismiss(changed, busy, onCancel)
    BackHandler { dismiss() }

    var error: String? = null
    if (value == null || !value.isFinite()) {
        error = "Enter a valid number."
    } else if (isWeight) {
        error = HealthValidation.weightKg(DietRepository.convert(value, unit, WeightUnit.KG))
    } else if (value <= 0 || value > 100000 || value % 1.0 != 0.0) {
        error = "Enter a whole-number calorie goal from 1 to 100,000."
    }

    FormCard(title, busy, error == null && validDate, dismiss, { onSave(value!!, unit, date) }) {
        InputField(text, { text = it }, label, !busy, if (text.isNotBlank()) error else null)
        if (isWeight) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in WeightUnit.entries) {
                    FilterChip(selected = unit == option, enabled = !busy, onClick = {
                        // Tapping the selected unit must not round an existing saved value.
                        if (option != unit) {
                            if (value != null && value.isFinite()) {
                                text = String.format(Locale.US, "%.2f", DietRepository.convert(value, unit, option))
                            }
                            unit = option
                        }
                    }, label = { Text(if (option == WeightUnit.LB) "lbs" else "kg") })
                }
            }
            PhmsDateInput(date, { if (it != null) date = it }, "Date recorded",
                maxDate = System.currentTimeMillis(), enabled = !busy,
                onValidityChange = { validDate = it })
        }
    }
}
