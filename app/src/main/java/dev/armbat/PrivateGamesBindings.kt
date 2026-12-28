package dev.armbat

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.os.IBinder
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import java.util.IdentityHashMap

/** One decision per guest session. Never hold the queue lock across a provider call. */
internal class PrivateGamesBindings(
    private val host: Activity,
    private val game: String,
    private val unavailable: UnavailableGamesBindings,
    private val runtime: () -> MicroGRuntime?,
) {
    private inner class Request(
        val target: Intent,
        val flags: Int,
        val client: ServiceConnection,
    ) : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (active.active(client, this)) client.onServiceConnected(name, service)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            if (active.active(client, this)) client.onServiceDisconnected(name)
        }

        override fun onNullBinding(name: ComponentName) {
            fail(this)
        }
    }

    @Synchronized
    private fun fail(request: Request) {
        if (!active.remove(request.client, request)) return
        provider?.unbindService(request)
        unavailable.bind(request.target, request.client)
    }
    private val main = Handler(Looper.getMainLooper())
    private val pending = IdentityHashMap<ServiceConnection, Request>()
    private val active = GamesConnections<ServiceConnection, Request>()
    @Volatile private var promptTicket: Any? = null
    private var closed = false
    private var decided = false
    @Volatile private var provider: MicroGRuntime? = null
    private var dialog: AlertDialog? = null
    private var timeout: Runnable? = null

    @Synchronized
    fun bind(source: Intent, conn: ServiceConnection, flags: Int): Boolean {
        if (closed) return false
        if (pending.containsKey(conn) || active.contains(conn) || unavailable.contains(conn)) return true
        val action = source.action
        val component = source.component
        // Explicit components must not smuggle an unrelated action into the approved runtime.
        if (component != null && action != null &&
            !PlayGamesSignIn.service(PlayGamesSignIn.PACKAGE, null, action)
        ) return unavailable.bind(source, conn)
        val target = Intent(action).setPackage(PlayGamesSignIn.PACKAGE)
        component?.let { target.component = it }
        val request = Request(target, flags, conn)
        pending[conn] = request
        main.post { prompt(conn, request) }
        return true
    }

    private fun prompt(conn: ServiceConnection, request: Request) {
        val ticket = Any()
        synchronized(this) {
            if (closed || pending[conn] !== request || promptTicket != null) return
            if (!decided) promptTicket = ticket
        }
        if (decided) return drain()
        timeout = Runnable { decide(ticket, null) }.also { main.postDelayed(it, 60_000L) }
        kotlin.concurrent.thread(name = "PrivateGamesAccounts") {
            val names = runCatching { PrivateMicroGAccounts.choices(host) }.getOrDefault(emptyList())
            main.post { show(ticket, names) }
        }
    }

    private fun show(ticket: Any, names: List<String>) {
        if (promptTicket !== ticket) return
        if (names.isEmpty() || host.isFinishing || host.isDestroyed) return decide(ticket, null)
        runCatching {
            dialog = AlertDialog.Builder(host)
                .setCustomTitle(TextView(host).apply {
                    val pad = (20 * resources.displayMetrics.density).toInt()
                    setPadding(pad, pad, pad, pad / 2)
                    text = host.getString(R.string.microg_games_consent, game)
                })
                .setItems(names.toTypedArray()) { _, index -> decide(ticket, names[index]) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> decide(ticket, null) }
                .setOnCancelListener { decide(ticket, null) }
                .show()
        }.onFailure { decide(ticket, null) }
    }

    private fun dismiss() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        dialog?.dismiss()
        dialog = null
    }

    private fun decide(ticket: Any, name: String?) {
        synchronized(this) {
            if (closed || pending.isEmpty() || promptTicket !== ticket) return
            promptTicket = null
            decided = true
            if (name != null) provider = runCatching { runtime()?.forGames(name) }.getOrNull()
        }
        dismiss()
        drain()
    }

    private fun drain() {
        while (true) {
            val request = synchronized(this) {
                val conn = pending.keys.firstOrNull() ?: return
                val request = pending.remove(conn) ?: return
                active.add(conn, request)
                request
            }
            val accepted = runCatching {
                provider?.bindService(request.target, request, request.flags) == true
            }.getOrDefault(false)
            if (!accepted) fail(request)
        }
    }

    @Synchronized
    fun unbind(conn: ServiceConnection): Boolean {
        if (pending.remove(conn) != null) {
            if (pending.isEmpty()) {
                promptTicket = null
                main.post { dismiss() }
            }
            return true
        }
        val request = active.take(conn) ?: return false
        provider?.unbindService(request)
        return true
    }

    @Synchronized
    fun close() {
        closed = true
        pending.clear()
        active.clear()
        promptTicket = null
        val current = provider
        provider = null
        current?.revokeGamesAccount()
        main.post {
            dismiss()
            current?.destroy()
        }
    }
}
