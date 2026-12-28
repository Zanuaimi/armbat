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
    private val connections = IdentityHashMap<ServiceConnection, Binder>()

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
                    if (active(connection, token)) {
                        runCatching { reportUnavailable(callback) }.onFailure {
                            ArmbatLog.w("Armbat", "Play Games failure callback rejected: ${it.javaClass.simpleName}")
                        }
                    }
                }
                reply?.writeNoException()
                return true
            }
        }
        synchronized(connections) {
            if (connections.containsKey(connection)) return true
            connections[connection] = broker
        }
        main.post {
            if (active(connection, broker)) {
                ArmbatLog.i("Armbat", "Play Games: private authenticator unavailable")
                try {
                    connection.onServiceConnected(name, broker)
                } catch (error: RuntimeException) {
                    unbind(connection)
                    ArmbatLog.w("Armbat", "Play Games connection rejected: ${error.javaClass.simpleName}")
                }
            }
        }
        return true
    }

    private fun active(connection: ServiceConnection, broker: Binder): Boolean =
        synchronized(connections) { connections[connection] === broker }

    fun unbind(connection: ServiceConnection): Boolean =
        synchronized(connections) { connections.remove(connection) != null }

    fun clear() = synchronized(connections) { connections.clear() }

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
