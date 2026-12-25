package dev.ai.elements.genui.a2ui

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies docs/catalogs/presentation/v1/catalog.json stays in sync with [A2uiPresentationCatalog]. */
class PresentationCatalogSchemaTest {
    private fun catalogFile(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(5) {
            val candidate = dir?.resolve("docs/catalogs/presentation/v1/catalog.json")
            if (candidate != null && candidate.isFile) return candidate
            dir = dir?.parentFile
        }
        error("Could not locate docs/catalogs/presentation/v1/catalog.json from ${System.getProperty("user.dir")}")
    }

    @Test fun schemaMatchesRegisteredComponentsAndRequiredFields() {
        val doc = Json.parseToJsonElement(catalogFile().readText()).jsonObject
        assertEquals(A2uiPresentationCatalog.id, doc.getValue("\$id").jsonPrimitive.content)
        assertEquals(A2uiPresentationCatalog.id, doc.getValue("catalogId").jsonPrimitive.content)
        assertEquals("1.0", doc.getValue("protocolVersion").jsonPrimitive.content)

        val schemaComponents = doc.getValue("components").jsonObject
        assertEquals(A2uiPresentationCatalog.components.keys, schemaComponents.keys)

        for ((name, raw) in schemaComponents) {
            val spec = raw.jsonObject
            assertEquals("object", spec.getValue("type").jsonPrimitive.content)
            val props = spec.getValue("properties").jsonObject
            assertEquals(name, props.getValue("component").jsonObject.getValue("const").jsonPrimitive.content)
            val required = spec.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet()
            assertTrue("$name must require 'component'", "component" in required)
            assertTrue("$name required fields must exist in properties", props.keys.containsAll(required))
        }

        // Verify TaskStep enum values match renderer TaskPhase labels (case-insensitive).
        val stepStatusValues = schemaComponents.getValue("TaskStep").jsonObject
            .getValue("properties").jsonObject
            .getValue("status").jsonObject
            .getValue("oneOf").jsonArray
            .first().jsonObject
            .getValue("enum").jsonArray
            .map { it.jsonPrimitive.content }
            .toSet()
        assertEquals(setOf("pending", "running", "waiting", "failed", "complete"), stepStatusValues)
    }

    @Test fun rendererPropertyReferencesStayDeclaredInCatalogSchema() {
        val doc = Json.parseToJsonElement(catalogFile().readText()).jsonObject
        val components = doc.getValue("components").jsonObject
        val declared = components.mapValues { (_, raw) ->
            raw.jsonObject.getValue("properties").jsonObject.keys
        }
        val expected = mapOf(
            "SourceList" to setOf("sources"),
            "AttachmentPreview" to setOf("url", "filename", "mediaType"),
            "TaskProgress" to setOf("title", "children"),
            "TaskStep" to setOf("label", "status", "detail", "action", "actionLabel"),
            "TrendChart" to setOf("title", "summary", "unit", "emptyText", "labels", "values"),
            "Table" to setOf("title", "columns", "rows", "emptyText"),
            "Carousel" to setOf("children"),
        )
        assertEquals(expected.keys, declared.keys)
        for ((name, used) in expected) {
            assertTrue("$name schema missing renderer properties: ${used - declared.getValue(name)}", declared.getValue(name).containsAll(used))
        }
    }

    @Test fun validatorAcceptsValidAndDataBoundComponentsAndRejectsSchemaViolations() {
        val valid = listOf(
            """{"component":"SourceList","sources":[{"url":"https://example.com","title":"Docs"}]}""",
            """{"component":"SourceList","sources":{"@path":"/sources"}}""",
            """{"component":"AttachmentPreview","url":"https://example.com/a.pdf","mediaType":"application/pdf"}""",
            """{"component":"TaskProgress","title":"Plan","children":["s1","s2"]}""",
            """{"component":"TaskStep","label":"Run","status":"waiting","action":{"event":{"name":"go"}}}""",
            """{"component":"TrendChart","values":[1,null,3.5],"labels":["a","b","c"]}""",
            """{"component":"Table","columns":["A","B"],"rows":[["x",1],[null,true]]}""",
            """{"component":"Carousel","children":{"componentId":"card","path":"/items"}}""",
        )
        valid.forEach { raw ->
            assertNull(raw, validatePresentationComponent(Json.parseToJsonElement(raw).jsonObject))
        }

        val invalid = listOf(
            """{"component":"SourceList","sources":[{"title":"No URL"}]}""",
            """{"component":"AttachmentPreview","url":"https://example.com/x.exe","mediaType":"application/octet-stream"}""",
            """{"component":"TaskProgress","title":"Missing children"}""",
            """{"component":"TaskStep","label":"Bad","status":"unknown"}""",
            """{"component":"TrendChart","values":["not-a-number"]}""",
            """{"component":"Table","columns":[],"rows":[]}""",
            """{"component":"Table","columns":["A"],"rows":[[{"nested":true}]]}""",
            """{"component":"Carousel"}""",
            """{"component":"UnknownCard"}""",
        )
        invalid.forEach { raw ->
            assertNotNull(raw, validatePresentationComponent(Json.parseToJsonElement(raw).jsonObject))
        }
    }

    @Test fun hierarchyValidatorMatchesSchemaAllowedParentsAndChildren() {
        val components = Json.parseToJsonElement(catalogFile().readText()).jsonObject.getValue("components").jsonObject
        val allowedChildren = components.getValue("TaskProgress").jsonObject
            .getValue("allowedChildren").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val allowedParents = components.getValue("TaskStep").jsonObject
            .getValue("allowedParents").jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertEquals(setOf("TaskStep"), allowedChildren)
        assertEquals(setOf("TaskProgress"), allowedParents)

        fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

        assertNull(
            validatePresentationHierarchy(
                mapOf(
                    "p" to obj("""{"id":"p","component":"TaskProgress","title":"Plan","children":["s1"]}"""),
                    "s1" to obj("""{"id":"s1","component":"TaskStep","label":"Step","status":"pending"}"""),
                ),
            ),
        )
        assertNull(
            validatePresentationHierarchy(
                mapOf(
                    "p" to obj("""{"id":"p","component":"TaskProgress","title":"Plan","children":{"componentId":"tpl","path":"/steps"}}"""),
                    "tpl" to obj("""{"id":"tpl","component":"TaskStep","label":"Step","status":"running"}"""),
                ),
            ),
        )
        assertNull(
            validatePresentationHierarchy(
                mapOf("s1" to obj("""{"id":"s1","component":"TaskStep","label":"Streaming","status":"pending"}""")),
            ),
        )
        assertNotNull(
            validatePresentationHierarchy(
                mapOf(
                    "p" to obj("""{"id":"p","component":"TaskProgress","title":"Plan","children":["t1"]}"""),
                    "t1" to obj("""{"id":"t1","component":"Text","text":"Not a step"}"""),
                ),
            ),
        )
        assertNotNull(
            validatePresentationHierarchy(
                mapOf(
                    "c" to obj("""{"id":"c","component":"Column","children":["s1"]}"""),
                    "s1" to obj("""{"id":"s1","component":"TaskStep","label":"Orphan","status":"waiting"}"""),
                ),
            ),
        )
    }
}
