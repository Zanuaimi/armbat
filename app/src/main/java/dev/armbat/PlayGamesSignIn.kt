package dev.armbat

import android.content.Context

/** Match only the provider side of sign-in. The game's own SignInHubActivity
 * must still run in the guest, even when it uses the same action.
 */
internal object PlayGamesSignIn {
    const val PACKAGE = "com.google.android.gms"
    const val SIGN_IN = "com.google.android.gms.auth.GOOGLE_SIGN_IN"
    const val AUTH = "org.microg.gms.auth.signin.AuthSignInActivity"
    const val GAMES = "org.microg.gms.games.GamesSignInActivity"

    // A private APK cannot register an Android authenticator. Never fall
    // through from it to the phone's Google Play services.
    fun available(context: Context, selected: MicroGComponents.Installed): Boolean =
        selected.gmsPackageName == PACKAGE &&
            MicroGComponents.canManageAccounts(context, selected)

    fun activity(pkg: String?, component: String?, action: String?): Boolean {
        if (pkg != PACKAGE) return false
        return when (component) {
            null -> action == SIGN_IN
            AUTH, GAMES -> true
            else -> false
        }
    }

    fun service(pkg: String?, component: String?, action: String?): Boolean {
        if (pkg != PACKAGE) return false
        return when (component) {
            null -> action == "com.google.android.gms.games.service.START" ||
                action == "com.google.android.gms.games.internal.connect.service.START"
            "org.microg.gms.games.GamesService", "org.microg.gms.games.GamesConnectService" -> true
            else -> false
        }
    }
}

// Host request codes are reused. Keep a timed-out code reserved until its
// Android reply arrives so it cannot be delivered to a different guest.
internal class SignInRequests<T : Any> {
    private val pending = mutableMapOf<Int, T>()
    private val expired = mutableSetOf<Int>()

    operator fun contains(code: Int) = code in pending || code in expired

    fun add(code: Int, value: T) {
        check(code !in this)
        pending[code] = value
    }

    fun finish(code: Int): T? = pending.remove(code)

    fun expire(code: Int): Boolean {
        if (finish(code) == null) return false
        return expired.add(code)
    }

    fun consumeLateResult(code: Int) = expired.remove(code)

    fun clear() {
        pending.clear()
        expired.clear()
    }
}
