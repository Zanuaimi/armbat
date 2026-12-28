package dev.armbat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateMicroGAccountsTest {
    @Test
    fun guestLoaderDoesNotPublishAccountHelpers() {
        val loader = GuestParentLoader(javaClass.classLoader!!, emptyList())
        for (name in listOf("dev.armbat.PrivateMicroGAccounts", "dev.armbat.PrivateMicroGAccounts\$Vault")) {
            val failure = runCatching { loader.loadClass(name) }.exceptionOrNull()
            assertTrue(failure is ClassNotFoundException)
        }
    }

    @Test
    fun onlyGoogleAndUnfilteredQueriesSeePrivateAccounts() {
        assertTrue(PrivateMicroGAccounts.acceptsType(null))
        assertTrue(PrivateMicroGAccounts.acceptsType("com.google"))
        assertFalse(PrivateMicroGAccounts.acceptsType("com.google.other"))
        assertFalse(PrivateMicroGAccounts.acceptsType(""))
    }
}
