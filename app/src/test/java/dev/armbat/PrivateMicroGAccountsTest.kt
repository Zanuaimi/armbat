package dev.armbat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateMicroGAccountsTest {
    @Test
    fun onlyGoogleAndUnfilteredQueriesSeePrivateAccounts() {
        assertTrue(PrivateMicroGAccounts.acceptsType(null))
        assertTrue(PrivateMicroGAccounts.acceptsType("com.google"))
        assertFalse(PrivateMicroGAccounts.acceptsType("com.google.other"))
        assertFalse(PrivateMicroGAccounts.acceptsType(""))
    }
}
