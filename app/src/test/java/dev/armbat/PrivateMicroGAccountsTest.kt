package dev.armbat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateMicroGAccountsTest {
    @Test
    fun lateFailureCannotCancelReplacementBinding() {
        val bindings = GamesConnections<Any, Any>()
        val connection = Any()
        val first = Any()
        val replacement = Any()
        assertTrue(bindings.add(connection, first))
        assertTrue(bindings.remove(connection))
        assertTrue(bindings.add(connection, replacement))
        assertFalse(bindings.remove(connection, first))
        assertTrue(bindings.active(connection, replacement))
        assertTrue(bindings.take(connection) === replacement)
        assertTrue(bindings.take(connection) == null)
        bindings.clear()
        assertFalse(bindings.active(connection, replacement))
    }

    @Test
    fun gamesSeeOnlyAnExistingExplicitlySelectedGoogleIdentity() {
        val names = listOf("one", "two")
        fun visible(type: String?, name: String?) = PrivateMicroGAccounts.visibleNames(type, name, names)
        assertTrue(visible(null, null).isEmpty())
        assertTrue(visible(null, "removed").isEmpty())
        assertTrue(visible("other", "one").isEmpty())
        assertTrue(visible(null, "two") == listOf("two"))
        assertTrue(visible("com.google", "one") == listOf("one"))
    }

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
