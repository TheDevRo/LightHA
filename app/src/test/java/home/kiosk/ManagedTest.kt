package home.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedTest {
    @Test fun nothingSecretOrGuardingIsManaged() {
        val keys = MANAGED.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        val never = setOf("haUrl", "haToken", "haRefresh", "haUser", "pin", "closeSettingsIdle", "allowTabletEditing", "haManaged", "haPairing", "intercomKey", "intercomId",
            "espNoiseKey", "espRequireKey", "intercomPairs", "intercomPairing", "mobileWebhook", "keepRecordings", "micBroken")
        assertTrue(keys.none { it in never })
    }

    @Test fun valuesFromHaAreChecked() {
        assertEquals(listOf(true, true, false, null, null), listOf(true, "on", "off", "maybe", null).map(::managedFlag))
        assertEquals(5, managedNumber(5.0, 0..10))
        assertEquals(5, managedNumber("5", 0..10))
        assertNull(managedNumber(11, 0..10))
        assertNull(managedNumber(2.5, 0..10))
        assertNull(managedNumber("x", 0..10))
        val options = listOf(1 to "Low", -1 to "High")
        assertEquals(-1, managedPick(options, "high"))
        assertNull(managedPick(options, "Loud"))
        assertNull(managedPick(options, null))
    }
}
