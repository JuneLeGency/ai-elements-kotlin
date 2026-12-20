package dev.ai.elements.harness.runtime

import dev.ai.elements.core.agent.AgentTool
import dev.ai.elements.core.chat.AgentTaskStatus
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolBillingTest {
    @get:Rule val dir = TemporaryFolder()

    private fun task(id: String = "t1", runId: String = "r1") = AgentTask(
        id = id,
        conversationId = "c1",
        agent = "worker",
        goal = "test",
        status = AgentTaskStatus.RUNNING,
        runId = runId,
        createdAt = 1_000L,
    )

    private fun tool(name: String, block: suspend () -> String): AgentTool = object : AgentTool {
        override val name = name
        override val description = "Test tool"
        override val parameters = JsonObject(emptyMap())
        override suspend fun execute(arguments: JsonObject) = block()
    }

    @Test fun duplicateKeysNeverMultiplyVendorTotalsOrChangeTheLedger() = runBlocking<Unit> {
        val file = File(dir.root, "ambiguous")
        val ledger = FileToolSpend(file, "a")
        val limits = ToolSpendLimits(BigDecimal.TEN, BigDecimal.TEN)
        suspend fun invoke(run: String) {
            ledger.wrap(task(runId = run), tool("tool") { "ok" }, limits,
                mapOf("tool" to ToolPrice(BigDecimal.ONE)), { true }) { "same" }.execute(JsonObject(emptyMap()))
        }
        invoke("one")
        val charge = VendorCharge("ref", "same", UsageKind.TOOL, BigDecimal.ZERO)
        val original = file.readText()
        val conflict = ledger.reconcile(listOf(charge, charge.copy(ref = "other", billedUsd = BigDecimal.TEN)), 2)
        assertEquals(DiscrepancyReason.CONFLICT, conflict.discrepancies.single().reason)
        assertEquals(original, file.readText())
        invoke("two")
        val report = ledger.reconcile(listOf(charge.copy(billedUsd = BigDecimal.ONE)), 3)
        assertEquals(0, report.matchedCount)
        assertEquals(BigDecimal.ONE, report.billedTotalUsd)
        assertEquals(DiscrepancyReason.CONFLICT, report.discrepancies.single().reason)
        assertTrue(ledger.entries().all { it.status == ToolSpendStatus.SETTLED })
        file.writeText(original.replace(",\"estimate\":\"1\"", ""))
        assertTrue(runCatching { ledger.entries() }.isFailure)
    }

    @Test fun revokedDuringReservationDoesNotRunTool() = runBlocking<Unit> {
        val ledger = FileToolSpend(File(dir.root, "grant"), "a")
        val checks = AtomicInteger()
        val calls = AtomicInteger()
        val wrapper = ledger.wrap(task(), tool("tool") { calls.incrementAndGet(); "bad" },
            ToolSpendLimits(BigDecimal.ONE, BigDecimal.ONE), mapOf("tool" to ToolPrice(BigDecimal.ONE)),
            { checks.incrementAndGet() < 3 })
        assertTrue(runCatching { wrapper.execute(JsonObject(emptyMap())) }.isFailure)
        assertEquals(0, calls.get())
        assertEquals(ToolSpendStatus.UNCONFIRMED, ledger.entries().single().status)
    }

    @Test fun reservesSettlesHoldsFailuresBlocksReplaysAndStoresNoPayloads() = runBlocking<Unit> {
        val file = File(dir.root, "tools.json")
        val ledger = FileToolSpend(file, "acct-a")
        val limits = ToolSpendLimits(accountUsd = BigDecimal("0.05"), taskUsd = BigDecimal("0.03"))
        val prices = mapOf("paid_search" to ToolPrice(BigDecimal("0.015")))
        val calls = AtomicInteger()

        // 1. Happy path settles cleanly with zero payload persistence.
        val paid = ledger.wrap(
            task = task(),
            tool = tool("paid_search") { calls.incrementAndGet(); "secret-result-payload" },
            limits = limits,
            prices = prices,
            stillAuthorized = { true },
            now = { 1_000L },
            callIdFor = { (it["id"] as? JsonPrimitive)?.content },
        )
        assertEquals("secret-result-payload", paid.execute(buildJsonObject { put("id", "call-1"); put("q", "secret-query") }))
        assertFalse("secret-query" in file.readText())
        assertFalse("secret-result-payload" in file.readText())
        val first = ledger.entries("t1").single()
        assertEquals(ToolSpendStatus.SETTLED, first.status)
        assertEquals(0, BigDecimal("0.015").compareTo(first.effectiveUsd))
        assertEquals(0, BigDecimal.ZERO.compareTo(first.reservedUsd))

        // 2. Replaying the same (task, run, callId) fails closed without running tool.
        val replay = runCatching {
            paid.execute(buildJsonObject { put("id", "call-1") })
        }
        assertTrue(replay.exceptionOrNull() is RunLimit)
        assertTrue("Duplicate" in replay.exceptionOrNull()?.message.orEmpty())
        assertEquals(1, calls.get())

        // 3. Failure keeps reservation as UNCONFIRMED.
        val failing = ledger.wrap(
            task = task(),
            tool = tool("paid_search") { throw IOException("timeout after send") },
            limits = limits,
            prices = prices,
            stillAuthorized = { true },
            now = { 1_100L },
            callIdFor = { (it["id"] as? JsonPrimitive)?.content },
        )
        assertTrue(runCatching {
            failing.execute(buildJsonObject { put("id", "call-2") })
        }.exceptionOrNull() is IOException)
        val second = ledger.entries("t1").last()
        assertEquals(ToolSpendStatus.UNCONFIRMED, second.status)
        assertEquals(0, BigDecimal("0.015").compareTo(second.reservedUsd))

        // 4. Task limit (0.03) blocks a third call even though account still has 0.02.
        val blocked = runCatching {
            paid.execute(buildJsonObject { put("id", "call-3") })
        }
        assertTrue(blocked.exceptionOrNull() is RunLimit)
        assertTrue("limit reached" in blocked.exceptionOrNull()?.message.orEmpty())
        assertEquals(1, calls.get())

        // 5. Missing price and revoked grant fail closed before invoking tool.
        val unpriced = ledger.wrap(task("t2", "r2"), tool("free_unknown") { calls.incrementAndGet(); "no" }, limits, prices, { true })
        assertTrue(runCatching { unpriced.execute(JsonObject(emptyMap())) }.isFailure)
        val revoked = ledger.wrap(task("t2", "r2"), tool("paid_search") { calls.incrementAndGet(); "no" }, limits, prices, { false })
        assertTrue(runCatching { revoked.execute(JsonObject(emptyMap())) }.isFailure)
        assertEquals(1, calls.get())

        // 6. Wrong account owner fails closed.
        assertTrue(runCatching { FileToolSpend(file, "acct-b").entries() }.isFailure)
    }

    @Test fun reconcilesVendorStatementsReleasesOverholdAndReportsDiscrepancies() = runBlocking<Unit> {
        val file = File(dir.root, "reconcile.json")
        val ledger = FileToolSpend(file, "acct-a")
        val limits = ToolSpendLimits(BigDecimal("1.00"), BigDecimal("1.00"))
        val prices = mapOf("ocr" to ToolPrice(BigDecimal("0.02")))

        val ok = ledger.wrap(task(), tool("ocr") { "ok" }, limits, prices, { true }, now = { 1_000L }) { "c-ok" }
        val fail = ledger.wrap(task(), tool("ocr") { throw IOException("uncertain") }, limits, prices, { true }, now = { 1_100L }) { "c-fail" }

        ok.execute(JsonObject(emptyMap()))
        assertTrue(runCatching { fail.execute(JsonObject(emptyMap())) }.exceptionOrNull() is IOException)

        // Vendor billed c-ok higher (0.025) and c-fail zero (0.00 -> undercharged / released), plus an unknown line.
        val report = ledger.reconcile(
            listOf(
                VendorCharge("inv-1", "c-ok", UsageKind.TOOL, BigDecimal("0.025")),
                VendorCharge("inv-2", "c-fail", UsageKind.TOOL, BigDecimal("0.00")),
                VendorCharge("inv-3", "c-ghost", UsageKind.TOOL, BigDecimal("0.005")),
            ),
            now = 2_000L,
        )
        assertEquals(2, report.matchedCount)
        assertEquals(0, BigDecimal("0.04").compareTo(report.estimatedTotalUsd))
        assertEquals(0, BigDecimal("0.030").compareTo(report.billedTotalUsd))
        assertEquals(0, BigDecimal("-0.010").compareTo(report.deltaUsd))
        assertEquals(
            setOf(DiscrepancyReason.OVERCHARGED, DiscrepancyReason.UNDERCHARGED, DiscrepancyReason.MISSING_LOCAL),
            report.discrepancies.map { it.reason }.toSet(),
        )
        assertEquals(0, BigDecimal("0.025").compareTo(ledger.totalUsd("t1")))
        assertTrue(ledger.entries("t1").all { it.status == ToolSpendStatus.RECONCILED && it.reservedUsd.signum() == 0 })

        // Re-importing identical statement is idempotent; conflicting amount returns CONFLICT without overwriting.
        val conflict = ledger.reconcile(
            listOf(VendorCharge("inv-1", "c-ok", UsageKind.TOOL, BigDecimal("0.099"))),
            now = 3_000L,
        )
        assertTrue(conflict.discrepancies.any { it.reason == DiscrepancyReason.CONFLICT })
        assertEquals(0, BigDecimal("0.025").compareTo(ledger.entries("t1").first().billedUsd))

        // Combined cross-ledger reconciliation works cleanly for MODEL + TOOL records.
        val combined = reconcileUsage(
            localRecords = listOf(UsageRecord("m-1", UsageKind.MODEL, BigDecimal("0.10"), confirmed = true)) + ledger.usageRecords("t1"),
            vendorCharges = listOf(
                VendorCharge("inv-m1", "m-1", UsageKind.MODEL, BigDecimal("0.10")),
                VendorCharge("inv-1", "c-ok", UsageKind.TOOL, BigDecimal("0.025")),
            ),
        )
        assertEquals(2, combined.matchedCount)
        assertEquals(1, combined.discrepancies.size)
        assertEquals(DiscrepancyReason.MISSING_VENDOR, combined.discrepancies.single().reason)
    }

    @Test fun corruptToolLedgerFailsClosed() = runBlocking<Unit> {
        val file = File(dir.root, "corrupt.json").apply { writeText("{bad") }
        val ledger = FileToolSpend(file, "acct-a")
        assertTrue(runCatching { ledger.entries() }.isFailure)
        val wrapped = ledger.wrap(task(), tool("x") { "nope" }, ToolSpendLimits(BigDecimal.ONE, BigDecimal.ONE), mapOf("x" to ToolPrice(BigDecimal.ONE)), { true })
        assertTrue(runCatching { wrapped.execute(JsonObject(emptyMap())) }.isFailure)
    }
}
