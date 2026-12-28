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
            val records = read()
            val account = args.firstOrNull() as? Account
            val name = account?.takeIf { it.type == TYPE }?.name
            val row = name?.let { records.optJSONObject(it) }
            fun save() = write(records)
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
                    if (name == null || row != null || secret.isNullOrEmpty()) return false
                    val entry = JSONObject().put("secret", secret)
                    val extras = args[2] as? Bundle
                    extras?.keySet()?.forEach { entry.put("data:$it", extras.getString(it)) }
                    records.put(name, entry)
                    save()
                    true
                }
                "getPassword" -> row?.opt("secret") as? String
                "getUserData" -> row?.opt("data:${args[1]}") as? String
                "peekAuthToken" -> row?.opt("token:${args[1]}") as? String
                "setUserData" -> update("data:${args[1]}", args[2] as? String)
                "setAuthToken" -> update("token:${args[1]}", args[2] as? String)
                "setPassword" -> update("secret", args[1] as? String)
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
    fun create(context: Context, host: Context): AccountManager {
        val vault = Vault(file(host))
        val service = Class.forName("android.accounts.IAccountManager")
        val proxy = Proxy.newProxyInstance(service.classLoader, arrayOf(service)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "PrivateMicroGAccounts"
                "asBinder" -> null
                else -> vault.call(method.name, args ?: emptyArray())
            }
        }
        return AccountManager::class.java.getDeclaredConstructor(Context::class.java, service)
            .apply { isAccessible = true }.newInstance(context, proxy)
    }
}
