package com.foxhole.guard.core.data

import com.foxhole.core.model.ParsedSubscriptionProfile
import com.foxhole.core.model.ProtocolHint
import org.junit.Assert.assertEquals
import org.junit.Test

class SubscriptionDisplayNameTest {
    private val node = ParsedSubscriptionProfile("Нидерланды", ProtocolHint.HYSTERIA2, "{}")
    private fun name(existing: String? = null, title: String? = "StealthSurf VPN", count: Int = 1) =
        resolveSubscriptionProfileName(node, "Example", title, "provider.example", existing, count, 0)

    @Test fun singleProfileUsesSubscriptionTitleForNewAndPreviouslyImportedNode() {
        assertEquals("StealthSurf VPN", name())
        assertEquals("StealthSurf VPN", name(existing = "Нидерланды"))
        assertEquals("My VPN", name(existing = "My VPN"))
    }

    @Test fun untitledAndMultiProfileImportsKeepNodeNames() {
        assertEquals("Нидерланды", name(title = " "))
        assertEquals("Нидерланды", name(count = 2))
    }
}
