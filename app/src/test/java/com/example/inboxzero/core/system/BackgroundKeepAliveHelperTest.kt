package com.example.inboxzero.core.system

import com.example.inboxzero.ui.theme.EnStrings
import com.example.inboxzero.ui.theme.SvStrings
import com.example.inboxzero.ui.theme.ZhStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundKeepAliveHelperTest {

    @Test
    fun resolveVendor_identifiesMainstreamChineseAndGlobalOemsCaseInsensitively() {
        assertEquals(
            OemKeepAliveVendor.HONOR,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "HONOR", brand = "HONOR")
        )
        assertEquals(
            OemKeepAliveVendor.HONOR,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "HiHonor", brand = "honor")
        )
        assertEquals(
            OemKeepAliveVendor.HUAWEI,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "HUAWEI", brand = "HUAWEI")
        )
        assertEquals(
            OemKeepAliveVendor.XIAOMI,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "Xiaomi", brand = "Redmi")
        )
        assertEquals(
            OemKeepAliveVendor.XIAOMI,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "Xiaomi", brand = "POCO")
        )
        assertEquals(
            OemKeepAliveVendor.VIVO,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "vivo", brand = "iQOO")
        )
        assertEquals(
            OemKeepAliveVendor.OPPO,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "OPPO", brand = "OnePlus")
        )
        assertEquals(
            OemKeepAliveVendor.OPPO,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "realme", brand = "realme")
        )
        assertEquals(
            OemKeepAliveVendor.SAMSUNG,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "samsung", brand = "samsung")
        )
        assertEquals(
            OemKeepAliveVendor.GENERIC,
            BackgroundKeepAliveHelper.resolveVendor(manufacturer = "Google", brand = "google")
        )
    }

    @Test
    fun allThreeLanguages_alignKeepAliveGuideListsWithVendorEnumCount() {
        val expectedCount = OemKeepAliveVendor.entries.size
        val dictionaries = listOf(ZhStrings, EnStrings, SvStrings)

        for (strings in dictionaries) {
            assertEquals(expectedCount, strings.keepAliveVendorNames.size)
            assertEquals(expectedCount, strings.keepAliveVendorStep1Tips.size)
            assertEquals(expectedCount, strings.keepAliveVendorStep2Tips.size)
            assertTrue(strings.keepAliveVendorNames.all { it.isNotBlank() })
            assertTrue(strings.keepAliveVendorStep1Tips.all { it.isNotBlank() })
            assertTrue(strings.keepAliveVendorStep2Tips.all { it.isNotBlank() })
        }
    }
}
