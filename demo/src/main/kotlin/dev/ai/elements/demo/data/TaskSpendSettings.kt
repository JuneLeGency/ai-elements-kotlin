package dev.ai.elements.demo.data

import dev.ai.elements.harness.runtime.ModelPrice
import dev.ai.elements.harness.runtime.SpendLimits
import java.math.BigDecimal
import kotlinx.serialization.Serializable

/** Host-only rates. The endpoint, model and credential generation are pinned by owner. */
@Serializable
data class TaskSpendSettings(
    val owner: String,
    val input: String,
    val output: String,
    val request: String,
    val task: String,
    val account: String,
    val backup: String = "",
    val backupInput: String = "",
    val backupOutput: String = "",
    val revision: String = "",
) {
    fun limits() = SpendLimits(account.usd(), task.usd(), request.usd())

    fun rates(primary: String) = buildMap {
        put(primary, ModelPrice(input.usd(), output.usd()))
        if (backup.isNotEmpty()) {
            require(backup != primary)
            put(backup, ModelPrice(backupInput.usd(), backupOutput.usd()))
        }
    }

    private fun String.usd(): BigDecimal {
        require(matches(Regex("""[0-9]{1,12}(\.[0-9]{1,12})?""")))
        return toBigDecimal()
    }
}
