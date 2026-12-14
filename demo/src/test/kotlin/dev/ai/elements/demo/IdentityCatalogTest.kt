package dev.ai.elements.demo

import dev.ai.elements.demo.data.IdentityCatalog
import dev.ai.elements.demo.data.IdentityText
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class IdentityCatalogTest {
    private fun reopen(catalog: IdentityCatalog): IdentityCatalog = Json.decodeFromString(
        IdentityCatalog.serializer(), Json.encodeToString(IdentityCatalog.serializer(), catalog),
    )

    @Test fun onlyAppliedVersionsAreVisibleAndEachRoleHasSeparatePins() {
        val v1 = IdentityCatalog().edit(null, IdentityText("Tern", style = "one"))
        val id = v1.profiles.keys.single()
        val active = v1.select("a", id, true).select("b", id, true)
        val pin = active.current("a")!!.token
        assertNull(active.resolve("b", pin))
        val edited = reopen(active.edit(id, IdentityText("Tern", style = "two")))
        assertEquals("one", edited.current("a")!!.identity.style)
        val applied = reopen(edited.select("a", id, true))
        assertEquals("two", applied.current("a")!!.identity.style)
        assertEquals("one", applied.current("b")!!.identity.style)
        assertEquals("one", applied.resolve("a", pin)!!.identity.style)
        val rebound = applied.revoke("a").select("a", id, true)
        assertNull(rebound.resolve("a", pin))
        assertNull(rebound.resolve("a", applied.current("a")!!.token))
        assertEquals("one", rebound.current("b")!!.identity.style)
    }

    @Test fun deletingADifferentSelectionNeverChangesAnotherVersionOrRestoresAnOldDefault() {
        val first = IdentityCatalog().edit(null, IdentityText("First"))
        val a = first.profiles.keys.single()
        val both = first.select("tasks", a, true).edit(null, IdentityText("Second"))
        val b = both.profiles.keys.single { it != a }
        val second = both.select("tasks", b, true).select("chat", b, false)
        val without = reopen(second.delete(b))
        assertNull(without.current("chat"))
        assertNull(without.current("tasks"))
        assertNull(without.resolve("tasks", second.current("tasks")!!.token))
        assertEquals("First", without.resolve("tasks", both.current("tasks")!!.token)!!.identity.name)
        assertTrue(without.delete(a).bindings.isEmpty())
    }

    @Test fun legacyAndInvalidDataCannotCreateAnImplicitAssignment() {
        assertTrue(Json.decodeFromString(IdentityCatalog.serializer(), "{}").bindings.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { IdentityCatalog().edit(null, IdentityText("")) }
        assertThrows(IllegalArgumentException::class.java) { IdentityCatalog().select("a", "missing", true) }
    }
}
