package dev.armbat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyGamesStringsTest {
    @Test
    fun otherPackagesNeverProbeForTheTable() {
        assertFalse(needsLegacyGamesStrings("com.example.game") { error("unexpected lookup") })
    }

    @Test
    fun preferTheBundledTable() {
        assertFalse(needsLegacyGamesStrings("com.glu.tonsguns") { String::class.java })
    }

    @Test
    fun missingTableUsesTheExpectedBinaryNameAndMessageId() {
        assertTrue(needsLegacyGamesStrings("com.glu.tonsguns") { name ->
            assertEquals(com.google.android.gms.`R$string`::class.java.name, name)
            throw ClassNotFoundException(name)
        })
        assertEquals(
            com.google.android.gms.`R$string`.UNAVAILABLE,
            com.google.android.gms.`R$string`.common_google_play_services_unknown_issue,
        )
    }
}
