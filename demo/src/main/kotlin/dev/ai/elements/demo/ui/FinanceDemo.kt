package dev.ai.elements.demo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

private data class FinanceExample(val id: String, val title: String, val amount: Int?, val summary: String, val detail: String)

private val accounts = listOf(
    FinanceExample("cash", "零钱与活期", 28_640, "可用于日常支出", "活期 22,000 元，零钱 6,640 元。"),
    FinanceExample("term", "定期存款", 60_000, "未来 90 天内到期", "本金 60,000 元。现金流测算只计本金，提前支取的利息以银行规则为准。"),
    FinanceExample("deposit", "大额存单", 200_000, "未来 90 天内未到期", "本金 200,000 元，不计入本期可用资金。"),
    FinanceExample("fund", "基金", 52_400, "持仓市值", "模拟持仓成本 50,000 元，浮动差额 2,400 元。"),
    FinanceExample("stock", "股票", 32_800, "持仓市值", "模拟持仓成本 34,000 元，浮动差额 −1,200 元。"),
    FinanceExample("wealth", "银行理财", 80_000, "持仓市值", "示例为封闭期产品，当前持仓未计入可用资金。"),
    FinanceExample("housing", "住房公积金", 42_000, "专项账户余额", "取用条件由所在地和业务场景决定。本演示不把余额计入日常可用资金。"),
    FinanceExample("pension", "养老金", 38_000, "专项账户余额", "演示余额。未来领取金额取决于缴费、政策和领取条件。"),
    FinanceExample("insurance", "保险", null, "下一期保费 2,400 元", "预留 2,400 元保费，已计入待支付。不把保额计入资产。"),
    FinanceExample("debt", "信用卡与负债", 5_800, "本期待还", "本期信用卡账单已计入待支付。"),
    FinanceExample("home", "置业计划", null, "模拟首付目标", "在上方调整首付，查看现有资金与目标的差额。本演示不估算贷款获批金额。"),
    FinanceExample("budget", "预算与订阅", null, "预留生活费 18,000 元", "预留未来 90 天生活费用，已包含日常订阅预算。"),
)

private val accountSections = listOf(
    "现金与到期" to setOf("cash", "term", "deposit"),
    "投资持仓" to setOf("fund", "stock", "wealth"),
    "家庭保障与长期计划" to setOf("housing", "pension", "insurance", "debt", "home", "budget"),
)

// Illustrative account-level fields. Keep time horizon and valuation labels explicit.
private val detailFields = mapOf(
    "cash" to listOf("银行活期" to "¥22,000", "零钱账户" to "¥6,640", "可用合计" to "¥28,640"),
    "term" to listOf("存款本金" to "¥60,000", "到期窗口" to "未来 90 天", "纳入测算" to "仅本金"),
    "deposit" to listOf("存单本金" to "¥200,000", "到期窗口" to "90 天以后", "流动性" to "未纳入本期可用资金"),
    "fund" to listOf("持仓市值" to "¥52,400", "持仓成本" to "¥50,000", "浮动盈亏" to "+¥2,400（+4.8%）", "估值来源" to "演示净值"),
    "stock" to listOf("持仓市值" to "¥32,800", "持仓成本" to "¥34,000", "浮动盈亏" to "−¥1,200（−3.5%）", "行情来源" to "演示报价"),
    "wealth" to listOf("持仓市值" to "¥80,000", "产品状态" to "封闭期", "赎回资金" to "未纳入本期测算"),
    "housing" to listOf("账户余额" to "¥42,000", "资金属性" to "住房专项", "现金流口径" to "未纳入"),
    "pension" to listOf("账户余额" to "¥38,000", "资金属性" to "养老专项", "现金流口径" to "未纳入"),
    "insurance" to listOf("下期保费" to "¥2,400", "现金流方向" to "待支付", "保额处理" to "与资产余额分开"),
    "debt" to listOf("本期信用卡账单" to "¥5,800", "账单状态" to "待还", "测算处理" to "已计入待支付"),
    "budget" to listOf("测算窗口" to "90 天", "生活支出与订阅" to "¥18,000", "测算处理" to "已预留"),
)

private fun cny(amount: Int) = "¥" + NumberFormat.getIntegerInstance(Locale.SIMPLIFIED_CHINESE).format(amount)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FinanceDemo(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var reserve by rememberSaveable { mutableIntStateOf(30_000) }
    var includeMaturity by rememberSaveable { mutableStateOf(true) }
    val liquid = 28_640
    val maturity = if (includeMaturity) 60_000 else 0
    val committed = 18_000 + 5_800 + 2_400
    val available = liquid + maturity - committed
    val gap = (reserve - available).coerceAtLeast(0)

    Scaffold(topBar = {
        TopAppBar(title = { Text("AI 零钱管家") }, navigationIcon = { BackArrow(onBack) })
    }) { insets ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(280.dp),
            modifier = Modifier.fillMaxSize().padding(insets).testTag("finance-demo"),
            contentPadding = PaddingValues(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("未来 90 天 · 可用资金", style = MaterialTheme.typography.titleMedium)
                        Text(cny(available), style = MaterialTheme.typography.displaySmall)
                        Text("虚构数据 · 不连接账户 · 不执行交易", style = MaterialTheme.typography.labelMedium)
                        CashFlowBar(liquid, maturity, committed)
                        Text("零钱与活期 ${cny(liquid)}  ·  到期本金 ${cny(maturity)}  ·  待支付 ${cny(committed)}")
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("如果要留一笔首付", style = MaterialTheme.typography.titleLarge)
                        Text("目标 ${cny(reserve)}")
                        Slider(
                            value = reserve.toFloat(),
                            onValueChange = { reserve = (it / 1_000).roundToInt() * 1_000 },
                            valueRange = 10_000f..120_000f,
                            modifier = Modifier.testTag("finance-reserve"),
                        )
                        FilterChip(
                            selected = includeMaturity,
                            onClick = { includeMaturity = !includeMaturity },
                            label = { Text("计入未来 90 天到期本金") },
                            modifier = Modifier.testTag("finance-maturity"),
                        )
                        Text(
                            if (gap == 0) "当前测算可覆盖目标，预计剩余 ${cny(available - reserve)}。"
                            else "当前测算还差 ${cny(gap)}。可查看到期存款、账单和保费明细。",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            accountSections.forEach { (title, ids) ->
                item(key = title, span = { GridItemSpan(maxLineSpan) }) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
                }
                items(accounts.filter { it.id in ids }, key = { it.id }) { item ->
                    FinanceAccountCard(item, onClick = { selected = item.id })
                }
            }
            item(key = "a2ui-finance-preview", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.testTag("finance-a2ui-preview"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A2UI 动态卡片", style = MaterialTheme.typography.titleLarge)
                    FinanceA2uiPreview()
                }
            }
        }
    }
    accounts.firstOrNull { it.id == selected }?.let { item ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(item.title) },
            text = {
                val fields = if (item.id == "home") {
                    listOf(
                        "首付目标" to cny(reserve),
                        "测算可用资金" to cny(available),
                        "资金缺口" to cny(gap),
                    )
                } else detailFields.getValue(item.id)
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            fields.forEach { (label, value) ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    Text(value, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                }
                            }
                        }
                    }
                    Text(item.detail, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { Button(onClick = { selected = null }) { Text("完成") } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("返回") } },
        )
    }
}

@Composable
private fun FinanceAccountCard(item: FinanceExample, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val market = item.id == "stock" || item.id == "fund"
    val passbook = item.id == "term" || item.id == "deposit"
    val accent = when {
        item.id == "stock" || item.id == "debt" -> colors.error
        market || passbook -> colors.primary
        else -> colors.tertiary
    }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("finance-${item.id}"),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            item.amount?.let { Text(cny(it), style = MaterialTheme.typography.headlineSmall) }
            when {
                market -> {
                    val fund = item.id == "fund"
                    FinanceTrend(fund)
                    Text(
                        if (fund) "模拟净值 · +4.8%" else "模拟股价 · −3.5%",
                        color = accent,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                passbook -> {
                    Surface(
                        color = colors.secondaryContainer,
                        contentColor = colors.onSecondaryContainer,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("存款凭证", style = MaterialTheme.typography.labelMedium)
                            HorizontalDivider(color = colors.onSecondaryContainer.copy(alpha = 0.24f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("本金", style = MaterialTheme.typography.bodySmall)
                                Text(cny(requireNotNull(item.amount)), style = MaterialTheme.typography.labelMedium)
                            }
                            Text(item.summary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                else -> {
                    val marker = when (item.id) {
                        "cash" -> "可用"
                        "wealth" -> "封闭期"
                        "housing" -> "住房专项"
                        "pension" -> "养老专项"
                        "insurance" -> "保障"
                        "debt" -> "待还款"
                        "home" -> "首付目标"
                        else -> "90 天预算"
                    }
                    Surface(
                        color = accent.copy(alpha = 0.1f),
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(marker, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = accent, style = MaterialTheme.typography.labelMedium)
                    }
                    Text(item.summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

private val fundTrend = listOf(0.24f, 0.35f, 0.31f, 0.47f, 0.43f, 0.58f, 0.67f, 0.62f, 0.79f)
private val stockTrend = listOf(0.76f, 0.82f, 0.56f, 0.65f, 0.43f, 0.52f, 0.29f, 0.41f, 0.31f)

@Composable
private fun FinanceTrend(fund: Boolean) {
    val colors = MaterialTheme.colorScheme
    val accent = if (fund) colors.primary else colors.error
    val values = if (fund) fundTrend else stockTrend
    Canvas(
        Modifier.fillMaxWidth().height(54.dp).semantics {
            contentDescription = if (fund) "模拟基金净值走势，总体上行" else "模拟股票价格走势，总体下行"
        },
    ) {
        for (fraction in listOf(0.3f, 0.7f)) {
            val y = size.height * fraction
            drawLine(colors.outlineVariant, Offset(0f, y), Offset(size.width, y))
        }
        val line = Path()
        values.forEachIndexed { index, value ->
            val x = size.width * index / values.lastIndex
            val y = size.height * (1f - value)
            if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        drawPath(line, accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun CashFlowBar(liquid: Int, maturity: Int, committed: Int) {
    val scheme = MaterialTheme.colorScheme
    val total = (liquid + maturity).toFloat()
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val spend = size.width * committed / total
        drawRect(scheme.tertiary, size = Size(spend, size.height))
        drawRect(scheme.primary, topLeft = Offset(spend, 0f), size = Size(size.width - spend, size.height))
    }
}
