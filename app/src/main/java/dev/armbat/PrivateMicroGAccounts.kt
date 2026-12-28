package dev.armbat

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.lang.reflect.Proxy
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** Used only by the verified GmsCore UI. Never hand this manager to a game. */
internal object PrivateMicroGAccounts {
    private const val KEY = "dev.armbat.microg.accounts.v1"
    private const val TYPE = "com.google"
    private const val STORE = "AndroidKeyStore"

    internal fun acceptsType(type: String?) = type == null || type == TYPE

    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, KEY))

    private fun keys() = KeyStore.getInstance(STORE).apply { load(null) }

    fun delete(context: Context) {
        keys().let { if (it.containsAlias(KEY)) it.deleteEntry(KEY) }
        file(context).delete()
    }

    private fun key(create: Boolean): SecretKey {
        val existing = keys().getKey(KEY, null)
        if (existing is SecretKey) return existing
        check(create) { "Private account key unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    private class Vault(private val disk: AtomicFile) {
        private fun read(): JSONObject {
            val data = try {
                disk.readFully()
            } catch (missing: java.io.FileNotFoundException) {
                if (disk.baseFile.exists()) throw missing
                return JSONObject()
            }
            require(data.size >= 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data, 0, 12))
            return JSONObject(String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8))
        }

        private fun write(records: JSONObject) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            check(cipher.iv.size == 12)
            val bytes = cipher.doFinal(records.toString().toByteArray())
            val stream = disk.startWrite()
            try {
                stream.write(cipher.iv)
                stream.write(bytes)
                disk.finishWrite(stream)
            } catch (error: Throwable) {
                disk.failWrite(stream)
                throw error
            }
        }

        @Synchronized
        fun call(method: String, args: Array<out Any?>): Any? {
            // Never log arguments, account identifiers, returned values or exception messages.
            val adding = method == "addAccountExplicitly" || method == "addAccountExplicitlyWithVisibility"
            if (adding) ArmbatLog.i("Armbat", "Private microG: account creation requested")
            val records = try {
                read()
            } catch (error: Exception) {
                ArmbatLog.w("Armbat", "Private microG: encrypted account store read failed")
                throw error
            }
            val account = args.firstOrNull() as? Account
            val name = account?.takeIf { it.type == TYPE }?.name
            val row = name?.let { records.optJSONObject(it) }
            fun save() {
                try {
                    write(records)
                } catch (error: Exception) {
                    ArmbatLog.w("Armbat", "Private microG: encrypted account store write failed")
                    throw error
                }
            }
            fun update(field: String, value: String?) {
                if (row == null) return
                row.put(field, value)
                save()
            }
            return when (method) {
                "getAccountsAsUser", "getAccounts" -> {
                    val type = args.firstOrNull() as? String
                    if (!acceptsType(type)) emptyArray<Account>()
                    else records.keys().asSequence().map { Account(it, TYPE) }.toList().toTypedArray()
                }
                "addAccountExplicitly", "addAccountExplicitlyWithVisibility" -> {
                    val secret = args[1] as? String
                    if (name == null || row != null || secret.isNullOrEmpty()) {
                        val reason = when {
                            name == null -> "unsupported account type"
                            row != null -> "existing record"
                            else -> "missing session credential"
                        }
                        ArmbatLog.w("Armbat", "Private microG: account creation declined ($reason)")
                        return false
                    }
                    val entry = JSONObject().put("secret", secret)
                    val extras = args[2] as? Bundle
                    extras?.keySet()?.forEach { entry.put("data:$it", extras.getString(it)) }
                    records.put(name, entry)
                    save()
                    // A diagnostic read must never change the result of the add operation.
                    val verified = runCatching {
                        read().optJSONObject(name)?.opt("secret") == secret
                    }.getOrDefault(false)
                    if (verified) ArmbatLog.i("Armbat", "Private microG: encrypted account saved and re-read")
                    else ArmbatLog.w("Armbat", "Private microG: account read-back failed")
                    true
                }
                "getPassword" -> (row?.opt("secret") as? String).also {
                    if (it.isNullOrEmpty()) ArmbatLog.w("Armbat", "Private microG: credential unavailable")
                    else ArmbatLog.i("Armbat", "Private microG: stored credential retrieved")
                }
                "getUserData" -> row?.opt("data:${args[1]}") as? String
                "peekAuthToken" -> row?.opt("token:${args[1]}") as? String
                "setUserData" -> update("data:${args[1]}", args[2] as? String)
                "setAuthToken" -> update("token:${args[1]}", args[2] as? String)
                "setPassword" -> update("secret", args[1] as? String)
                "removeAccountAsUser", "removeAccount" -> {
                    // LoginActivity reauthenticates by removing the old record
                    // asynchronously before saving the provider's new session.
                    val target = args[1] as? Account
                    val removed = target?.type == TYPE && records.remove(target.name) != null
                    if (removed) save()
                    val result = Bundle().apply { putBoolean(AccountManager.KEY_BOOLEAN_RESULT, removed) }
                    val callback = Class.forName("android.accounts.IAccountManagerResponse")
                        .getMethod("onResult", Bundle::class.java)
                    callback.invoke(args[0], result)
                    null
                }
                "clearPassword", "removeAccountExplicitly" -> {
                    if (name == null || row == null) return false
                    records.remove(name)
                    save()
                    true
                }
                "invalidateAuthToken" -> {
                    if (args[0] != TYPE) return null
                    for (id in records.keys()) {
                        val item = records.getJSONObject(id)
                        item.keys().asSequence().filter { it.startsWith("token:") && item.opt(it) == args[1] }
                            .toList().forEach { item.remove(it) }
                    }
                    save()
                }
                "setAccountVisibility" -> false
                "getAccountVisibility" -> AccountManager.VISIBILITY_NOT_VISIBLE
                "registerAccountListener", "unregisterAccountListener" -> null
                "getAuthenticatorTypes" -> emptyArray<android.accounts.AuthenticatorDescription>()
                else -> throw UnsupportedOperationException("Unsupported private account operation: $method")
            }
        }
    }

    // Construct an independent facade. Replacing the cached system service
    // would also change the account manager seen by unrelated activities.
    fun create(context: Context, host: Context): AccountManager =
        manager(context, Vault(file(host))).also {
            ArmbatLog.i("Armbat", "Private microG: account manager ready")
        }

    // A service loaded on behalf of a game has no account grant. It must
    // never fall through to the device AccountManager or open the UI vault.
    fun restricted(context: Context): AccountManager = manager(context, null)

    fun choices(host: Context): List<String> =
        (Vault(file(host)).call("getAccounts", arrayOf(TYPE)) as Array<*>)
            .filterIsInstance<Account>().map { it.name }.sorted()

    // This facade exposes only the selected identity. The normal UI manager
    // remains the sole owner of passwords, token caches and account mutations.
    fun games(context: Context, host: Context, selected: () -> String?): AccountManager =
        manager(context, null) { type ->
            visibleNames(type, selected(), choices(host)).map { Account(it, TYPE) }.toTypedArray()
        }

    internal fun visibleNames(type: String?, selected: String?, names: List<String>): List<String> =
        if (acceptsType(type) && selected != null && selected in names) listOf(selected)
        else emptyList()

    private fun manager(context: Context, vault: Vault?, allowed: ((String?) -> Array<Account>)? = null): AccountManager {
        val service = Class.forName("android.accounts.IAccountManager")
        val proxy = Proxy.newProxyInstance(service.classLoader, arrayOf(service)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "PrivateMicroGAccounts"
                "asBinder" -> null
                else -> if (vault != null) vault.call(method.name, args ?: emptyArray())
                else when (method.name) {
                    "getAccounts", "getAccountsAsUser" ->
                        runCatching { allowed?.invoke(args?.firstOrNull() as? String) }.getOrNull()
                            ?: emptyArray<Account>()
                    "getAccountsForPackage", "getAccountsByTypeForPackage" -> emptyArray<Account>()
                    "getAuthenticatorTypes" -> emptyArray<android.accounts.AuthenticatorDescription>()
                    "getPassword", "getUserData", "peekAuthToken",
                    "registerAccountListener", "unregisterAccountListener" -> null
                    "getAccountVisibility" -> AccountManager.VISIBILITY_NOT_VISIBLE
                    "setAccountVisibility", "addAccountExplicitly", "addAccountExplicitlyWithVisibility",
                    "removeAccountExplicitly" -> false
                    else -> throw SecurityException("No private account grant")
                }
            }
        }
        return AccountManager::class.java.getDeclaredConstructor(Context::class.java, service)
            .apply { isAccessible = true }.newInstance(context, proxy)
    }
}
