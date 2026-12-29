package dev.armbat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayGamesSignInTest {
    private val gms = PlayGamesSignIn.PACKAGE

    @Test
    fun onlyTonsOfGunsUsesLegacyServiceError() {
        assertEquals(9, gamesUnavailableStatus("com.glu.tonsguns"))
        assertEquals(16, gamesUnavailableStatus("com.glu.tonsguns.other"))
        assertEquals(16, gamesUnavailableStatus("game.example"))
    }

    @Test
    fun queuedFailureCannotReachOrRemoveAReboundConnection() {
        val bindings = GamesConnections<Any, Any>()
        val connection = Any()
        val first = Any()
        val second = Any()
        assertTrue(bindings.add(connection, first))
        assertFalse(bindings.add(connection, second))
        assertTrue(bindings.active(connection, first))
        assertTrue(bindings.remove(connection))
        assertTrue(bindings.add(connection, second))
        assertFalse(bindings.active(connection, first))
        assertFalse(bindings.remove(connection, first))
        assertTrue(bindings.active(connection, second))
        assertTrue(bindings.contains(connection))
        bindings.clear()
        assertFalse(bindings.contains(connection))
        assertFalse(bindings.active(connection, second))
        assertFalse(bindings.remove(connection))
    }

    @Test
    fun unavailableProviderNeverBindsDevice() {
        assertTrue(PlayGamesSignIn.connect(false, { error("unexpected device bind") }, { true }))
    }

    @Test
    fun rejectedDeviceBindFallsBackOnce() {
        var attempts = 0
        assertTrue(PlayGamesSignIn.connect(true, { false }, { attempts++; true }))
        assertEquals(1, attempts)
        assertFalse(PlayGamesSignIn.connect(true, { false }, { false }))
    }

    @Test
    fun acceptedDeviceBindDoesNotAlsoSendFailure() {
        assertTrue(PlayGamesSignIn.connect(true, { true }, { error("unexpected failure") }))
    }

    @Test
    fun onlyRoutesProviderSignInScreens() {
        val action = PlayGamesSignIn.SIGN_IN
        assertTrue(PlayGamesSignIn.activity(gms, null, action))
        assertTrue(PlayGamesSignIn.activity(gms, PlayGamesSignIn.AUTH, null))
        assertTrue(PlayGamesSignIn.activity(gms, PlayGamesSignIn.GAMES, null))
        assertFalse(PlayGamesSignIn.activity("game.example", "SignInHubActivity", action))
        assertFalse(PlayGamesSignIn.activity(null, null, action))
        assertFalse(PlayGamesSignIn.activity(gms, "other.Activity", action))
    }

    @Test
    fun unrelatedServicesStayHosted() {
        val action = "com.google.android.gms.games.service.START"
        assertTrue(PlayGamesSignIn.service(gms, null, action))
        assertTrue(PlayGamesSignIn.service(null, null, action))
        assertTrue(PlayGamesSignIn.service(null, null,
            "com.google.android.gms.games.internal.connect.service.START"))
        assertFalse(PlayGamesSignIn.service(null, null, "com.google.android.gms.ads.service.START"))
        assertFalse(PlayGamesSignIn.service(null, "other.Service", action))
        assertTrue(PlayGamesSignIn.service(gms, null,
            "com.google.android.gms.games.internal.connect.service.START"))
        assertFalse(PlayGamesSignIn.service("other.package", null, action))
        assertFalse(PlayGamesSignIn.service(gms, null, "com.google.android.gms.ads.service.START"))
    }

    @Test
    fun completionOrTimeoutConsumesTheRequestExactlyOnce() {
        val requests = SignInRequests<String>()
        val code = checkNotNull(requests.allocate())
        requests.add(code, "caller")
        assertEquals("caller", requests.finish(code))
        assertNull(requests.finish(code))
        assertTrue(requests.issued(code))
        assertFalse(requests.issued(code - 1))
        assertFalse(requests.issued(code + 1))
    }

    @Test
    fun closingOneActivityLeavesOtherRequestsIntact() {
        val requests = SignInRequests<String>()
        val first = checkNotNull(requests.allocate())
        val second = checkNotNull(requests.allocate())
        requests.add(first, "closed")
        requests.add(second, "live")
        val discarded = mutableListOf<String>()
        requests.discardIf({ it == "closed" }) { discarded.add(it) }
        assertEquals(listOf("closed"), discarded)
        assertNull(requests.finish(first))
        assertTrue(requests.issued(first))
        assertEquals("live", requests.finish(second))
    }

    @Test
    fun teardownDoesNotRecycleCodesForLateReplies() {
        val requests = SignInRequests<String>()
        val code = checkNotNull(requests.allocate())
        requests.add(code, "closed")
        requests.clear()
        assertTrue(requests.issued(code))
        assertNull(requests.finish(code))
        assertTrue(checkNotNull(requests.allocate()) > code)
    }

    @Test
    fun exhaustionDoesNotWrapIntoOtherRequestCodes() {
        val requests = SignInRequests<String>()
        for (code in SignInRequests.FIRST..0xfffe) {
            assertEquals(code, checkNotNull(requests.allocate()))
        }
        assertNull(requests.allocate())
        assertFalse(requests.issued(0xffff))
    }
}
