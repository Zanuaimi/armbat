package dev.armbat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestDialogTest {
    @Test
    fun onlyEnlargeDialogsFromLowerDensityScreens() {
        assertTrue(needsDialogScaling(160, 440))
        assertTrue(needsDialogScaling(320, 440))
        assertFalse(needsDialogScaling(440, 440))
        assertFalse(needsDialogScaling(480, 440))
        assertFalse(needsDialogScaling(0, 440))
        assertFalse(needsDialogScaling(320, 0))
    }
}
