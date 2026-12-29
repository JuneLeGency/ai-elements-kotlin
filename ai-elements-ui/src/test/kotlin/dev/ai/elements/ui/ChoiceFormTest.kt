package dev.ai.elements.ui

import dev.ai.elements.ui.chat.FormValues
import dev.ai.elements.ui.chat.SchemaField
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ChoiceFormTest {
    @Test fun matchingHeadingNeverReplacesRequiredFieldOrWireValue() {
        val schema = Json.parseToJsonElement("""
            {"type":"object","required":["slot"],"properties":{"slot":{
                "title":"时段","anyOf":[{"const":"am","title":"上午"},{"const":"pm","title":"下午"},{"type":"string"}]
            }}}
        """).jsonObject
        val form = FormValues(schema, "请选择时段")
        val field = form.fields.single()
        assertEquals("slot", field.name)
        assertEquals("时段", field.title)
        assertTrue(field.asList)
        assertNotNull(field.error(null))
        assertEquals(JsonPrimitive("pm"), field.toJson(SchemaField.Picked(setOf("pm"))))
        assertEquals(JsonPrimitive("晚间"), field.toJson(SchemaField.Picked(other = "晚间")))
    }

    @Test fun multipleChoicesKeepSchemaOrderAndBounds() {
        val field = SchemaField("days", "Days", null, SchemaField.Kind.CHOICES, true,
            options = listOf("A", "B", "C").map { SchemaField.Option(it, it, "detail") },
            minItems = 1, maxItems = 2)
        val value = SchemaField.Picked(setOf("C", "A"))
        assertTrue(field.asList)
        assertNull(field.error(value))
        assertEquals(Json.parseToJsonElement("""["A","C"]"""), field.toJson(value))
        assertNotNull(field.error(SchemaField.Picked(setOf("A", "B", "C"))))
    }
}
