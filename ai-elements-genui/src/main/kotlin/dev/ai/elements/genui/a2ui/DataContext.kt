package dev.ai.elements.genui.a2ui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Where a component evaluates its dynamic values (A2UI "evaluation scope"): absolute paths resolve
 * from the surface's data model; relative paths from [base], the item a list template is rendering
 * (at [index]). Resolves `Dynamic*` values: literals, `{"path": …}` bindings and `{"call": …}`
 * function calls, including `formatString` `${…}` interpolation.
 */
class DataContext internal constructor(
    val surface: A2uiSurface,
    private val functions: Map<String, A2uiFunction>,
    /** The collection item this scope renders, e.g. `/employees/1`; empty at the root. */
    val base: String = "",
    val index: Int? = null,
    internal val effects: A2uiEffects = A2uiEffects.None,
    /** True only while handling a user's action (A2UI user-activation rule, e.g. for `openUrl`). */
    val userActivated: Boolean = false,
) {
    /** A path made absolute in this scope. */
    fun absolute(path: String): String = when {
        path.startsWith("/") -> path
        base.isEmpty() -> "/$path"
        path.isEmpty() -> base
        else -> "$base/$path"
    }

    /** The scope of item [i] of the list at [path] (a template instance). */
    fun item(path: String, i: Int) = DataContext(surface, functions, "${absolute(path)}/$i", i, effects)

    /** This scope while handling a user action. */
    internal fun activated() = DataContext(surface, functions, base, index, effects, userActivated = true)

    /** A dynamic value resolved to plain JSON (null when unbound or not yet sent). */
    fun resolve(value: JsonElement?): JsonElement? {
        if (value is JsonObject) {
            value.bindingPath()?.let { return surface.read(absolute(it)) }
            if (value.functionName() != null) return call(value)
        }
        return if (value is JsonArray) JsonArray(value.map { resolve(it) ?: JsonNull }) else value
    }

    fun string(value: JsonElement?): String? = resolve(value)?.let(::stringify)

    fun boolean(value: JsonElement?): Boolean? = resolve(value)?.let(::truthy)

    fun number(value: JsonElement?): Double? = (resolve(value) as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

    fun stringList(value: JsonElement?): List<String> = when (val v = resolve(value)) {
        is JsonArray -> v.map(::stringify)
        null, JsonNull -> emptyList()
        else -> listOf(stringify(v))
    }

    /** Run a function call in this scope; `@index` is the system function of template items. */
    fun call(call: JsonObject): JsonElement? {
        val name = call.functionName() ?: return null
        val args = (call["args"] as? JsonObject).orEmpty()
        if (name == INDEX) {
            val offset = (args["offset"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: 0
            return index?.let { JsonPrimitive(it + offset) }
        }
        val function = functions[name] ?: throw A2uiExpressionError("Unknown function '$name'")
        if (function.agentOnly) throw A2uiExpressionError("Function '$name' can only be called by the agent")
        val resolved = if (name == "formatString") args else JsonObject(args.mapValues { (_, v) -> resolve(v) ?: JsonNull })
        return function.invoke(resolved, this)
    }

    /**
     * `formatString`: the template's parsed parts evaluated in this scope. A part that
     * cannot be evaluated renders empty; a template that does not parse shows as written.
     */
    fun interpolate(template: String): String {
        val parts = runCatching { ExpressionParser.parse(template) }.getOrElse { return template }
        return parts.joinToString("") { part ->
            if (part is JsonPrimitive && part.isString) part.content
            else runCatching { resolve(part) }.getOrNull()?.let(::stringify).orEmpty()
        }
    }

    internal companion object {
        const val INDEX = "@index"

        // A2UI v1.0 DataBinding uses @path. Older messages use path.
        fun JsonObject.bindingPath(): String? = if (size == 1) {
            ((this["@path"] ?: this["path"]) as? JsonPrimitive)?.takeIf { it.isString }?.content
        } else null

        /** A2UI type conversion: numbers/booleans as usual, null → "", objects/arrays → JSON. */
        fun stringify(value: JsonElement): String = when (value) {
            JsonNull -> ""
            is JsonPrimitive -> if (value.isString) value.content else value.content.let { c ->
                c.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 && !c.contains('e', true) }?.let { it.toLong().toString() } ?: c
            }
            else -> value.toString()
        }

        /** Booleans as themselves, a validation result by its `valid`, anything else by presence. */
        fun truthy(value: JsonElement): Boolean = when (value) {
            JsonNull -> false
            is JsonPrimitive -> value.booleanOrNull ?: value.content.isNotEmpty()
            is JsonObject -> (value["valid"] as? JsonPrimitive)?.booleanOrNull ?: true
            is JsonArray -> value.isNotEmpty()
        }
    }
}

/** An expression that cannot be evaluated (unknown function, disallowed URL…). */
class A2uiExpressionError(message: String) : RuntimeException(message)

// A2UI v1.0 FunctionCommon uses @call; earlier peers send call.
internal fun JsonObject.functionName(): String? = str("@call") ?: str("call")
