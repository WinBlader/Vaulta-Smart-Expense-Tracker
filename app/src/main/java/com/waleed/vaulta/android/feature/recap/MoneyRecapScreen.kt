@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.waleed.vaulta.android.feature.recap

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.CurrencyItem
import com.waleed.vaulta.android.utils.Utils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TOTAL_RECAP_SLIDES = 6
private const val SLIDE_DURATION_MS = 5_000L

@Composable
fun MoneyRecapScreen(
    navController: NavController,
    viewModel: MoneyRecapViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentCurrency by CurrencyManager.selectedCurrency.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { TOTAL_RECAP_SLIDES })
    var isPaused by remember { mutableStateOf(false) }

    // Reset story deck to Slide 1 whenever Monthly/Yearly or specific period changes
    LaunchedEffect(uiState.pagerResetNonce) {
        if (uiState.pagerResetNonce > 0) {
            pagerState.scrollToPage(0)
        }
    }

    val slideProgress = remember { Animatable(0f) }
    val recapData = uiState.recapData
    val isStoryActive = recapData?.hasTransactions == true

    // Reset slide progress only once the target slide has settled or period changes
    LaunchedEffect(pagerState.settledPage, uiState.pagerResetNonce, uiState.selectedOption) {
        slideProgress.snapTo(0f)
    }

    // Auto-advance timer keyed on settledPage so animateScrollToPage is never cancelled at 50% scroll
    LaunchedEffect(
        pagerState.settledPage,
        pagerState.isScrollInProgress,
        uiState.pagerResetNonce,
        uiState.selectedOption,
        isPaused,
        isStoryActive
    ) {
        if (!isStoryActive) {
            slideProgress.snapTo(0f)
            return@LaunchedEffect
        }
        val settled = pagerState.settledPage
        if (!isPaused && !pagerState.isScrollInProgress) {
            val startVal = slideProgress.value
            val remainingMs = ((1f - startVal) * SLIDE_DURATION_MS).toLong().coerceAtLeast(100L)
            slideProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = remainingMs.toInt(), easing = { it })
            )
            if (settled < TOTAL_RECAP_SLIDES - 1 && !pagerState.isScrollInProgress) {
                slideProgress.snapTo(0f)
                scope.launch {
                    pagerState.animateScrollToPage(settled + 1)
                }
            }
        } else {
            slideProgress.stop()
        }
    }

    val backgroundBrush = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF071A16),
            Color(0xFF0D2823),
            Color(0xFF101827)
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Segmented Story Progress Bars + Close Button
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (index in 0 until TOTAL_RECAP_SLIDES) {
                    val progressValue = when {
                        !isStoryActive -> 0f
                        index < pagerState.currentPage -> 1f
                        index == pagerState.currentPage -> slideProgress.value
                        else -> 0f
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.22f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progressValue.coerceIn(0f, 1f))
                                .background(Color(0xFF10B981))
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Top Brand & Period Mode Toggle + Close (X)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "✨ Vaulta Money Recap",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = uiState.selectedOption.label,
                        color = Color(0xFF6EE7B7),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Period Toggle: Monthly vs Yearly
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.1f))
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PeriodModePill(
                        label = "Monthly",
                        selected = uiState.periodType == RecapPeriodType.MONTHLY,
                        onClick = { viewModel.selectPeriodType(RecapPeriodType.MONTHLY) }
                    )
                    PeriodModePill(
                        label = "Yearly",
                        selected = uiState.periodType == RecapPeriodType.YEARLY,
                        onClick = { viewModel.selectPeriodType(RecapPeriodType.YEARLY) }
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                IconButton(
                    onClick = { navController.navigateUp() },
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Recap",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Horizontal Month / Year Chips Selector
            val periodChips = if (uiState.periodType == RecapPeriodType.MONTHLY) {
                uiState.monthlyOptions
            } else {
                uiState.yearlyOptions
            }
            if (periodChips.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    items(periodChips, key = { "${it.year}_${it.month ?: 0}" }) { option ->
                        val isSelected = option.year == uiState.selectedOption.year &&
                            option.month == uiState.selectedOption.month
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    if (isSelected) Color(0xFF10B981)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .clickable { viewModel.selectPeriod(option) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = option.label,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color(0xFF042119) else Color.White.copy(alpha = 0.85f),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        // 2. Story Stage or Empty State
        if (recapData == null || !recapData.hasTransactions) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF102622)),
                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = "✨", fontSize = 40.sp)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "No Transactions in ${uiState.selectedOption.label}",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Switch to Yearly view or select another active month to explore your Vaulta Money Recap.",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.5.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = {
                                val nextType = if (uiState.periodType == RecapPeriodType.MONTHLY) {
                                    RecapPeriodType.YEARLY
                                } else {
                                    RecapPeriodType.MONTHLY
                                }
                                viewModel.selectPeriodType(nextType)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(
                                text = if (uiState.periodType == RecapPeriodType.MONTHLY) "Switch to Yearly Recap" else "Switch to Monthly Recap",
                                color = Color(0xFF042119),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downTime = System.currentTimeMillis()
                            isPaused = true
                            var maxDistance = 0f
                            var lastChange = down
                            var cancelled = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Final)
                                    val tracked = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (tracked == null) {
                                        cancelled = true
                                        break
                                    }
                                    lastChange = tracked
                                    val dist = (tracked.position - down.position).getDistance()
                                    if (dist > maxDistance) {
                                        maxDistance = dist
                                    }
                                    if (event.changes.none { it.pressed }) {
                                        break
                                    }
                                }
                            } finally {
                                isPaused = false
                            }
                            val durationMs = System.currentTimeMillis() - downTime
                            if (!cancelled &&
                                maxDistance < touchSlop &&
                                durationMs < 250L &&
                                !lastChange.isConsumed &&
                                !pagerState.isScrollInProgress
                            ) {
                                val basePage = pagerState.settledPage
                                val targetPage = if (down.position.x < size.width * 0.35f) {
                                    basePage - 1
                                } else {
                                    basePage + 1
                                }
                                if (targetPage in 0 until TOTAL_RECAP_SLIDES) {
                                    scope.launch {
                                        slideProgress.snapTo(0f)
                                        pagerState.animateScrollToPage(targetPage)
                                    }
                                }
                            }
                        }
                    }
            ) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    flingBehavior = PagerDefaults.flingBehavior(state = pagerState),
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    when (page) {
                        0 -> CashflowSnapshotSlide(recapData, currentCurrency)
                        1 -> TopCategorySlide(recapData, currentCurrency)
                        2 -> PeakDayAndSplurgeSlide(recapData, currentCurrency)
                        3 -> FrequentPayeeSlide(recapData, currentCurrency)
                        4 -> SplitAndSquadSlide(recapData, currentCurrency)
                        5 -> PersonaAndShareSlide(
                            recap = recapData,
                            currency = currentCurrency,
                            hideExactAmounts = uiState.hideExactAmounts,
                            onTogglePrivacy = { viewModel.togglePrivacyMode(it) },
                            onShareCard = {
                                MoneyRecapShareHelper.shareRecapCardPng(
                                    context = context,
                                    recap = recapData,
                                    currency = currentCurrency,
                                    hideExactAmounts = uiState.hideExactAmounts
                                )
                            }
                        )
                    }
                }
            }

            // Bottom subtle navigation hint
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Swipe or tap • Hold to pause",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.55f)
                )
                Text(
                    text = "${pagerState.currentPage + 1} / $TOTAL_RECAP_SLIDES",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF6EE7B7)
                )
            }
        }
    }
}

@Composable
private fun PeriodModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color(0xFF10B981) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color(0xFF042119) else Color.White.copy(alpha = 0.8f),
            maxLines = 1,
            softWrap = false
        )
    }
}

// =========================================================================
// Slide 1: Cashflow & Savings Snapshot (Animated Count-Up)
// =========================================================================
@Composable
private fun CashflowSnapshotSlide(recap: MoneyRecapData, currency: CurrencyItem) {
    val factor = remember(recap.periodOption) { Animatable(0f) }
    LaunchedEffect(recap.periodOption) {
        factor.snapTo(0f)
        factor.animateTo(1f, animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing))
    }

    val animIncome = recap.totalIncome * factor.value
    val animExpense = recap.totalExpense * factor.value
    val animNet = recap.netSaved * factor.value
    val animSavingsRate = (recap.savingsRatePercent * factor.value).toInt()

    SlideContainer(
        eyebrow = "CASHFLOW & SAVINGS SNAPSHOT",
        accentColor = Color(0xFF10B981),
        headline = if (recap.netSaved >= 0) "You stayed in the green." else "Heavy outflow this period."
    ) {
        RecapMetricCard(
            title = "Total Income",
            value = Utils.formatCurrency(animIncome, currency),
            valueColor = Color(0xFF34D399),
            accentBg = Color(0xFF10B981).copy(alpha = 0.14f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        RecapMetricCard(
            title = "Total Spent",
            value = Utils.formatCurrency(animExpense, currency),
            valueColor = Color(0xFFFB7185),
            accentBg = Color(0xFFF43F5E).copy(alpha = 0.14f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        RecapMetricCard(
            title = "Net Saved",
            value = Utils.formatCurrency(animNet, currency),
            valueColor = if (recap.netSaved >= 0) Color(0xFF6EE7B7) else Color(0xFFFCA5A5),
            accentBg = Color(0xFF2F7E79).copy(alpha = 0.25f)
        )
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HighlightPill(
                label = "Savings Rate",
                value = if (recap.totalIncome > 0) "$animSavingsRate%" else "N/A",
                tint = Color(0xFF34D399),
                modifier = Modifier.weight(1f)
            )
            HighlightPill(
                label = "Vs Prior Period",
                value = recap.spendComparisonText,
                tint = Color(0xFFFBBF24),
                modifier = Modifier.weight(1.4f)
            )
        }
    }
}

// =========================================================================
// Slide 2: Top Spending Category
// =========================================================================
@Composable
private fun TopCategorySlide(recap: MoneyRecapData, currency: CurrencyItem) {
    SlideContainer(
        eyebrow = "TOP SPENDING CATEGORY",
        accentColor = Color(0xFFF59E0B),
        headline = if (recap.totalExpense > 0) "${recap.topCategoryName} led your wallet." else "Zero expenses recorded."
    ) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFF59E0B).copy(alpha = 0.14f)),
            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "#1 Category • ${recap.topCategorySharePercent.toInt()}% of spends",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFBBF24)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = recap.topCategoryName,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = Utils.formatCurrency(recap.topCategoryAmount, currency),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFCD34D)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "${recap.topCategoryTxCount} transactions • Avg ${Utils.formatCurrency(recap.topCategoryAvgSpend, currency)} each",
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = 0.8f)
                )
            }
        }

        if (recap.topCategories.size > 1) {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Top Category Breakdown",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = 0.7f)
            )
            Spacer(modifier = Modifier.height(8.dp))
            recap.topCategories.forEach { cat ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${cat.category} (${cat.count})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                        Text(
                            text = "${Utils.formatCurrency(cat.amount, currency)} (${cat.sharePercent.toInt()}%)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFBBF24)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { (cat.sharePercent / 100.0).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = Color(0xFFF59E0B),
                        trackColor = Color.White.copy(alpha = 0.12f)
                    )
                }
            }
        }
    }
}

// =========================================================================
// Slide 3: Peak Spend Day & Biggest Splurge
// =========================================================================
@Composable
private fun PeakDayAndSplurgeSlide(recap: MoneyRecapData, currency: CurrencyItem) {
    SlideContainer(
        eyebrow = "PEAK SPEND DAY & SPLURGE",
        accentColor = Color(0xFFEC4899),
        headline = if (recap.peakDayAmount > 0) "${recap.peakDayOfWeek} hit the hardest." else "Quiet spending days."
    ) {
        RecapMetricCard(
            title = "Highest Spending Day of Week",
            value = recap.peakDayOfWeek,
            subtitle = "${Utils.formatCurrency(recap.peakDayAmount, currency)} total spent on ${recap.peakDayOfWeek}",
            valueColor = Color(0xFFF472B6),
            accentBg = Color(0xFFEC4899).copy(alpha = 0.14f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        RecapMetricCard(
            title = "Busiest Spend Date",
            value = recap.busiestDateLabel,
            subtitle = "${Utils.formatCurrency(recap.busiestDateAmount, currency)} across ${recap.busiestDateTxCount} transactions",
            valueColor = Color(0xFF38BDF8),
            accentBg = Color(0xFF0EA5E9).copy(alpha = 0.14f)
        )
        Spacer(modifier = Modifier.height(12.dp))
        RecapMetricCard(
            title = "Biggest Single Splurge",
            value = Utils.formatCurrency(recap.biggestSplurgeAmount, currency),
            subtitle = "${recap.biggestSplurgeTitle} • ${recap.biggestSplurgeDate}",
            valueColor = Color(0xFFFBBF24),
            accentBg = Color(0xFFF59E0B).copy(alpha = 0.14f)
        )
    }
}

// =========================================================================
// Slide 4: Most Frequent Payee / Merchant
// =========================================================================
@Composable
private fun FrequentPayeeSlide(recap: MoneyRecapData, currency: CurrencyItem) {
    SlideContainer(
        eyebrow = "MOST FREQUENT PAYEE",
        accentColor = Color(0xFF38BDF8),
        headline = if (recap.topPayeeCount > 0) "You paid ${recap.topPayeeName} ${recap.topPayeeCount} time${if (recap.topPayeeCount != 1) "s" else ""}." else "No repeat payees yet."
    ) {
        if (recap.topPayeeCount > 0) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0EA5E9).copy(alpha = 0.14f)),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "#1 RECIPIENT / MERCHANT",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF7DD3FC)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = recap.topPayeeName,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = Utils.formatCurrency(recap.topPayeeTotalPaid, currency),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Across ${recap.topPayeeCount} payments in ${recap.periodOption.label}",
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }

            if (recap.topPayees.size > 1) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Frequent Spots",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.height(8.dp))
                recap.topPayees.forEachIndexed { idx, p ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${idx + 1}. ${p.payee} (${p.count}x)",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = Utils.formatCurrency(p.totalPaid, currency),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF7DD3FC)
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// Slide 5: Split & Credit/Owe Squad
// =========================================================================
@Composable
private fun SplitAndSquadSlide(recap: MoneyRecapData, currency: CurrencyItem) {
    SlideContainer(
        eyebrow = "SPLIT & CREDIT / OWE SQUAD",
        accentColor = Color(0xFF818CF8),
        headline = if (recap.squadInteractionCount > 0) "Shared bills, zero awkwardness." else "Solo Tracker Mode"
    ) {
        if (recap.squadInteractionCount == 0) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF6366F1).copy(alpha = 0.14f)),
                border = BorderStroke(1.dp, Color(0xFF818CF8).copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(22.dp)) {
                    Text(
                        text = "Solo Tracker Mode — 0 splits this period",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Try splitting dinner bills or logging Credit & Owe obligations with friends from the Home + button to unlock squad insights.",
                        fontSize = 13.5.sp,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }
        } else {
            RecapMetricCard(
                title = "Group Bills Split (${recap.splitBillCount})",
                value = Utils.formatCurrency(recap.totalSplitVolume, currency),
                valueColor = Color(0xFFA5B4FC),
                accentBg = Color(0xFF6366F1).copy(alpha = 0.16f)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HighlightPill(
                    label = "Total Lent",
                    value = Utils.formatCurrency(recap.totalLent, currency),
                    tint = Color(0xFFA855F7),
                    modifier = Modifier.weight(1f)
                )
                HighlightPill(
                    label = "Total Borrowed",
                    value = Utils.formatCurrency(recap.totalBorrowed, currency),
                    tint = Color(0xFFEC4899),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            RecapMetricCard(
                title = "Total Settled Cleanly",
                value = Utils.formatCurrency(recap.totalSettledAmount, currency),
                valueColor = Color(0xFF34D399),
                accentBg = Color(0xFF10B981).copy(alpha = 0.14f)
            )
        }
    }
}

// =========================================================================
// Slide 6: Money Persona & Shareable Recap Card
// =========================================================================
@Composable
private fun PersonaAndShareSlide(
    recap: MoneyRecapData,
    currency: CurrencyItem,
    hideExactAmounts: Boolean,
    onTogglePrivacy: (Boolean) -> Unit,
    onShareCard: () -> Unit
) {
    val accent = Color(recap.persona.accentColorHex)
    val maskText: (Double) -> String = { amount ->
        if (hideExactAmounts) "${currency.symbol} ••••" else Utils.formatCurrency(amount, currency)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center
    ) {
        // Shareable Persona Card Preview
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF112924)),
            border = BorderStroke(1.5.dp, accent.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "YOUR MONEY PERSONA",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF6EE7B7),
                        letterSpacing = 1.sp
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(accent.copy(alpha = 0.2f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = recap.persona.badgeTag,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = recap.persona.title,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = recap.persona.subtitle,
                    fontSize = 13.5.sp,
                    color = Color.White.copy(alpha = 0.82f)
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HighlightPill(
                        label = "Income",
                        value = maskText(recap.totalIncome),
                        tint = Color(0xFF34D399),
                        modifier = Modifier.weight(1f)
                    )
                    HighlightPill(
                        label = "Spent",
                        value = maskText(recap.totalExpense),
                        tint = Color(0xFFFB7185),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HighlightPill(
                        label = "Savings Rate",
                        value = if (recap.totalIncome > 0) "${recap.savingsRatePercent.toInt()}%" else "N/A",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.weight(1f)
                    )
                    HighlightPill(
                        label = "Top Category",
                        value = recap.topCategoryName,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Privacy Mode Switch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Hide Exact Amounts (Privacy Mode)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(
                    text = "Mask currency figures with •••• when sharing",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.65f)
                )
            }
            Switch(
                checked = hideExactAmounts,
                onCheckedChange = onTogglePrivacy,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Color(0xFF10B981)
                )
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Share Recap Card PNG Button
        Button(
            onClick = onShareCard,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Share,
                contentDescription = "Share Recap Card",
                tint = Color(0xFF042119),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Share Recap Card",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = Color(0xFF042119)
            )
        }
    }
}

@Composable
private fun SlideContainer(
    eyebrow: String,
    accentColor: Color,
    headline: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = eyebrow,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = accentColor,
            letterSpacing = 1.2.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = headline,
            fontSize = 28.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            lineHeight = 34.sp
        )
        Spacer(modifier = Modifier.height(22.dp))
        content()
    }
}

@Composable
private fun RecapMetricCard(
    title: String,
    value: String,
    valueColor: Color,
    accentBg: Color,
    subtitle: String? = null
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = accentBg),
        border = BorderStroke(1.dp, valueColor.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.72f)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = valueColor
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    color = Color.White.copy(alpha = 0.78f)
                )
            }
        }
    }
}

@Composable
private fun HighlightPill(
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, tint.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.7f),
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = tint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
