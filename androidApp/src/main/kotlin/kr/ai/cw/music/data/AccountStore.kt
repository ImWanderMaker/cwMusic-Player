package kr.ai.cw.music.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.ServerKind
import org.json.JSONArray
import org.json.JSONObject

/** A saved server + account (spec section 2). */
data class SavedAccount(
    val server: MusicServer,
    val credentials: Credentials,
) {
    /**
     * Stable identity: same server address + username is the same
     * account, even if the display name changes (spec section 2).
     */
    val id: String
        get() = server.baseUrl.trimEnd('/').lowercase() +
            "|" + credentials.username
}

/**
 * Persists every registered server/account (spec section 2: several
 * servers and several accounts per server, only the active account's
 * library is shown). The last active account is restored on launch
 * for auto-login (spec UI-18).
 *
 * Each password is encrypted with AES-GCM using a key that never
 * leaves the Android Keystore (spec section 9.8); only IV +
 * ciphertext are stored in private SharedPreferences. No new
 * dependency: EncryptedSharedPreferences is deprecated, so this uses
 * the platform Keystore directly.
 *
 * Migration: phase 2-4 stored one account in flat keys. [loadAll]
 * converts that record into the account list on first read and
 * removes the flat keys, so existing installs keep their login.
 */
class AccountStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** All saved accounts, in registration order. */
    fun loadAll(): List<SavedAccount> {
        migrateLegacyIfNeeded()
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (e: Exception) {
            return emptyList()
        }
        val accounts = mutableListOf<SavedAccount>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            decode(obj)?.let { accounts += it }
        }
        return accounts
    }

    /** The active account, or the first saved one, or null. */
    fun load(): SavedAccount? {
        val accounts = loadAll()
        val activeId = prefs.getString(KEY_ACTIVE_ID, null)
        return accounts.firstOrNull { it.id == activeId }
            ?: accounts.firstOrNull()
    }

    /** Adds or updates [account] and makes it the active account. */
    fun save(account: SavedAccount) {
        val accounts = loadAll().filterNot { it.id == account.id } + account
        persist(accounts, activeId = account.id)
    }

    /** Marks [accountId] active without touching stored credentials. */
    fun setActive(accountId: String) {
        prefs.edit().putString(KEY_ACTIVE_ID, accountId).apply()
    }

    /**
     * Deletes one account and its stored credentials (spec 9.8).
     * Returns the account to show next: the previous active one if
     * it survived, else the first remaining, else null (login).
     */
    fun delete(accountId: String): SavedAccount? {
        val remaining = loadAll().filterNot { it.id == accountId }
        val previousActiveId = prefs.getString(KEY_ACTIVE_ID, null)
        val next = remaining.firstOrNull { it.id == previousActiveId }
            ?: remaining.firstOrNull()
        persist(remaining, activeId = next?.id)
        return next
    }

    /** Removes every saved account (full logout / reset). */
    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun persist(accounts: List<SavedAccount>, activeId: String?) {
        val array = JSONArray()
        accounts.forEach { account ->
            val encrypted = encrypt(account.credentials.password)
            array.put(
                JSONObject()
                    .put(KEY_SERVER_NAME, account.server.name)
                    .put(KEY_BASE_URL, account.server.baseUrl)
                    .put(KEY_KIND, account.server.kind.name)
                    .put(KEY_USERNAME, account.credentials.username)
                    .put(KEY_PASSWORD_IV, encrypted.first)
                    .put(KEY_PASSWORD_CIPHER, encrypted.second),
            )
        }
        val editor = prefs.edit().putString(KEY_ACCOUNTS, array.toString())
        if (activeId != null) {
            editor.putString(KEY_ACTIVE_ID, activeId)
        } else {
            editor.remove(KEY_ACTIVE_ID)
        }
        editor.apply()
    }

    private fun decode(obj: JSONObject): SavedAccount? {
        val name = obj.optString(KEY_SERVER_NAME).takeIf { it.isNotEmpty() }
            ?: return null
        val baseUrl = obj.optString(KEY_BASE_URL).takeIf { it.isNotEmpty() }
            ?: return null
        val kind = try {
            ServerKind.valueOf(obj.optString(KEY_KIND))
        } catch (e: IllegalArgumentException) {
            return null
        }
        val username = obj.optString(KEY_USERNAME).takeIf { it.isNotEmpty() }
            ?: return null
        val iv = obj.optString(KEY_PASSWORD_IV).takeIf { it.isNotEmpty() }
            ?: return null
        val cipherText = obj.optString(KEY_PASSWORD_CIPHER)
            .takeIf { it.isNotEmpty() } ?: return null
        val password = try {
            decrypt(iv, cipherText)
        } catch (e: Exception) {
            // Key invalidated or data corrupted: skip this account
            // rather than guessing (spec section 9.8).
            return null
        }
        return SavedAccount(
            // Display name is always "cw Music" (lowercase cw, no
            // address shown), even for accounts saved by older builds.
            server = MusicServer(
                name = if (kind == ServerKind.CW_MUSIC) {
                    MusicServer.CW_MUSIC_NAME
                } else {
                    name
                },
                baseUrl = baseUrl,
                kind = kind,
            ),
            credentials = Credentials(username = username, password = password),
        )
    }

    /** Converts the phase 2-4 single-account record, if present. */
    private fun migrateLegacyIfNeeded() {
        if (prefs.contains(KEY_ACCOUNTS)) return
        val name = prefs.getString(KEY_SERVER_NAME, null) ?: return
        val baseUrl = prefs.getString(KEY_BASE_URL, null) ?: return
        val kindName = prefs.getString(KEY_KIND, null) ?: return
        val username = prefs.getString(KEY_USERNAME, null) ?: return
        val iv = prefs.getString(KEY_PASSWORD_IV, null) ?: return
        val cipherText = prefs.getString(KEY_PASSWORD_CIPHER, null) ?: return
        val obj = JSONObject()
            .put(KEY_SERVER_NAME, name)
            .put(KEY_BASE_URL, baseUrl)
            .put(KEY_KIND, kindName)
            .put(KEY_USERNAME, username)
            .put(KEY_PASSWORD_IV, iv)
            .put(KEY_PASSWORD_CIPHER, cipherText)
        val account = decode(obj)
        val editor = prefs.edit()
            .remove(KEY_SERVER_NAME)
            .remove(KEY_BASE_URL)
            .remove(KEY_KIND)
            .remove(KEY_USERNAME)
            .remove(KEY_PASSWORD_IV)
            .remove(KEY_PASSWORD_CIPHER)
        if (account != null) {
            editor.putString(KEY_ACCOUNTS, JSONArray().put(obj).toString())
            editor.putString(KEY_ACTIVE_ID, account.id)
        }
        editor.apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE,
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): Pair<String, String> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) to
            Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
    }

    private fun decrypt(ivBase64: String, cipherBase64: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        val plainBytes = cipher.doFinal(Base64.decode(cipherBase64, Base64.NO_WRAP))
        return String(plainBytes, Charsets.UTF_8)
    }

    private companion object {
        const val PREFS_NAME = "cw_music_account"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "cw_music_account_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_ACCOUNTS = "accounts_json"
        const val KEY_ACTIVE_ID = "active_account_id"
        // Flat keys below are the phase 2-4 single-account record,
        // still used as field names inside the JSON list.
        const val KEY_SERVER_NAME = "server_name"
        const val KEY_BASE_URL = "base_url"
        const val KEY_KIND = "kind"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD_IV = "password_iv"
        const val KEY_PASSWORD_CIPHER = "password_cipher"
    }
}
