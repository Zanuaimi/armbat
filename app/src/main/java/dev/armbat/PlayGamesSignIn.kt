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

    // Legacy clients wait for a broker reply even after bindService returns
    // false. Use the failure broker only if no device bind was accepted.
    inline fun connect(available: Boolean, bindDevice: () -> Boolean, unavailable: () -> Boolean): Boolean =
        (available && bindDevice()) || unavailable()

    fun service(pkg: String?, component: String?, action: String?): Boolean {
        // Older clients bind by action alone. Only the two known actions
        // below may be resolved without an explicit package.
        if (pkg != PACKAGE && (pkg != null || component != null)) return false
        return when (component) {
            null -> action == "com.google.android.gms.games.service.START" ||
                action == "com.google.android.gms.games.internal.connect.service.START"
            "org.microg.gms.games.GamesService", "org.microg.gms.games.GamesConnectService" -> true
            else -> false
        }
    }
}

// Issue each sign-in code once during the lifetime of this launcher. Even
// after a timeout or activity teardown, a reply belongs to the old request.
internal class SignInRequests<T : Any> {
    companion object {
        const val FIRST = 0xf000
        private const val LAST = 0xfffe
    }

    private var next = FIRST
    private val pending = mutableMapOf<Int, T>()

    fun allocate(): Int? = if (next <= LAST) next++ else null

    fun issued(code: Int): Boolean = code in FIRST until next

    fun add(code: Int, value: T) {
        check(issued(code) && code !in pending)
        pending[code] = value
    }

    fun finish(code: Int): T? = pending.remove(code)

    fun discardIf(matches: (T) -> Boolean, onDiscard: (T) -> Unit) {
        val iterator = pending.values.iterator()
        while (iterator.hasNext()) {
            val value = iterator.next()
            if (matches(value)) {
                iterator.remove()
                onDiscard(value)
            }
        }
    }

    fun clear() = pending.clear()
}
