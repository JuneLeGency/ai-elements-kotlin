package dev.ai.elements.demo

import dev.ai.elements.demo.data.Detail
import dev.ai.elements.demo.data.ProfileRecord
import dev.ai.elements.demo.data.UserDetail
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class UserProfileStoreTest {
    @Test fun eachAudienceHasItsOwnVersionAndNoImplicitSharing() {
        val first = ProfileRecord().edit(mapOf(
            Detail.NAME to UserDetail("private"),
            Detail.HABITS to UserDetail("morning", chat = true),
            Detail.LANGUAGE to UserDetail("中文", tasks = true),
        ), 10)
        assertTrue(first.confirmed(false)!!.preferredName.isEmpty())
        assertEquals("morning", first.confirmed(false)!!.habits)
        assertEquals("中文", first.confirmed(true)!!.language)
        assertTrue(first.confirmed(true)!!.habits.isEmpty())
        assertFalse("private" in first.toString())
        val second = first.edit(first.fields + (Detail.HABITS to UserDetail("evening", chat = true)), 20)
        assertEquals(10L, second.fields.getValue(Detail.NAME).updatedAt)
        assertEquals(20L, second.fields.getValue(Detail.HABITS).updatedAt)
        assertNotEquals(first.chatRevision, second.chatRevision)
        assertEquals(first.taskRevision, second.taskRevision)
        assertEquals(second, second.edit(second.fields, 40))
        val revoked = second.edit(second.fields - Detail.LANGUAGE, 50)
        assertNull(revoked.taskRevision)
        assertNull(revoked.confirmed(true))
        val renewed = revoked.edit(second.fields, 60)
        assertNotEquals(first.taskRevision, renewed.taskRevision)
        val encoded = Json.encodeToString(ProfileRecord.serializer(), renewed)
        assertEquals(renewed, Json.decodeFromString(ProfileRecord.serializer(), encoded))
        assertThrows(IllegalArgumentException::class.java) { renewed.copy(taskRevision = null).validate() }
        assertEquals(ProfileRecord(), renewed.edit(emptyMap(), 70))
    }
}
