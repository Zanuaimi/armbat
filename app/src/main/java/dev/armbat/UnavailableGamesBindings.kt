package dev.armbat

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import java.util.IdentityHashMap

/**
 * Old Games clients wait for IGmsCallbacks even when no authenticator is
 * available. Complete the broker request without opening a device account
 * or reading the request's account, scopes or other parameters.
 */
internal class UnavailableGamesBindings {
    private val main = Handler(Looper.getMainLooper())
    private val connections = GamesConnections<ServiceConnection, Binder>()

    fun contains(connection: ServiceConnection): Boolean = connections.contains(connection)

    fun bind(intent: Intent, connection: ServiceConnection): Boolean {
        val name = intent.component ?: ComponentName(
            PlayGamesSignIn.PACKAGE,
            if (intent.action == "com.google.android.gms.games.internal.connect.service.START")
                "org.microg.gms.games.GamesConnectService" else "org.microg.gms.games.GamesService",
        )
        val broker = object : Binder() {
            init { attachInterface(null, BROKER) }

            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != GET_GAMES && code != GET_SERVICE) {
                    return super.onTransact(code, data, reply, flags)
                }
                data.enforceInterface(BROKER)
                val callback = data.readStrongBinder() ?: return false
                val token = this
                main.post {
                    if (connections.active(connection, token)) {
                        runCatching { reportUnavailable(callback) }.onFailure {
                            ArmbatLog.w("Armbat", "Play Games failure callback rejected: ${it.javaClass.simpleName}")
                        }
                    }
                }
                reply?.writeNoException()
                return true
            }
        }
        if (!connections.add(connection, broker)) return true
        main.post {
            if (connections.active(connection, broker)) {
                ArmbatLog.i("Armbat", "Play Games: service unavailable")
                try {
                    connection.onServiceConnected(name, broker)
                } catch (error: RuntimeException) {
                    connections.remove(connection, broker)
                    ArmbatLog.w("Armbat", "Play Games connection rejected: ${error.javaClass.simpleName}")
                }
            }
        }
        return true
    }

    fun unbind(connection: ServiceConnection): Boolean = connections.remove(connection)

    fun clear() = connections.clear()

    private fun reportUnavailable(callback: IBinder) {
        val request = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            request.writeInterfaceToken("com.google.android.gms.common.internal.IGmsCallbacks")
            request.writeInt(API_UNAVAILABLE)
            request.writeStrongBinder(null)
            request.writeInt(0) // No resolution Bundle.
            check(callback.transact(IBinder.FIRST_CALL_TRANSACTION, request, reply, 0))
            reply.readException()
            ArmbatLog.i("Armbat", "Play Games: delivered API_UNAVAILABLE")
        } finally {
            reply.recycle()
            request.recycle()
        }
    }

    private companion object {
        const val BROKER = "com.google.android.gms.common.internal.IGmsServiceBroker"
        // IGmsServiceBroker.aidl assigns offsets 8 and 45 to these methods.
        const val GET_GAMES = IBinder.FIRST_CALL_TRANSACTION + 8
        const val GET_SERVICE = IBinder.FIRST_CALL_TRANSACTION + 45
        const val API_UNAVAILABLE = 16
    }
}

// A guest can reuse the same ServiceConnection while an old callback is
// queued. Only the current binder may deliver a result or undo a failed bind.
internal class GamesConnections<C : Any, B : Any> {
    private val bindings = IdentityHashMap<C, B>()

    @Synchronized
    fun add(connection: C, binder: B): Boolean {
        if (bindings.containsKey(connection)) return false
        bindings[connection] = binder
        return true
    }

    @Synchronized
    fun contains(connection: C): Boolean = bindings.containsKey(connection)

    @Synchronized
    fun active(connection: C, binder: B): Boolean = bindings[connection] === binder

    @Synchronized
    fun remove(connection: C, expected: B? = null): Boolean {
        if (expected != null && bindings[connection] !== expected) return false
        return bindings.remove(connection) != null
    }

    @Synchronized
    fun clear() = bindings.clear()
}
