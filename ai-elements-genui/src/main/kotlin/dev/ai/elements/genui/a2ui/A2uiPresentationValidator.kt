package dev.ai.elements.genui.a2ui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

private val attachmentMediaTypes = setOf(
    "application/pdf",
    "image/png",
    "image/jpeg",
    "image/gif",
    "image/webp",
)

private val taskStepStatuses = setOf(
    "pending",
    "running",
    "waiting",
    "failed",
    "complete",
)

private fun JsonObject.isDataBinding(): Boolean {
    val path = this["@path"] ?: this["path"] ?: return false
    return path is JsonPrimitive && path.isString && path.content.isNotBlank()
}

private fun JsonObject.isChildList(): Boolean = when (val value = this["children"]) {
    is JsonArray -> value.all { it is JsonPrimitive && it.isString }
    is JsonObject -> {
        val componentId = value["componentId"]
        val path = value["path"] ?: value["@path"]
        componentId is JsonPrimitive && componentId.isString && componentId.content.isNotBlank() &&
            path is JsonPrimitive && path.isString && path.content.isNotBlank()
    }
    else -> false
}

private fun JsonObject.stringOrBinding(key: String): Boolean {
    val value = this[key] ?: return true
    return (value is JsonPrimitive && value.isString) || (value is JsonObject && value.isDataBinding())
}

private fun JsonObject.enumOrBinding(key: String, allowed: Set<String>): Boolean {
    val value = this[key] ?: return false
    return (value is JsonPrimitive && value.isString && value.content in allowed) ||
        (value is JsonObject && value.isDataBinding())
}

private fun JsonObject.requireKeys(type: String, keys: List<String>): String? {
    for (key in keys) {
        if (key !in this) return "$type is missing required property '$key'"
    }
    return null
}

/**
 * Validates one component object declared against [A2uiPresentationCatalog] without network
 * schema fetches or extra dependencies. Returns an actionable error message, or `null` when
 * the component satisfies `docs/catalogs/presentation/v1/catalog.json`.
 */
fun validatePresentationComponent(component: JsonObject): String? {
    val type = (component["component"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: return "A component is missing its string 'component' type"
    return when (type) {
        "SourceList" -> {
            component.requireKeys(type, listOf("sources"))?.let { return it }
            val sources = component["sources"]
            when {
                sources is JsonObject && sources.isDataBinding() -> null
                sources is JsonArray && sources.all { item ->
                    item is JsonObject &&
                        (item["url"] as? JsonPrimitive)?.isString == true &&
                        (item["title"] == null || (item["title"] as? JsonPrimitive)?.isString == true)
                } -> null
                else -> "SourceList.sources must be a DataBinding or an array of objects with string 'url'"
            }
        }
        "AttachmentPreview" -> {
            component.requireKeys(type, listOf("url", "mediaType"))?.let { return it }
            if (!component.stringOrBinding("url")) return "AttachmentPreview.url must be a string or DataBinding"
            if (!component.stringOrBinding("filename")) return "AttachmentPreview.filename must be a string or DataBinding"
            if (!component.enumOrBinding("mediaType", attachmentMediaTypes)) {
                return "AttachmentPreview.mediaType must be one of ${attachmentMediaTypes.sorted().joinToString()}"
            }
            null
        }
        "TaskProgress" -> {
            component.requireKeys(type, listOf("title", "children"))?.let { return it }
            if (!component.stringOrBinding("title")) return "TaskProgress.title must be a string or DataBinding"
            if (!component.isChildList()) return "TaskProgress.children must be a ChildList"
            null
        }
        "TaskStep" -> {
            component.requireKeys(type, listOf("label", "status"))?.let { return it }
            if (!component.stringOrBinding("label")) return "TaskStep.label must be a string or DataBinding"
            if (!component.stringOrBinding("detail")) return "TaskStep.detail must be a string or DataBinding"
            if (!component.stringOrBinding("actionLabel")) return "TaskStep.actionLabel must be a string or DataBinding"
            if (!component.enumOrBinding("status", taskStepStatuses)) {
                return "TaskStep.status must be one of ${taskStepStatuses.sorted().joinToString()}"
            }
            val action = component["action"]
            if (action != null && action !is JsonObject) return "TaskStep.action must be an object"
            null
        }
        "TrendChart" -> {
            component.requireKeys(type, listOf("values"))?.let { return it }
            for (opt in listOf("title", "summary", "unit", "emptyText")) {
                if (!component.stringOrBinding(opt)) return "TrendChart.$opt must be a string or DataBinding"
            }
            val labels = component["labels"]
            if (labels != null && !(labels is JsonObject && labels.isDataBinding()) &&
                !(labels is JsonArray && labels.all { it is JsonPrimitive && it.isString })
            ) return "TrendChart.labels must be a DataBinding or an array of strings"
            val values = component["values"]
            when {
                values is JsonObject && values.isDataBinding() -> null
                values is JsonArray && values.all {
                    it is JsonNull || (it is JsonPrimitive && !it.isString && it.doubleOrNull != null)
                } -> null
                else -> "TrendChart.values must be a DataBinding or an array of numbers/null"
            }
        }
        "Table" -> {
            component.requireKeys(type, listOf("columns", "rows"))?.let { return it }
            for (opt in listOf("title", "emptyText")) {
                if (!component.stringOrBinding(opt)) return "Table.$opt must be a string or DataBinding"
            }
            val columns = component["columns"]
            val columnsOk = (columns is JsonObject && columns.isDataBinding()) ||
                (columns is JsonArray && columns.isNotEmpty() && columns.all { it is JsonPrimitive && it.isString })
            if (!columnsOk) return "Table.columns must be a DataBinding or a non-empty array of strings"
            val rows = component["rows"]
            val rowsOk = (rows is JsonObject && rows.isDataBinding()) ||
                (rows is JsonArray && rows.all { row ->
                    row is JsonArray && row.all { cell ->
                        cell is JsonNull || (cell is JsonPrimitive && (cell.isString || cell.booleanOrNull != null || cell.doubleOrNull != null))
                    }
                })
            if (!rowsOk) return "Table.rows must be a DataBinding or an array of primitive cell arrays"
            null
        }
        "Carousel" -> {
            component.requireKeys(type, listOf("children"))?.let { return it }
            if (!component.isChildList()) return "Carousel.children must be a ChildList"
            null
        }
        else -> "Unsupported presentation component: $type"
    }
}

/**
 * Validates parent/child rules declared in `docs/catalogs/presentation/v1/catalog.json` across
 * a surface's component map: `TaskProgress` allows only `TaskStep` children, and `TaskStep` may
 * only appear under `TaskProgress`. Unreferenced components (e.g. during incremental streaming)
 * are allowed until attached to a parent.
 */
fun validatePresentationHierarchy(components: Map<String, JsonObject>): String? {
    for ((parentId, parent) in components) {
        val parentType = (parent["component"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
        for (childId in childIds(parent)) {
            val child = components[childId] ?: continue
            val childType = (child["component"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            if (parentType == "TaskProgress" && childType != "TaskStep") {
                return "TaskProgress '$parentId' only allows TaskStep children, got $childType '$childId'"
            }
            if (childType == "TaskStep" && parentType != "TaskProgress") {
                return "TaskStep '$childId' must be a child of TaskProgress, got $parentType '$parentId'"
            }
        }
    }
    return null
}
