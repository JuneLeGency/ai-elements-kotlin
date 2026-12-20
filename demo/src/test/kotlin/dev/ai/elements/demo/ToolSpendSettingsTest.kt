package dev.ai.elements.demo

import dev.ai.elements.demo.data.TaskSpendSettings
import dev.ai.elements.harness.runtime.DiscrepancyReason
import dev.ai.elements.harness.runtime.UsageKind
import dev.ai.elements.harness.runtime.UsageRecord
import dev.ai.elements.harness.runtime.VendorCharge
import dev.ai.elements.harness.runtime.reconcileUsage
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSpendSettingsTest {
    @Test fun legacyJsonWithoutToolFieldsDecodesWithToolBudgetDisabled() {
        val legacy = Json.decodeFromString<TaskSpendSettings>(
            """{"owner":"o1","input":"1.0","output":"2.0","request":"0.1","task":"0.5","account":"1.0"}""",
        )
        assertFalse(legacy.hasToolBudget)
        assertNull(legacy.toolLimits())
        assertTrue(legacy.toolPrices().isEmpty())
    }

    @Test fun validatesOptionalToolFeeFieldsAndMapsSearchAndFetchPrices() {
        val valid = TaskSpendSettings(
            owner = "o1", input = "1.0", output = "2.0", request = "0.1", task = "0.5", account = "1.0",
            toolPerCall = "0.01", toolTask = "0.05", toolAccount = "0.20",
        )
        assertTrue(valid.hasToolBudget)
        val limits = valid.toolLimits()!!
        assertEquals(0, BigDecimal("0.05").compareTo(limits.taskUsd))
        assertEquals(0, BigDecimal("0.20").compareTo(limits.accountUsd))
        assertEquals(setOf("web_search", "web_fetch"), valid.toolPrices().keys)
        assertEquals(0, BigDecimal("0.01").compareTo(valid.toolPrices().getValue("web_search").perCallUsd))

        val partial = valid.copy(toolAccount = "")
        assertTrue(runCatching { partial.toolLimits() }.isFailure)

        val inverted = valid.copy(toolTask = "0.50", toolAccount = "0.20")
        assertTrue(runCatching { inverted.toolLimits() }.isFailure)
    }

    @Test fun crossLedgerReconciliationCombinesModelAndToolUsage() {
        val report = reconcileUsage(
            localRecords = listOf(
                UsageRecord("m1", UsageKind.MODEL, BigDecimal("0.10"), confirmed = true),
                UsageRecord("t1", UsageKind.TOOL, BigDecimal("0.01"), confirmed = true),
            ),
            vendorCharges = listOf(
                VendorCharge("inv-m1", "m1", UsageKind.MODEL, BigDecimal("0.10")),
                VendorCharge("inv-t1", "t1", UsageKind.TOOL, BigDecimal("0.02")),
            ),
        )
        assertEquals(2, report.matchedCount)
        assertEquals(0, BigDecimal("0.01").compareTo(report.deltaUsd))
        assertEquals(DiscrepancyReason.OVERCHARGED, report.discrepancies.single().reason)
    }
}
