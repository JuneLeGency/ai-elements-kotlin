package dev.ai.elements.demo

import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.harness.runtime.AgentTask
import dev.ai.elements.harness.runtime.DeliveryChannel
import dev.ai.elements.harness.runtime.DeliveryOutcome
import dev.ai.elements.harness.runtime.EffectJournal
import dev.ai.elements.harness.runtime.EffectStatus
import dev.ai.elements.harness.runtime.TaskOutbox
import dev.ai.elements.harness.runtime.deliverReconciled
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Driven only by tools/evaluate-effect-recovery.py in an isolated, debuggable APK. */
class EffectRecoveryTest {
    @Test fun recoverDelivery() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("effectPhase")
        assumeTrue(phase != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(app.packageName.matches(Regex("dev[.]ai[.]elements[.]demo[.]recovery[.]start[a-z0-9]{1,20}")))
        val session = requireNotNull(args.getString("session"))
        val port = requireNotNull(args.getString("port")).toInt()
        val scenario = requireNotNull(args.getString("scenario"))
        require(session.matches(Regex("[a-f0-9]{24}")) && port in 1024..65535)
        require(scenario in setOf("normal", "revoked", "late"))
        val dir = app.filesDir.resolve("effect-$session")
        val pid = dir.resolve("pid")
        if (phase == "send") check(dir.mkdir()) else check(pid.readText().toInt() != Process.myPid())
        pid.writeText(Process.myPid().toString())
        fun box() = TaskOutbox(dir.resolve("queue.json"))
        fun journal() = EffectJournal(dir.resolve("journal.json"))
        val task = AgentTask(session, "chat", "run", "worker", "private goal", 1L, AgentTaskStatus.COMPLETED)
        fun request(method: String, key: String): EffectStatus {
            val endpoint = URL("http://127.0.0.1:$port/$session/$key")
            val connection = endpoint.openConnection(Proxy.NO_PROXY) as HttpURLConnection
            return try {
                connection.connectTimeout = 5000
                connection.readTimeout = 30000
                connection.instanceFollowRedirects = false
                connection.requestMethod = method
                if (method == "POST") {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(0)
                    connection.outputStream.close()
                }
                check(connection.responseCode == 204)
                EffectStatus.APPLIED
            } finally {
                connection.disconnect()
            }
        }
        suspend fun flush(now: Long) = box().flushClassified(now, maxAttempts = 2, retryDelayMillis = 10) { item ->
            item.deliverReconciled(journal(), { scenario != "revoked" },
                { request("POST", it.key) }, { request("GET", it.key) })
        }
        when (phase) {
            "send" -> {
                box().enqueue(task, setOf(DeliveryChannel.CHAT))
                launch(Dispatchers.IO) {
                    withTimeout(20000) {
                        while (!dir.resolve("committed").exists()) delay(25)
                        Process.killProcess(Process.myPid())
                    }
                }
                box().flushClassified(100, maxAttempts = if (scenario == "late") 1 else 2, retryDelayMillis = 10) {
                    it.deliverReconciled(journal(), { true }, { request("POST", it.key) }, { error("early lookup") })
                }
                error("sender returned before interruption")
            }
            "resume" -> {
                val original = journal().pending().single()
                check(original.taskId == session && original.runId == task.runId)
                check(!dir.resolve("queue.json").readText().contains(task.goal))
                if (scenario == "late") {
                    check(flush(109).isEmpty())
                    val failed = box().failures().single()
                    check(failed.attempts == 1 && failed.reason == DeliveryOutcome.TRANSIENT_FAILURE)
                    check(!box().confirmLateDelivery(failed, journal()) { true })
                    val proof = journal().reconcile(original, { true }) { request("GET", it.key) }
                    check(proof.status == EffectStatus.APPLIED)
                    dir.resolve("proof").writeText("recorded")
                    Process.killProcess(Process.myPid())
                    error("process still alive")
                }
                check(flush(109).single().notBeforeMs == 110L)
                List(2) { async(Dispatchers.IO) { flush(110) } }.awaitAll().forEach { check(it.isEmpty()) }
            }
            "verify" -> if (scenario == "late") {
                check(dir.resolve("proof").exists())
                val failed = box().failures().single()
                check(!box().confirmLateDelivery(failed, journal()) { false })
                check(box().confirmLateDelivery(failed, journal()) { true })
                check(!box().confirmLateDelivery(failed, journal()) { true })
            }
            else -> error("unexpected phase")
        }
        box().enqueue(task, setOf(DeliveryChannel.CHAT))
        check(flush(500).isEmpty())
        if (scenario == "revoked") {
            check(box().failures().single().reason == DeliveryOutcome.AUTHORIZATION_REVOKED)
            check(journal().pending().single().taskId == session)
        } else {
            check(box().failures().isEmpty() && journal().pending().isEmpty())
        }
    }
}
