package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ExpenseEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.StaffRole
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.CreditPurple
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.WarningAmber
import com.example.util.ExpenseEngine
import com.example.util.ExportHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExpensesScreen(
    staffRole: StaffRole,
    expenses: List<ExpenseEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onBack: () -> Unit,
    onSaveExpense: (ExpenseEntity) -> Unit,
    onDeleteExpense: (ExpenseEntity) -> Unit
) {
    BackHandler { onBack() }

    if (staffRole != StaffRole.ADMIN) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = WarningAmber,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = strings.expensesTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = strings.adminOnlyFeature,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onBack,
                        modifier = Modifier.testTag("expenses_locked_back_button")
                    ) {
                        Text("Back")
                    }
                }
            }
        }
        return
    }

    val context = LocalContext.current
    val currency = settings.currencyCode
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.US) }

    var selectedMonthKey by remember { mutableStateOf(ExpenseEngine.currentMonthKey()) }
    var showAllMonths by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf(ExpenseEngine.ALL_CATEGORIES_FILTER) }

    var showEditorDialog by remember { mutableStateOf(false) }
    var editingExpense by remember { mutableStateOf<ExpenseEntity?>(null) }
    var expenseToDelete by remember { mutableStateOf<ExpenseEntity?>(null) }

    val availableCategories = remember(expenses) {
        val custom = expenses.map { it.category.trim() }.filter { it.isNotBlank() }
        (ExpenseEngine.DEFAULT_CATEGORIES + custom).distinctBy { it.lowercase(Locale.US) }
    }

    val effectiveMonthFilter = if (showAllMonths) ExpenseEngine.ALL_MONTHS_FILTER else selectedMonthKey

    val filteredExpenses = remember(expenses, effectiveMonthFilter, selectedCategory) {
        ExpenseEngine.filterExpenses(
            expenses = expenses,
            monthKey = effectiveMonthFilter,
            category = selectedCategory
        )
    }

    val monthlyAllCatTotal = remember(expenses, effectiveMonthFilter) {
        ExpenseEngine.totalAmount(
            ExpenseEngine.filterExpenses(
                expenses = expenses,
                monthKey = effectiveMonthFilter,
                category = ExpenseEngine.ALL_CATEGORIES_FILTER
            )
        )
    }

    val filteredTotal = remember(filteredExpenses) {
        ExpenseEngine.totalAmount(filteredExpenses)
    }

    val recurringCount = remember(expenses) {
        expenses.count { it.isRecurringMonthly && it.recurringParentId == null }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("expenses_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back"
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.expensesTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (showAllMonths) strings.allMonthsLabel else ExpenseEngine.formatMonthLabel(selectedMonthKey),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = {
                    val (headers, rows) = ExportHelper.expensesTableData(filteredExpenses, currency)
                    val suffix = if (showAllMonths) "all" else selectedMonthKey
                    val file = ExportHelper.writeCsvFile(
                        context = context,
                        fileName = "swiftpos_expenses_$suffix.csv",
                        headers = headers,
                        rows = rows
                    )
                    ExportHelper.shareFile(context, file, "text/csv", "${strings.expensesTitle} CSV")
                },
                enabled = filteredExpenses.isNotEmpty(),
                modifier = Modifier.testTag("expenses_export_csv_button")
            ) {
                Icon(
                    imageVector = Icons.Default.FileDownload,
                    contentDescription = "Export Expenses CSV"
                )
            }
            Button(
                onClick = {
                    editingExpense = null
                    showEditorDialog = true
                },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.testTag("expenses_add_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.addExpense, maxLines = 1)
            }
        }

        // Month Navigator + Monthly Total Summary Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = {
                            showAllMonths = false
                            selectedMonthKey = ExpenseEngine.shiftMonthKey(selectedMonthKey, -1)
                        },
                        modifier = Modifier.testTag("expenses_prev_month_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Previous Month"
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (showAllMonths) {
                                strings.allMonthsLabel
                            } else {
                                ExpenseEngine.formatMonthLabel(selectedMonthKey)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = { showAllMonths = !showAllMonths },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.testTag("expenses_all_months_toggle")
                        ) {
                            Text(
                                text = if (showAllMonths) {
                                    ExpenseEngine.formatMonthLabel(selectedMonthKey)
                                } else {
                                    strings.allMonthsLabel
                                },
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            showAllMonths = false
                            selectedMonthKey = ExpenseEngine.shiftMonthKey(selectedMonthKey, 1)
                        },
                        modifier = Modifier.testTag("expenses_next_month_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Next Month"
                        )
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (selectedCategory == ExpenseEngine.ALL_CATEGORIES_FILTER) {
                                if (showAllMonths) strings.totalExpenses else strings.monthlyTotalLabel
                            } else {
                                "$selectedCategory • ${if (showAllMonths) strings.allMonthsLabel else ExpenseEngine.formatMonthLabel(selectedMonthKey)}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = SupportedLocales.formatMoney(filteredTotal, currency),
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed,
                            modifier = Modifier.testTag("expenses_monthly_total_value")
                        )
                        if (selectedCategory != ExpenseEngine.ALL_CATEGORIES_FILTER) {
                            Text(
                                text = "${strings.monthlyTotalLabel}: ${SupportedLocales.formatMoney(monthlyAllCatTotal, currency)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "${filteredExpenses.size} ${strings.expensesTitle}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        if (recurringCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CreditPurple.copy(alpha = 0.14f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Repeat,
                                        contentDescription = null,
                                        tint = CreditPurple,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "$recurringCount ${strings.recurringBadge}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CreditPurple
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Category Filter Row
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            item {
                FilterChip(
                    selected = selectedCategory == ExpenseEngine.ALL_CATEGORIES_FILTER,
                    onClick = { selectedCategory = ExpenseEngine.ALL_CATEGORIES_FILTER },
                    label = { Text(strings.allCategories) },
                    modifier = Modifier.testTag("expense_category_filter_all")
                )
            }
            items(availableCategories, key = { it }) { cat ->
                FilterChip(
                    selected = selectedCategory.equals(cat, ignoreCase = true),
                    onClick = { selectedCategory = cat },
                    label = { Text(cat) },
                    modifier = Modifier.testTag("expense_category_filter_${cat.lowercase(Locale.US)}")
                )
            }
        }

        // Expense List
        if (filteredExpenses.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.widthIn(max = 420.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = strings.noExpensesMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                editingExpense = null
                                showEditorDialog = true
                            },
                            modifier = Modifier.testTag("expenses_empty_add_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.addExpense)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(filteredExpenses, key = { it.id }) { exp ->
                    ExpenseRowCard(
                        expense = exp,
                        currency = currency,
                        formattedDate = dateFormat.format(Date(exp.dateEpochMs)),
                        strings = strings,
                        onEdit = {
                            editingExpense = exp
                            showEditorDialog = true
                        },
                        onDelete = { expenseToDelete = exp }
                    )
                }
            }
        }
    }

    if (showEditorDialog) {
        ExpenseEditorDialog(
            initialExpense = editingExpense,
            currency = currency,
            strings = strings,
            onDismiss = {
                showEditorDialog = false
                editingExpense = null
            },
            onSave = { updated ->
                onSaveExpense(updated)
                showEditorDialog = false
                editingExpense = null
            }
        )
    }

    expenseToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { expenseToDelete = null },
            title = { Text(strings.deleteExpenseConfirmTitle, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(strings.deleteExpenseConfirmMessage)
                    Text(
                        text = "${target.category} • ${SupportedLocales.formatMoney(target.amount, currency)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = DangerRed
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteExpense(target)
                        expenseToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                    modifier = Modifier.testTag("expense_confirm_delete_button")
                ) {
                    Text(strings.deleteExpense)
                }
            },
            dismissButton = {
                TextButton(onClick = { expenseToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ExpenseRowCard(
    expense: ExpenseEntity,
    currency: String,
    formattedDate: String,
    strings: AppStrings,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val isRecurring = expense.isRecurringMonthly || expense.recurringParentId != null
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("expense_card_${expense.id}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = InfoBlue.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = expense.category,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = InfoBlue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (isRecurring) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CreditPurple.copy(alpha = 0.14f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = strings.recurringMonthlyLabel,
                                    tint = CreditPurple,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = strings.recurringBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CreditPurple
                                )
                            }
                        }
                    }
                }
                Text(
                    text = SupportedLocales.formatMoney(expense.amount, currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = DangerRed
                )
            }

            if (expense.note.isNotBlank()) {
                Text(
                    text = expense.note,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$formattedDate  •  ${strings.expensePaidByLabel}: ${expense.paidBy}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.testTag("expense_edit_${expense.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = strings.editExpense,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("expense_delete_${expense.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = strings.deleteExpense,
                            tint = DangerRed
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ExpenseEditorDialog(
    initialExpense: ExpenseEntity?,
    currency: String,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onSave: (ExpenseEntity) -> Unit
) {
    val isEditing = initialExpense != null
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.US) }

    var category by remember(initialExpense) {
        mutableStateOf(initialExpense?.category ?: ExpenseEngine.DEFAULT_CATEGORIES.first())
    }
    var amountText by remember(initialExpense) {
        mutableStateOf(
            if (initialExpense != null) String.format(Locale.US, "%.2f", initialExpense.amount) else ""
        )
    }
    var paidBy by remember(initialExpense) {
        mutableStateOf(initialExpense?.paidBy ?: ExpenseEngine.DEFAULT_PAID_BY_OPTIONS.first())
    }
    var note by remember(initialExpense) {
        mutableStateOf(initialExpense?.note ?: "")
    }
    var dateEpochMs by remember(initialExpense) {
        mutableLongStateOf(initialExpense?.dateEpochMs ?: System.currentTimeMillis())
    }
    var isRecurringMonthly by remember(initialExpense) {
        mutableStateOf(initialExpense?.isRecurringMonthly ?: false)
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isEditing) strings.editExpense else strings.addExpense,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.expenseCategoryLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ExpenseEngine.DEFAULT_CATEGORIES.forEach { preset ->
                        FilterChip(
                            selected = category.equals(preset, ignoreCase = true),
                            onClick = {
                                category = preset
                                errorMessage = null
                            },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                OutlinedTextField(
                    value = category,
                    onValueChange = {
                        category = it
                        errorMessage = null
                    },
                    label = { Text(strings.expenseCategoryLabel) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expense_category_input")
                )

                OutlinedTextField(
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        errorMessage = null
                    },
                    label = { Text("${strings.expenseAmountLabel} ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expense_amount_input")
                )

                // Date Picker Row
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expense_date_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = strings.expenseDateLabel,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("${strings.expenseDateLabel}: ${dateFormat.format(Date(dateEpochMs))}")
                }

                // Paid By Chips + TextField
                Text(
                    text = strings.expensePaidByLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ExpenseEngine.DEFAULT_PAID_BY_OPTIONS.forEach { method ->
                        FilterChip(
                            selected = paidBy.equals(method, ignoreCase = true),
                            onClick = { paidBy = method },
                            label = { Text(method, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                OutlinedTextField(
                    value = paidBy,
                    onValueChange = { paidBy = it },
                    label = { Text(strings.expensePaidByLabel) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expense_paid_by_input")
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(strings.expenseNoteLabel) },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expense_note_input")
                )

                // Recurring Monthly toggle (for standalone / template expenses)
                if (initialExpense?.recurringParentId == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = strings.recurringMonthlyLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = strings.recurringMonthlyHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isRecurringMonthly,
                                onCheckedChange = { isRecurringMonthly = it },
                                modifier = Modifier.testTag("expense_recurring_switch")
                            )
                        }
                    }
                }

                errorMessage?.let { msg ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelMedium,
                        color = DangerRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanCat = category.trim()
                    val parsedAmount = amountText.trim().replace(",", "").toDoubleOrNull()
                    when {
                        cleanCat.isBlank() -> errorMessage = "Category is required"
                        parsedAmount == null || parsedAmount <= 0.0 -> errorMessage = "Enter a valid amount > 0"
                        else -> {
                            val entity = (initialExpense ?: ExpenseEntity(
                                id = "",
                                category = cleanCat,
                                amount = parsedAmount,
                                note = note.trim(),
                                dateEpochMs = dateEpochMs,
                                paidBy = paidBy.trim().ifBlank { "Cash" },
                                updatedAtMs = System.currentTimeMillis(),
                                isRecurringMonthly = isRecurringMonthly
                            )).copy(
                                category = cleanCat,
                                amount = parsedAmount,
                                note = note.trim(),
                                dateEpochMs = dateEpochMs,
                                paidBy = paidBy.trim().ifBlank { "Cash" },
                                isRecurringMonthly = if (initialExpense?.recurringParentId != null) false else isRecurringMonthly,
                                updatedAtMs = System.currentTimeMillis()
                            )
                            onSave(entity)
                        }
                    }
                },
                modifier = Modifier.testTag("expense_save_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = dateEpochMs)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { picked ->
                            dateEpochMs = picked
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}
