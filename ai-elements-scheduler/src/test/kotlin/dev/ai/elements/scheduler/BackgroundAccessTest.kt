package dev.ai.elements.scheduler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackgroundAccessTest {
    @Test
    fun brandOverridesParentAndUnknownBrandsUseManufacturer() {
        val brands = mapOf(
            Vendor.XIAOMI to listOf("Xiaomi", "REDMI", "poco", "BlackShark"),
            Vendor.HUAWEI to listOf("Huawei"),
            Vendor.HONOR to listOf("HONOR"),
            Vendor.OPPO to listOf("oppo", "realme", "OPLUS"),
            Vendor.ONEPLUS to listOf("OnePlus"),
            Vendor.VIVO to listOf("vivo", "iQOO"),
            Vendor.MEIZU to listOf("Meizu"),
            Vendor.SAMSUNG to listOf("Samsung"),
        )
        for ((vendor, names) in brands) {
            for (name in names) {
                assertEquals(vendor, vendorFor("unknown", " $name "))
                assertEquals(vendor, vendorFor(name, "unknown"))
            }
        }
        assertEquals(Vendor.HONOR, vendorFor("HUAWEI", "HONOR"))
        assertEquals(Vendor.ONEPLUS, vendorFor("OPPO", "OnePlus"))
        assertEquals(Vendor.GENERIC, vendorFor("Google", "Pixel"))
    }

    @Test
    fun inaccessiblePrivateActivitiesUseNextCandidateThenDetails() {
        val page = BackgroundSettings.AUTO_START
        val attempts = mutableListOf<String>()
        val candidates = listOf("locked", "available")
        assertEquals(page, launchWithFallback(page, candidates, "details") {
            attempts.add(it)
            if (it == "locked") throw SecurityException()
        })
        assertEquals(candidates, attempts)
        assertEquals(BackgroundSettings.APP_DETAILS, launchWithFallback(page, candidates, "details") {
            if (it != "details") throw SecurityException()
        })
        assertEquals(BackgroundSettings.APP_DETAILS, launchWithFallback(page, emptyList(), "details") {})
        assertNull(launchWithFallback(page, candidates, "details") { throw SecurityException() })
    }
}
