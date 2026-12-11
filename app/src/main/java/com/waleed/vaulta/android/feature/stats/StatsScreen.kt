@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package com.waleed.vaulta.android.feature.stats

import android.view.LayoutInflater
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.ValueFormatter
import com.waleed.vaulta.android.R
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import com.waleed.vaulta.android.feature.home.AddCreditOweDialog
import com.waleed.vaulta.android.feature.home.SplitDetailsEditDialog
import com.waleed.vaulta.android.feature.home.TransactionItem
import com.waleed.vaulta.android.feature.transactionlist.TransactionReceiptDialog
import com.waleed.vaulta.android.ui.theme.Green
import com.waleed.vaulta.android.ui.theme.LightGrey
import com.waleed.vaulta.android.ui.theme.Red
import com.waleed.vaulta.android.ui.theme.Typography
import com.waleed.vaulta.android.utils.NavRouts
import com.waleed.vaulta.android.utils.Utils
import com.waleed.vaulta.android.widget.ExpenseTextView
import kotlinx.coroutines.launch

@Composable
fun StatsScreen(
    navController: NavController,
    viewModel: StatsViewModel = hiltViewModel()
) {
    val selectedType by viewModel.selectedType.collectAsStateWithLifecycle()
    val rawSummaries by viewModel.entries.collectAsStateWithLifecycle()
    val topExpense by viewModel.topEntries.collectAsStateWithLifecycle()
    val chartData = viewModel.getChartData(rawSummaries)

    val scope = rememberCoroutineScope()
    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val currentUserId = currentUser?.id ?: ""
    val currentCurrency by CurrencyManager.selectedCurrency.collectAsStateWithLifecycle()
    var pendingDeleteExpense by remember { mutableStateOf<ExpenseEntity?>(null) }
    var selectedItemForReceipt by remember { mutableStateOf<ExpenseEntity?>(null) }
    var editingCreditOweEntity by remember { mutableStateOf<com.waleed.vaulta.android.data.model.CreditOweEntity?>(null) }
    var pendingSettleSplitGroup by remember { mutableStateOf<Pair<String, List<SharedSplitEntity>>?>(null) }
    var editingSplitGroup by remember { mutableStateOf<Pair<SharedSplitEntity, List<SharedSplitEntity>>?>(null) }

    LaunchedEffect(Unit) {
        viewModel.syncData()
    }

    editingSplitGroup?.let { (targetSplit, groupSplits) ->
        SplitDetailsEditDialog(
            targetSplit = targetSplit,
            groupSplits = groupSplits,
            currentUserId = currentUserId,
            onDismiss = { editingSplitGroup = null },
            onSave = { updated ->
                viewModel.updateSharedSplit(updated)
                editingSplitGroup = null
            },
            onOpenSettleDialog = {
                val pending = groupSplits.filter { it.status.equals("PENDING", ignoreCase = true) }
                if (pending.isNotEmpty()) {
                    pendingSettleSplitGroup = Pair(targetSplit.title, pending)
                }
                editingSplitGroup = null
            }
        )
    }

    pendingSettleSplitGroup?.let { (splitTitle, groupSplits) ->
        com.waleed.vaulta.android.feature.home.SplitSettleUpDialog(
            splitTitle = splitTitle,
            totalBill = groupSplits.firstOrNull()?.totalAmount ?: 0.0,
            pendingSplits = groupSplits,
            onDismiss = { pendingSettleSplitGroup = null },
            onSettleAll = {
                val gid = groupSplits.firstOrNull()?.groupId
                if (gid != null) {
                    viewModel.settleAllInSplitGroup(gid)
                } else {
                    groupSplits.forEach { viewModel.settleSharedSplit(it.id) }
                }
                pendingSettleSplitGroup = null
            },
            onSettleCustom = { selectedSplits, customAmounts ->
                viewModel.settleSplitCustom(selectedSplits, customAmounts)
                pendingSettleSplitGroup = null
            }
        )
    }

    selectedItemForReceipt?.let { item ->
        TransactionReceiptDialog(
            item = item,
            onEdit = { viewModel.updateExpense(it) },
            onDelete = {
                pendingDeleteExpense = it
                selectedItemForReceipt = null
            },
            onDismiss = { selectedItemForReceipt = null }
        )
    }

    if (pendingDeleteExpense != null) {
        var isSubmittingDelete by remember(pendingDeleteExpense) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { pendingDeleteExpense = null },
            title = {
                Text(
                    text = "Delete Record?",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = Red
                )
            },
            text = {
                Text(
                    text = "Are you sure you want to delete this record?",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isSubmittingDelete) return@Button
                        isSubmittingDelete = true
                        pendingDeleteExpense?.let { viewModel.deleteItem(it) }
                        pendingDeleteExpense = null
                    },
                    enabled = !isSubmittingDelete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Red,
                        disabledContainerColor = Red.copy(alpha = 0.6f)
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Delete",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteExpense = null }
                ) {
                    Text(text = "Cancel", color = LightGrey)
                }
            }
        )
    }

    editingCreditOweEntity?.let { co ->
        AddCreditOweDialog(
            initialEntity = co,
            onDismiss = { editingCreditOweEntity = null },
            onLookupContact = { query -> viewModel.lookupVaultaContact(query) },
            onSearchUsers = { query -> viewModel.searchVaultaUsers(query) },
            onSettle = {
                viewModel.settleCreditOwe(co.id)
                editingCreditOweEntity = null
            },
            onSave = { personName, amount, type, note, contact, counterpartyId ->
                val updated = co.copy(
                    personName = personName,
                    amount = amount,
                    type = type,
                    note = note,
                    counterpartyContact = contact,
                    counterpartyId = counterpartyId
                )
                viewModel.updateCreditOwe(updated)
                editingCreditOweEntity = null
            }
        )
    }

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp, start = 16.dp, end = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_back),
                    contentDescription = "Back",
                    modifier = Modifier
                        .size(24.dp)
                        .clickable {
                            navController.navigateUp()
                        },
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface)
                )
                ExpenseTextView(
                    text = "Statistics",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 8.dp)
                )
                Box(
                    modifier = Modifier
                        .wrapContentWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF10B981).copy(alpha = 0.16f))
                        .clickable {
                            navController.navigate(NavRouts.money_recap)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "✨ Money Recap",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF10B981),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    ) { paddingValues ->
        val handleItemClick: (ExpenseEntity) -> Unit = { item ->
            if (item.uuid.startsWith("co_")) {
                val realId = item.uuid.removePrefix("co_")
                scope.launch {
                    editingCreditOweEntity = viewModel.getCreditOweById(realId)
                }
            } else if (item.uuid.startsWith("sp_")) {
                val realId = item.uuid.removePrefix("sp_")
                scope.launch {
                    val allSplits = viewModel.sharedSplits.value
                    val targetSplit = allSplits.firstOrNull { it.id == realId }
                    if (targetSplit != null) {
                        val groupSplits = if (targetSplit.groupId != null) {
                            allSplits.filter { it.groupId == targetSplit.groupId }
                        } else {
                            listOf(targetSplit)
                        }
                        editingSplitGroup = Pair(targetSplit, groupSplits)
                    } else {
                        navController.navigate("/all_transactions")
                    }
                }
            } else {
                selectedItemForReceipt = item
            }
        }

        var lastSettleClickMs by remember { mutableStateOf(0L) }
        val handleSettleClick: (ExpenseEntity) -> Unit = { item ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastSettleClickMs >= 600L) {
                lastSettleClickMs = now
                if (item.uuid.startsWith("co_")) {
                    val realId = item.uuid.removePrefix("co_")
                    viewModel.settleCreditOwe(realId)
                } else if (item.uuid.startsWith("sp_")) {
                    val realId = item.uuid.removePrefix("sp_")
                    scope.launch {
                        val allSplits = viewModel.sharedSplits.value
                        val targetSplit = allSplits.firstOrNull { it.id == realId }
                        val groupSplits = if (targetSplit?.groupId != null) {
                            allSplits.filter { it.groupId == targetSplit.groupId && it.status.equals("PENDING", ignoreCase = true) }
                        } else {
                            listOfNotNull(targetSplit?.takeIf { it.status.equals("PENDING", ignoreCase = true) })
                        }
                        if (groupSplits.isNotEmpty()) {
                            pendingSettleSplitGroup = Pair(targetSplit?.title ?: item.title, groupSplits)
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            // 1. Responsive 3-tab selector (never wraps vertically on narrow/scaled phones)
            item(key = "stats_tabs") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterTab(
                        title = "Expenses",
                        isSelected = selectedType == "Expense",
                        selectedColor = Red,
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.onTypeSelected("Expense") }
                    )
                    FilterTab(
                        title = "Income",
                        isSelected = selectedType == "Income",
                        selectedColor = Green,
                        modifier = Modifier.weight(0.95f),
                        onClick = { viewModel.onTypeSelected("Income") }
                    )
                    FilterTab(
                        title = "Credit / Owe",
                        isSelected = selectedType == "Credit",
                        selectedColor = Color(0xFFF59E0B),
                        modifier = Modifier.weight(1.2f),
                        onClick = { viewModel.onTypeSelected("Credit") }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // 2. Summary Card
            item(key = "stats_summary_card") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(12.dp)
                ) {
                    if (selectedType == "Credit") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                ExpenseTextView(
                                    text = "You Owe",
                                    fontSize = 12.sp,
                                    color = Color(0xFFEC4899),
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                ExpenseTextView(
                                    text = Utils.formatCurrency(chartData.totalAmount),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFEC4899)
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                ExpenseTextView(
                                    text = "Owed to You",
                                    fontSize = 12.sp,
                                    color = Color(0xFFA855F7),
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                ExpenseTextView(
                                    text = Utils.formatCurrency(chartData.secondaryTotalAmount),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFA855F7)
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                ExpenseTextView(
                                    text = "Total ${if (selectedType == "Income") "Earned" else "Spent"}",
                                    fontSize = 12.sp,
                                    color = LightGrey,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                ExpenseTextView(
                                    text = Utils.formatCurrency(chartData.totalAmount),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selectedType == "Income") Green else MaterialTheme.colorScheme.onSurface
                                )
                            }

                            ExpenseTextView(
                                text = "${chartData.entries.size} Record${if (chartData.entries.size != 1) "s" else ""}",
                                fontSize = 12.sp,
                                color = LightGrey
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            // 3. Chart area (compact height = 200.dp so list below stays visible)
            item(key = "stats_chart") {
                if (chartData.entries.isEmpty() && chartData.secondaryEntries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_stats),
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                colorFilter = ColorFilter.tint(LightGrey)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            ExpenseTextView(
                                text = "No ${if (selectedType == "Credit") "credit / owe" else selectedType.lowercase()} data recorded yet.",
                                color = LightGrey,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    StatsLineChart(
                        entries = chartData.entries,
                        secondaryEntries = chartData.secondaryEntries,
                        labels = chartData.labels,
                        chartMode = selectedType
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 4. Scrollable Transaction Breakdown Lists
            if (selectedType == "Credit") {
                val topCreditItems = topExpense.filter { it.type.equals("Owed to You", ignoreCase = true) || it.type.equals("Credit", ignoreCase = true) }
                val topOweItems = topExpense.filter { it.type.equals("You Owe", ignoreCase = true) || it.type.equals("Owe", ignoreCase = true) }

                if (topCreditItems.isNotEmpty() || topOweItems.isEmpty()) {
                    item(key = "header_top_credit") {
                        StatsSectionHeader(
                            title = "Top Credit",
                            showSeeAll = true,
                            onSeeAllClicked = { navController.navigate("/all_transactions") }
                        )
                    }
                }
                if (topCreditItems.isNotEmpty()) {
                    items(
                        items = topCreditItems,
                        key = { item -> "credit_${item.uuid.ifBlank { item.id?.toString() ?: "${item.title}_${item.date}_${item.amount}" }}" }
                    ) { item ->
                        StatsTransactionRow(
                            item = item,
                            currentCurrency = currentCurrency,
                            onItemClicked = handleItemClick,
                            onDeleteClicked = { pendingDeleteExpense = it },
                            onSettleClicked = handleSettleClick
                        )
                    }
                } else if (topOweItems.isEmpty()) {
                    item(key = "empty_credit_owe") {
                        ExpenseTextView(
                            text = "No pending credit or owe records.",
                            fontSize = 13.sp,
                            color = LightGrey,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                }

                if (topOweItems.isNotEmpty()) {
                    item(key = "header_top_owe") {
                        Spacer(modifier = Modifier.height(8.dp))
                        StatsSectionHeader(
                            title = "Top Owe",
                            showSeeAll = topCreditItems.isEmpty(),
                            onSeeAllClicked = { navController.navigate("/all_transactions") }
                        )
                    }
                    items(
                        items = topOweItems,
                        key = { item -> "owe_${item.uuid.ifBlank { item.id?.toString() ?: "${item.title}_${item.date}_${item.amount}" }}" }
                    ) { item ->
                        StatsTransactionRow(
                            item = item,
                            currentCurrency = currentCurrency,
                            onItemClicked = handleItemClick,
                            onDeleteClicked = { pendingDeleteExpense = it },
                            onSettleClicked = handleSettleClick
                        )
                    }
                }
            } else {
                val listTitle = if (selectedType == "Income") "Top Income" else "Top Expenses"
                item(key = "header_top_$selectedType") {
                    StatsSectionHeader(
                        title = listTitle,
                        showSeeAll = true,
                        onSeeAllClicked = { navController.navigate("/all_transactions") }
                    )
                }
                if (topExpense.isEmpty()) {
                    item(key = "empty_$selectedType") {
                        ExpenseTextView(
                            text = "No ${selectedType.lowercase()} records yet.",
                            fontSize = 13.sp,
                            color = LightGrey,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                } else {
                    items(
                        items = topExpense,
                        key = { item -> "top_${selectedType}_${item.uuid.ifBlank { item.id?.toString() ?: "${item.title}_${item.date}_${item.amount}" }}" }
                    ) { item ->
                        StatsTransactionRow(
                            item = item,
                            currentCurrency = currentCurrency,
                            onItemClicked = handleItemClick,
                            onDeleteClicked = { pendingDeleteExpense = it },
                            onSettleClicked = handleSettleClick
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsSectionHeader(
    title: String,
    showSeeAll: Boolean,
    onSeeAllClicked: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Box(modifier = Modifier.fillMaxWidth()) {
            ExpenseTextView(
                text = title,
                style = Typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (showSeeAll) {
                ExpenseTextView(
                    text = "See all",
                    style = Typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clickable { onSeeAllClicked() }
                )
            }
        }
        Spacer(modifier = Modifier.size(10.dp))
    }
}

@Composable
private fun StatsTransactionRow(
    item: ExpenseEntity,
    currentCurrency: com.waleed.vaulta.android.data.model.CurrencyItem,
    onItemClicked: (ExpenseEntity) -> Unit,
    onDeleteClicked: (ExpenseEntity) -> Unit,
    onSettleClicked: (ExpenseEntity) -> Unit
) {
    val currentItem by rememberUpdatedState(item)
    val haptic = LocalHapticFeedback.current
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { dismissValue ->
            if (dismissValue == SwipeToDismissBoxValue.EndToStart || dismissValue == SwipeToDismissBoxValue.StartToEnd) {
                onDeleteClicked(currentItem)
                false
            } else false
        },
        positionalThreshold = { totalDistance -> totalDistance * 0.35f }
    )

    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
        SwipeToDismissBox(
            state = dismissState,
            backgroundContent = {
                val alignment = if (dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd
                val targetProgress = kotlin.math.abs(dismissState.progress)
                val bgAlpha = if (targetProgress >= 0.55f) 1f else (targetProgress * 1.5f).coerceIn(0.1f, 0.7f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Red.copy(alpha = bgAlpha))
                        .padding(horizontal = 20.dp),
                    contentAlignment = alignment
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_delete),
                        contentDescription = "Delete",
                        tint = Color.White.copy(alpha = if (targetProgress >= 0.55f) 1f else 0.7f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            },
            content = {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val icon = Utils.getItemIcon(item)
                    val isCreditOwe = item.type == "Owed to You" || item.type == "You Owe"
                    val isSplit = item.type == "Split" || item.uuid.startsWith("sp_")
                    val isOwedToMe = when {
                        item.type == "Income" || item.type == "Credit" -> true
                        item.type == "You Owe" || item.type == "Owe" -> false
                        item.type == "Owed to You" -> !item.note.orEmpty().contains("(you owe)")
                        isSplit -> !item.note.orEmpty().contains("(you owe)")
                        else -> false
                    }
                    val isSettled = item.note?.contains("[SETTLED]") == true
                    val badge = when {
                        isSplit -> if (isOwedToMe) "Split" else "You Owe"
                        isCreditOwe -> item.type
                        else -> null
                    }
                    val itemColor = when {
                        isSplit || isCreditOwe -> Color(0xFFF59E0B)
                        isOwedToMe -> Green
                        else -> Red
                    }
                    val signedAmount = if (isOwedToMe) item.amount else item.amount * -1

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onItemClicked(item) },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onItemClicked(item)
                                }
                            )
                    ) {
                        TransactionItem(
                            title = item.title,
                            amount = Utils.formatCurrency(signedAmount, currentCurrency),
                            icon = icon,
                            date = Utils.formatStringDateToMonthDayYear(item.date),
                            color = itemColor,
                            note = item.note,
                            badgeText = badge,
                            showSettleUp = (isCreditOwe || isSplit) && !isSettled,
                            onSettleUp = { onSettleClicked(item) }
                        )
                    }
                }
            }
        )
    }
}

@Composable
fun FilterTab(
    title: String,
    isSelected: Boolean,
    selectedColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (isSelected) selectedColor.copy(alpha = 0.15f) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            color = if (isSelected) selectedColor else LightGrey,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun StatsLineChart(
    entries: List<Entry>,
    secondaryEntries: List<Entry> = emptyList(),
    labels: List<String>,
    chartMode: String
) {
    val context = LocalContext.current
    val isCredit = chartMode == "Credit"
    val isIncome = chartMode == "Income"

    val primaryColor = when {
        isCredit -> android.graphics.Color.parseColor("#EC4899") // Pink for "You Owe"
        isIncome -> android.graphics.Color.parseColor("#2E7D32")
        else -> android.graphics.Color.parseColor("#2F7E79")
    }
    val secondaryColor = android.graphics.Color.parseColor("#A855F7") // Purple for "Owed to You"

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        if (isCredit) {
            // Legend for Credit & Owe dual line chart
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(Color(0xFFEC4899), shape = RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(6.dp))
                ExpenseTextView(
                    text = "You Owe",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFEC4899)
                )

                Spacer(modifier = Modifier.width(20.dp))

                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(Color(0xFFA855F7), shape = RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(6.dp))
                ExpenseTextView(
                    text = "Owed to You",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFA855F7)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }

        AndroidView(
            factory = {
                val view = LayoutInflater.from(context).inflate(R.layout.stats_line_chart, null)
                view
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
            update = { view ->
                try {
                    val lineChart = view.findViewById<LineChart>(R.id.lineChart)

                    lineChart.description.isEnabled = false
                    lineChart.legend.isEnabled = false
                    lineChart.setTouchEnabled(true)
                    lineChart.isDragEnabled = true
                    lineChart.setScaleEnabled(false)
                    lineChart.setPinchZoom(false)
                    lineChart.setDrawGridBackground(false)

                    val dataSets = mutableListOf<com.github.mikephil.charting.interfaces.datasets.ILineDataSet>()

                    if (entries.isNotEmpty()) {
                        val primaryLabel = if (isCredit) "You Owe" else if (isIncome) "Income" else "Expenses"
                        val dataSet1 = LineDataSet(entries, primaryLabel).apply {
                            color = primaryColor
                            lineWidth = 3f
                            mode = LineDataSet.Mode.CUBIC_BEZIER
                            axisDependency = YAxis.AxisDependency.LEFT
                            setDrawCircles(true)
                            circleRadius = 5f
                            setCircleColor(primaryColor)
                            setDrawCircleHole(true)
                            circleHoleRadius = 2.5f
                            circleHoleColor = android.graphics.Color.WHITE
                            setDrawValues(true)
                            valueTextSize = 10f
                            valueTextColor = primaryColor
                            valueFormatter = object : ValueFormatter() {
                                override fun getFormattedValue(value: Float): String {
                                    return "${CurrencyManager.getSelectedCurrencySymbol()}${value.toInt()}"
                                }
                            }
                            setDrawFilled(!isCredit)
                            if (!isCredit) {
                                val drawable = ContextCompat.getDrawable(context, R.drawable.char_gradient)
                                drawable?.let { fillDrawable = it }
                            }
                        }
                        dataSets.add(dataSet1)
                    }

                    if (isCredit && secondaryEntries.isNotEmpty()) {
                        val dataSet2 = LineDataSet(secondaryEntries, "Owed to You").apply {
                            color = secondaryColor
                            lineWidth = 3f
                            mode = LineDataSet.Mode.CUBIC_BEZIER
                            axisDependency = YAxis.AxisDependency.LEFT
                            setDrawCircles(true)
                            circleRadius = 5f
                            setCircleColor(secondaryColor)
                            setDrawCircleHole(true)
                            circleHoleRadius = 2.5f
                            circleHoleColor = android.graphics.Color.WHITE
                            setDrawValues(true)
                            valueTextSize = 10f
                            valueTextColor = secondaryColor
                            valueFormatter = object : ValueFormatter() {
                                override fun getFormattedValue(value: Float): String {
                                    return "${CurrencyManager.getSelectedCurrencySymbol()}${value.toInt()}"
                                }
                            }
                            setDrawFilled(false)
                        }
                        dataSets.add(dataSet2)
                    }

                    // Left Y-Axis
                    lineChart.axisLeft.apply {
                        isEnabled = true
                        setDrawGridLines(true)
                        gridColor = android.graphics.Color.parseColor("#E8EAEA")
                        textColor = android.graphics.Color.GRAY
                        axisMinimum = 0f
                        setLabelCount(4, true)
                        valueFormatter = object : ValueFormatter() {
                            override fun getFormattedValue(value: Float): String {
                                val s = CurrencyManager.getSelectedCurrencySymbol(); return if (value >= 1000) "$s${(value / 1000).toInt()}k" else "$s${value.toInt()}"
                            }
                        }
                    }

                    // Right Y-Axis (disabled)
                    lineChart.axisRight.isEnabled = false

                    // X-Axis
                    lineChart.xAxis.apply {
                        isEnabled = true
                        position = XAxis.XAxisPosition.BOTTOM
                        setDrawGridLines(false)
                        setDrawAxisLine(true)
                        axisLineColor = android.graphics.Color.parseColor("#E8EAEA")
                        textColor = android.graphics.Color.GRAY
                        granularity = 1f
                        setLabelCount(minOf(labels.size, 5).coerceAtLeast(1), true)
                        valueFormatter = object : ValueFormatter() {
                            override fun getFormattedValue(value: Float): String {
                                val index = value.toInt()
                                return if (index in labels.indices) labels[index] else ""
                            }
                        }
                        val effectiveCount = maxOf(entries.size, secondaryEntries.size)
                        if (effectiveCount <= 1) {
                            axisMinimum = -0.5f
                            axisMaximum = 1f
                        } else {
                            axisMinimum = -0.2f
                            axisMaximum = (effectiveCount - 0.8f).coerceAtLeast(1f)
                        }
                    }

                    if (dataSets.isNotEmpty()) {
                        lineChart.data = LineData(dataSets)
                        lineChart.notifyDataSetChanged()
                        lineChart.invalidate()
                    } else {
                        lineChart.clear()
                    }
                } catch (t: Throwable) {
                    android.util.Log.e("StatsLineChart", "Safe catch during chart update", t)
                }
            }
        )
    }
}
