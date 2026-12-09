package dev.ai.elements.demo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ai.elements.demo.R
import dev.ai.elements.genui.a2ui.A2uiAction
import dev.ai.elements.genui.a2ui.A2uiCatalog
import dev.ai.elements.genui.a2ui.A2uiComponent
import dev.ai.elements.genui.a2ui.A2uiPresentationCatalog
import dev.ai.elements.genui.a2ui.A2uiState
import dev.ai.elements.genui.a2ui.A2uiSurfaceView
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private const val AppointmentSurface = "appointment-demo"
private val AppointmentExtensions = listOf(A2uiPresentationCatalog)
private val AppointmentCatalog = A2uiCatalog.Basic.extend(
    id = "https://junelegency.github.io/ai-elements-kotlin/catalogs/appointment-demo-v1",
    components = mapOf("ListDetail" to A2uiComponent { scope, modifier ->
        BoxWithConstraints(modifier.fillMaxWidth()) {
            if (maxWidth >= 640.dp) {
                Row(Modifier.testTag("appointment-panes-wide"), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    scope.Render(scope.child("list"), Modifier.weight(1f))
                    scope.Render(scope.child("detail"), Modifier.weight(1f))
                }
            } else {
                Column(Modifier.testTag("appointment-panes-stacked"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    scope.Render(scope.child("list"))
                    scope.Render(scope.child("detail"))
                }
            }
        }
    }),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppointmentDemo(onBack: () -> Unit) {
    val flow = remember { AppointmentFlow() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.gallery_appointment_demo)) },
            navigationIcon = { BackArrow(onBack) },
        )
    }) { padding ->
        flow.state.surface(AppointmentSurface)?.let {
            A2uiSurfaceView(
                it,
                Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                catalog = AppointmentCatalog,
                catalogs = AppointmentExtensions,
                onAction = flow::onAction,
            )
        }
    }
}

private data class AppointmentOption(val id: String, val name: String, val location: String, val slots: List<String>)
private val appointmentOptions = listOf(
    AppointmentOption("central", "Central studio", "Downtown · 10 min from the station", listOf("Tue 10:00", "Tue 15:30")),
    AppointmentOption("riverside", "Riverside studio", "Riverside · 5 min from the station", listOf("Wed 09:30", "Wed 14:00")),
    AppointmentOption("online", "Online consultation", "Video call · no travel", listOf("Tue 17:00", "Wed 11:00")),
)

private class AppointmentFlow {
    val state = A2uiState(AppointmentCatalog, AppointmentExtensions)
    private var filter = "all"
    private var option: AppointmentOption? = null
    private var slot: String? = null
    private var step = Step.Browse

    private enum class Step { Browse, Review, Receipt }

    init {
        state.process(envelope("createSurface") {
            put("catalogId", AppointmentCatalog.id)
        })
        render()
    }

    fun onAction(action: A2uiAction) {
        if (action.surfaceId != AppointmentSurface) return
        val value = (action.context["value"] as? JsonPrimitive)?.contentOrNull
        when (action.name) {
            "filter" -> if (step == Step.Browse && value in setOf("all", "online", "onsite")) {
                filter = value ?: return
                if (option !in visibleOptions()) {
                    option = null
                    slot = null
                }
            }
            "select" -> if (step == Step.Browse) {
                option = visibleOptions().firstOrNull { it.id == value } ?: return
                slot = null
            }
            "slot" -> if (step == Step.Browse && value in option?.slots.orEmpty()) slot = value
            "review" -> if (step == Step.Browse && slot != null) step = Step.Review
            "edit" -> if (step == Step.Review) step = Step.Browse
            "confirm" -> if (step == Step.Review && action.sourceComponentId == "confirm") step = Step.Receipt
            "restart" -> if (step == Step.Receipt) {
                option = null
                slot = null
                filter = "all"
                step = Step.Browse
            }
            else -> return
        }
        render()
    }

    private fun visibleOptions() = when (filter) {
        "online" -> appointmentOptions.filter { it.id == "online" }
        "onsite" -> appointmentOptions.filter { it.id != "online" }
        else -> appointmentOptions
    }

    private fun render() {
        val components = AppointmentComponents()
        when (step) {
            Step.Browse -> components.browse(visibleOptions(), option, slot, filter)
            Step.Review, Step.Receipt -> components.summary(checkNotNull(option), checkNotNull(slot), step == Step.Receipt)
        }
        state.process(envelope("updateComponents") { put("components", JsonArray(components.nodes)) })
    }
}

private class AppointmentComponents {
    val nodes = mutableListOf<JsonObject>()

    fun browse(options: List<AppointmentOption>, selected: AppointmentOption?, slot: String?, filter: String) {
        node("root", "ListDetail") { put("list", "results"); put("detail", "detail") }
        card("results", listOf("results_title", "filters", "comparison") + options.map { "option_${it.id}" })
        text("results_title", "Find an appointment", "h3")
        val filters = linkedMapOf("all" to "All", "onsite" to "In person", "online" to "Online")
        column("filters", filters.keys.map { "filter_$it" })
        filters.forEach { (id, label) -> button("filter_$id", label, "filter", id, primary = id == filter) }
        text("comparison", "Compare location and available times", "caption")
        options.forEach {
            val id = "option_${it.id}"
            card(id, listOf("${id}_title", "${id}_location", "${id}_times", "${id}_select"))
            text("${id}_title", it.name, "h4")
            text("${id}_location", "Location · ${it.location}")
            text("${id}_times", it.slots.joinToString(" · ", prefix = "Available · "), "caption")
            button("${id}_select", "View ${it.name}", "select", it.id, primary = it == selected)
        }
        if (selected == null) {
            val previews = options.map { "preview_${it.id}" }
            card("detail", listOf("detail_title", "detail_hint", "option_previews"))
            text("detail_title", "Appointment details", "h3")
            text("detail_hint", "Choose a result to see available times.")
            node("option_previews", "Carousel") {
                put("@catalogId", A2uiPresentationCatalog.id)
                put("children", JsonArray(previews.map(::JsonPrimitive)))
            }
            options.forEachIndexed { index, candidate ->
                text(previews[index], "${candidate.name} · ${candidate.location}")
            }
            return
        }
        val slotIds = selected.slots.indices.map { "slot_$it" }
        card("detail", listOf("detail_title", "detail_location", "times_title") + slotIds +
            if (slot != null) listOf("review") else emptyList())
        text("detail_title", selected.name, "h3")
        text("detail_location", selected.location)
        text("times_title", "Choose a time", "caption")
        selected.slots.forEachIndexed { index, time -> button("slot_$index", time, "slot", time, primary = time == slot) }
        if (slot != null) button("review", "Review appointment", "review", primary = true)
    }

    fun summary(option: AppointmentOption, slot: String, confirmed: Boolean) {
        val actions = if (confirmed) listOf("restart") else listOf("edit", "confirm")
        card("root", listOf("summary_title", "summary_option", "summary_time", "summary_notice") + actions)
        text("summary_title", if (confirmed) "Demo appointment confirmed" else "Review appointment", "h3")
        text("summary_option", option.name)
        text("summary_time", "$slot · ${option.location}")
        text("summary_notice", "Simulation · no real appointment is made.", "caption")
        if (confirmed) button("restart", "Start over", "restart", primary = true)
        else {
            button("edit", "Change selection", "edit")
            button("confirm", "Confirm demo appointment", "confirm", primary = true)
        }
    }

    private fun card(id: String, children: List<String>) {
        node(id, "Card") { put("child", "${id}_body") }
        column("${id}_body", children)
    }

    private fun column(id: String, children: List<String>) =
        node(id, "Column") { put("children", JsonArray(children.map(::JsonPrimitive))) }

    private fun text(id: String, value: String, variant: String = "body") =
        node(id, "Text") { put("text", when (variant) {
            "h3" -> "### $value"
            "h4" -> "#### $value"
            else -> value
        }); if (variant == "caption") put("variant", variant) }

    private fun button(id: String, label: String, event: String, value: String? = null, primary: Boolean = false) {
        text("${id}_label", label)
        node(id, "Button") {
            put("child", "${id}_label")
            if (primary) put("variant", "primary")
            putJsonObject("action") {
                putJsonObject("event") {
                    put("name", event)
                    if (value != null) putJsonObject("context") { put("value", value) }
                }
            }
        }
    }

    private fun node(id: String, type: String, content: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        nodes += buildJsonObject {
            put("id", id)
            put("component", type)
            content()
        }
    }
}

private fun envelope(type: String, content: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject {
    put("version", "1.0")
    putJsonObject(type) {
        put("surfaceId", AppointmentSurface)
        content()
    }
}
