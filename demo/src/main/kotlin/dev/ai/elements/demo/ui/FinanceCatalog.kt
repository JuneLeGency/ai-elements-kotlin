package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.ai.elements.genui.a2ui.A2uiCatalog
import dev.ai.elements.genui.a2ui.A2uiComponent
import dev.ai.elements.genui.a2ui.A2uiPresentationCatalog
import dev.ai.elements.genui.a2ui.A2uiState
import dev.ai.elements.genui.a2ui.A2uiSurfaceView
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val FinanceSurface = "finance-preview"
private val FinanceExtensions = listOf(A2uiPresentationCatalog)

internal val FinanceCatalog = A2uiCatalog.Basic.extend(
    id = "https://junelegency.github.io/ai-elements-kotlin/catalogs/finance-v1",
    components = mapOf(
        "FinanceAssetGroup" to A2uiComponent { scope, modifier ->
            val amounts = scope.stringList("amounts")
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(scope.string("title").orEmpty(), style = MaterialTheme.typography.titleMedium)
                scope.stringList("names").forEachIndexed { index, name ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(name, Modifier.weight(1f))
                        Text(amounts.getOrNull(index).orEmpty())
                    }
                }
                HorizontalDivider()
                Text(scope.string("total").orEmpty(), style = MaterialTheme.typography.labelLarge)
            }
        },
        "FinanceHolding" to A2uiComponent { scope, modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(scope.string("title").orEmpty(), style = MaterialTheme.typography.titleMedium)
                Text(scope.string("amount").orEmpty(), style = MaterialTheme.typography.headlineSmall)
                Text(scope.string("detail").orEmpty(), style = MaterialTheme.typography.bodyMedium)
                scope.string("actionLabel")?.let { label ->
                    Button(onClick = { scope.dispatch() }, modifier = Modifier.testTag("finance-a2ui-action")) { Text(label) }
                }
            }
        },
    ),
)

@Composable
internal fun FinanceA2uiPreview() {
    val state = remember {
        A2uiState(FinanceCatalog, FinanceExtensions).apply {
            processText(
                """
                {"version":"1.0","createSurface":{"surfaceId":"finance-preview","catalogId":"${FinanceCatalog.id}"}}
                {"version":"1.0","updateComponents":{"surfaceId":"finance-preview","components":[
                  {"id":"root","component":"Card","child":"body"},
                  {"id":"body","component":"Column","children":["period","trend","compare","holding","cash","investments","maturity"]},
                  {"id":"period","component":"Row","children":["week","month"]},
                  {"id":"week","component":"Button","child":"week_label","action":{"event":{"name":"finance_week"}}},
                  {"id":"week_label","component":"Text","text":"近 7 日"},
                  {"id":"month","component":"Button","child":"month_label","action":{"event":{"name":"finance_month"}}},
                  {"id":"month_label","component":"Text","text":"近 30 日"},
                  {"id":"trend","component":"TrendChart","@catalogId":"${A2uiPresentationCatalog.id}","title":{"@path":"/trendLabel"},"values":{"@path":"/points"},"summary":"虚构走势 · 仅供演示"},
                  {"id":"cash","component":"FinanceAssetGroup","title":"现金与存款","names":["活期","定期"],"amounts":["¥22,000","¥60,000"],"total":"小计 ¥82,000"},
                  {"id":"investments","component":"FinanceAssetGroup","title":"投资资产","names":["基金","股票"],"amounts":["¥18,000","¥12,000"],"total":"小计 ¥30,000"},
                  {"id":"maturity","component":"Column","children":["maturity_title","mode","next","feedback"]},
                  {"id":"maturity_title","component":"Text","text":"到期处理 · 模拟"},
                  {"id":"mode","component":"ChoicePicker","label":"选择处理方式","variant":"mutuallyExclusive","displayStyle":"chips","value":{"path":"/mode"},"options":[{"label":"转入活期","value":"cash"},{"label":"续存本金","value":"renew"}]},
                  {"id":"next","component":"Button","child":"next_label","action":{"event":{"name":"finance_review","context":{"mode":{"path":"/mode"}}}}},
                  {"id":"next_label","component":"Text","text":"核对选择"},
                  {"id":"feedback","component":"Text","text":{"path":"/feedback"}},
                  {"id":"confirm","component":"Button","child":"confirm_label","action":{"event":{"name":"finance_confirm","context":{"mode":{"path":"/reviewedMode"}}}}},
                  {"id":"confirm_label","component":"Text","text":"确认模拟提交"},
                  {"id":"back","component":"Button","child":"back_label","action":{"event":{"name":"finance_back"}}},
                  {"id":"back_label","component":"Text","text":"返回修改"},
                  {"id":"compare","component":"Table","@catalogId":"${A2uiPresentationCatalog.id}","title":"存款方案","columns":["项目","活期","定期"],"rows":[["本金","¥22,000","¥60,000"],["到期","随用随取","未来 90 天"]]},
                  {"id":"holding","component":"FinanceHolding","title":"定期存款","amount":"¥60,000","detail":{"path":"/detail"},"actionLabel":"查看计入口径","action":{"event":{"name":"finance_details","context":{"kind":"deposit"}}}}
                ]}}
                {"version":"1.0","updateDataModel":{"surfaceId":"finance-preview","value":{"detail":"虚构数据 · 本金待到期","feedback":"","mode":[],"trendLabel":"基金 · 近 7 日模拟净值","points":[1.02,1.03,1.01,1.04,1.045,1.04,1.048]}}}
                """.trimIndent(),
            )
        }
    }
    state.surface(FinanceSurface)?.let { surface ->
        A2uiSurfaceView(surface, Modifier.padding(vertical = 4.dp), catalog = FinanceCatalog, catalogs = FinanceExtensions, onAction = { action ->
            when (action.name) {
                "finance_details" -> if (action.context["kind"] == JsonPrimitive("deposit")) {
                    state.setFinanceText("/detail", "到期后计入可用资金，测算只含本金。")
                }
                "finance_week", "finance_month" -> {
                    val month = action.name == "finance_month"
                    val label = if (month) "基金 · 近 30 日模拟净值" else "基金 · 近 7 日模拟净值"
                    val points = if (month) listOf(.99, 1.01, 1.0, 1.02, 1.04, 1.03, 1.048)
                    else listOf(1.02, 1.03, 1.01, 1.04, 1.045, 1.04, 1.048)
                    state.setFinanceText("/trendLabel", label)
                    state.setFinanceValue("/points", JsonArray(points.map(::JsonPrimitive)))
                }
                "finance_review" -> {
                    val mode = (action.context["mode"] as? JsonArray)?.singleOrNull()
                    val label = maturityModeLabel(mode)
                    if (label == null) {
                        state.setFinanceText("/feedback", "请先选择一种到期处理方式。")
                    } else {
                        state.setFinanceValue("/reviewedMode", mode)
                        state.setFinanceText("/feedback", "请核对：¥60,000 本金到期后$label。")
                        state.showMaturityStep("feedback", "back", "confirm")
                    }
                }
                "finance_back" -> {
                    state.setFinanceText("/feedback", "")
                    state.showMaturityStep("mode", "next", "feedback")
                }
                "finance_confirm" -> maturityModeLabel(action.context["mode"])?.let { label ->
                    state.setFinanceText("/feedback", "模拟提交成功：$label。")
                    state.showMaturityStep("feedback", "back")
                }
            }
        })
    }
}

private fun maturityModeLabel(mode: JsonElement?): String? = when (mode) {
    JsonPrimitive("cash") -> "转入活期"
    JsonPrimitive("renew") -> "续存本金"
    else -> null
}

private fun A2uiState.setFinanceText(path: String, text: String) = setFinanceValue(path, JsonPrimitive(text))

private fun A2uiState.setFinanceValue(path: String, value: JsonElement?) {
    process(buildJsonObject {
        put("version", "1.0")
        put("updateDataModel", buildJsonObject {
            put("surfaceId", FinanceSurface)
            put("path", path)
            put("value", value ?: JsonNull)
        })
    })
}

private fun A2uiState.showMaturityStep(vararg children: String) {
    val ids = JsonArray((listOf("maturity_title") + children).map(::JsonPrimitive))
    processText("""
        {"version":"1.0","updateComponents":{"surfaceId":"$FinanceSurface","components":[
          {"id":"maturity","component":"Column","children":$ids}
        ]}}
    """.trimIndent())
}
