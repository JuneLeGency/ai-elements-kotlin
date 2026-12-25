package dev.ai.elements.genui

import dev.ai.elements.genui.a2ui.A2uiCatalog
import dev.ai.elements.genui.a2ui.A2uiParseError
import dev.ai.elements.genui.a2ui.A2uiState
import dev.ai.elements.genui.a2ui.ExpressionParser
import dev.ai.elements.genui.a2ui.testDataModel
import dev.ai.elements.genui.a2ui.testScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.math.BigDecimal
import java.util.Locale

/**
 * The official A2UI conformance suites (the YAML files of `conformance/core`) run against this renderer, as
 * the suite README asks of every SDK. Cases are skipped only for behaviour this renderer does not
 * own, listed in [skipped] with the reason.
 */
class A2uiConformanceTest {
    private val dir = File("src/test/resources/a2ui/conformance/core")

    @Suppress("UNCHECKED_CAST")
    private fun cases(file: String): List<Map<String, Any?>> = Yaml(org.yaml.snakeyaml.LoaderOptions().apply { nestingDepthLimit = 1000 }).load<List<Map<String, Any?>>>(File(dir, file).readText())

    /** Behaviour outside a renderer core, or modelled differently here. */
    private val skipped = mapOf(
        "expect_notified" to "per-path observer notification: reactivity here is Compose snapshot state",
    )

    @Test
    fun expressions() {
        var ran = 0
        cases("expressions.yaml").filter { it["action"] == "parse_expression_template" }.forEach { case ->
            val name = case["name"]
            val input = case["input"] as String
            val error = case["expect_error"] as? Map<*, *>
            if (error != null) {
                val thrown = runCatching { ExpressionParser.parse(input) }.exceptionOrNull()
                assertTrue("$name: expected ${error["message"]}, got $thrown", thrown is A2uiParseError && thrown.message!!.contains(error["message"] as String, ignoreCase = true))
            } else {
                assertJson("$name", json(case["expect"]), JsonArray(ExpressionParser.parse(input)))
            }
            ran++
        }
        assertEquals(39, ran)
    }

    @Test
    fun expressionValidationCases() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            var ran = 0
            cases("expressions.yaml").filter { it["action"] == "validate" }.forEach { case ->
                val name = case["name"]
                val state = A2uiState()
                @Suppress("UNCHECKED_CAST")
                val steps = case["steps"] as List<Map<String, Any?>>
                steps.forEachIndexed { idx, step ->
                    @Suppress("UNCHECKED_CAST")
                    val payload = step["payload"] as List<*>
                    val replies = payload.flatMap { state.process(json(it)) }
                    assertTrue("$name step $idx unexpected errors: $replies", replies.none { "error" in it })
                    val error = step["expectError"] as? Map<*, *>
                    val target = state.surface("main") ?: error("$name step $idx missing surface main")
                    if (error != null) {
                        val template = (target.component("root")?.get("text") as? JsonObject)
                            ?.let { it["args"] as? JsonObject }
                            ?.let { (it["value"] as? JsonPrimitive)?.content }
                            ?: error("$name step $idx missing formatString value")
                        val thrown = runCatching { ExpressionParser.parse(template) }.exceptionOrNull()
                        assertTrue(
                            "$name step $idx expected ${error["message"]}, got $thrown",
                            thrown is A2uiParseError && thrown.message!!.contains(error["message"] as String, ignoreCase = true),
                        )
                        // Runtime rendering fails safely by showing the raw template instead of crashing.
                        assertEquals("$name step $idx runtime fallback", template, testScope(target).string("text"))
                    } else {
                        val actual = testScope(target).string("text")
                        @Suppress("UNCHECKED_CAST")
                        val expected = (((case["expect"] as Map<String, Any?>)["surfaces"] as Map<String, Any?>)["main"] as Map<String, Any?>)
                            .let { (it["components"] as Map<String, Any?>)["root"] as Map<String, Any?> }["text"] as String
                        assertEquals("$name step $idx", expected, actual)
                    }
                }
                ran++
            }
            assertEquals(6, ran)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun dataModel() {
        var ran = 0
        cases("data_model.yaml").forEach { case ->
            val name = case["name"]
            val model = testDataModel(json(case["initial"]) as? JsonObject ?: JsonObject(emptyMap()))
            @Suppress("UNCHECKED_CAST")
            val watch = (case["watch"] as? List<String>).orEmpty()
            @Suppress("UNCHECKED_CAST")
            (case["steps"] as List<Map<String, Any?>>).forEach { step ->
                val path = step["path"] as? String ?: "/"
                val outcome = runCatching {
                    when (step["op"]) {
                        "get" -> {
                            val value = model.get(path)
                            if (step["expect_absent"] == true) assertTrue("$name: $path should be absent, was $value", value == null || value == JsonNull)
                            if (step.containsKey("expect")) assertJson("$name get $path", json(step["expect"]), value ?: JsonNull)
                            when (step["expect_type"]) {
                                "list" -> assertTrue("$name: $path is not a list", value is JsonArray)
                                "object" -> assertTrue("$name: $path is not an object", value is JsonObject)
                            }
                        }
                        "set" -> model.set(path, json(step["value"]))
                        "delete" -> model.delete(path)
                        "dispose" -> Unit
                    }
                }
                if (step.containsKey("expect_error")) assertTrue("$name: ${step["op"]} $path should fail", outcome.isFailure)
                else outcome.getOrThrow()
                @Suppress("UNCHECKED_CAST")
                (step["expect_values"] as? Map<String, Any?>)?.forEach { (p, v) -> assertJson("$name value $p", json(v), model.get(p) ?: JsonNull) }
            }
            if (watch.isNotEmpty()) Unit // notifications: see [skipped]
            ran++
        }
        assertEquals(41, ran)
    }

    @Test
    fun messageProcessor() {
        var ran = 0
        var ranStrict = 0
        (cases("message_processor_v1_0.yaml") + cases("message_processor.yaml"))
            .filter { it["action"] in setOf("process_messages", "validate") }
            .forEach { case ->
                val name = case["name"]
                val strict = case["strictMode"] == true
                if (strict) ranStrict++
                // The case's catalogs: ids and protocol versions (their components do not matter here).
                @Suppress("UNCHECKED_CAST")
                val catalogs = (case["catalogs"] as? List<Map<String, Any?>>).orEmpty().map {
                    A2uiCatalog(it["catalogId"] as String, emptyMap(), emptyMap(), "v" + (it["protocolVersion"] as String).removePrefix("v"))
                }
                val state = A2uiState(catalogs = catalogs)
                // A case is one batch with its expectations, or `steps` of them.
                @Suppress("UNCHECKED_CAST")
                val steps = (case["steps"] as? List<Map<String, Any?>>) ?: listOf(case)
                steps.forEachIndexed { n, step ->
                    @Suppress("UNCHECKED_CAST")
                    val replies = when (val messages = step["messages"]) {
                        is List<*> -> messages.flatMap { state.process(json(it)) }
                        else -> state.process(json(messages)) // a list wrapper object
                    }
                    val where = "$name step $n"
                    if (step.containsKey("expectError")) {
                        assertTrue("$where: expected an error, got none", replies.any { "error" in it })
                        return@forEachIndexed
                    }
                    assertTrue("$where: unexpected errors $replies", replies.none { "error" in it })
                    @Suppress("UNCHECKED_CAST")
                    ((step["expect"] as? Map<String, Any?>)?.get("surfaces") as? Map<String, Map<String, Any?>>)?.forEach { (id, expect) ->
                        val surface = state.surface(id)
                        assertEquals("$where: surface $id exists", expect["exists"] ?: true, surface != null)
                        if (surface == null) return@forEach
                        expect["sendDataModel"]?.let { assertEquals("$where sendDataModel", it, surface.sendDataModel) }
                        expect["dataModel"]?.let { assertJson("$where dataModel", json(it), surface.dataModel) }
                        @Suppress("UNCHECKED_CAST")
                        (expect["components"] as? List<Map<String, Any?>>)?.forEach { c ->
                            val actual = surface.component(c["id"] as String) ?: error("$where: missing component ${c["id"]}")
                            c.forEach { (k, v) -> assertJson("$where component ${c["id"]}.$k", json(v), actual[k] ?: JsonNull) }
                        }
                    }
                }
                ran++
            }
        assertTrue("ran $ran", ran >= 18)
        assertTrue("expected strict-mode cases to run", ranStrict >= 3)
        println("message processor: $ran cases run ($ranStrict strict-mode)")
    }

    // --- YAML → JSON, and number-tolerant comparison ------------------------------------------------

    private fun json(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to json(v) })
        is List<*> -> JsonArray(value.map(::json))
        else -> JsonPrimitive(value.toString())
    }

    private fun assertJson(what: String, expected: JsonElement, actual: JsonElement) {
        assertTrue("$what: expected $expected but was $actual", same(expected, actual))
    }

    private fun same(a: JsonElement, b: JsonElement): Boolean = when {
        a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a != JsonNull && b != JsonNull ->
            runCatching { BigDecimal(a.content).compareTo(BigDecimal(b.content)) == 0 }.getOrDefault(a.content == b.content)
        a is JsonObject && b is JsonObject -> a.keys == b.keys && a.all { (k, v) -> same(v, b.getValue(k)) }
        a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { same(a[it], b[it]) }
        else -> a == b
    }
}
