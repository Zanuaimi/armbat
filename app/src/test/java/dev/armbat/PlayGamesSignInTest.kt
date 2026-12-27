package dev.armbat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayGamesSignInTest {
    private val gms = PlayGamesSignIn.PACKAGE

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
        assertTrue(PlayGamesSignIn.service(gms, null,
            "com.google.android.gms.games.internal.connect.service.START"))
        assertFalse(PlayGamesSignIn.service("other.package", null, action))
        assertFalse(PlayGamesSignIn.service(gms, null, "com.google.android.gms.ads.service.START"))
    }

    @Test
    fun completionPreventsTimeoutAndKeepsOtherRequests() {
        val requests = SignInRequests<String>()
        requests.add(4, "one")
        requests.add(5, "two")
        assertEquals("one", requests.finish(4))
        assertFalse(requests.expire(4))
        assertNull(requests.finish(4))
        assertEquals("two", requests.finish(5))
    }

    @Test
    fun timeoutCancelsOnceAndConsumesTheLateResult() {
        val requests = SignInRequests<String>()
        requests.add(4, "one")
        assertTrue(requests.expire(4))
        assertFalse(requests.expire(4))
        assertTrue(4 in requests)
        assertTrue(requests.consumeLateResult(4))
        assertFalse(4 in requests)
        requests.add(4, "next")
        requests.clear()
        assertNull(requests.finish(4))
    }
}
