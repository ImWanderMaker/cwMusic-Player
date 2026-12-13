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

/** A saved server + account (spec section 2). */
data class SavedAccount(
    val server: MusicServer,
    val credentials: Credentials,
)

/**
 * Persists the last active account so the next launch goes straight to
 * the library (spec sections 2, UI-18).
 *
 * The password is encrypted with AES-GCM using a key that never leaves
 * the Android Keystore (spec section 9.8); only IV + ciphertext are
 * stored in private SharedPreferences. No new dependency is used:
 * EncryptedSharedPreferences is deprecated, so this uses the platform
 * Keystore directly. Multi-server/multi-account management is a later
 * phase; phase 2 keeps the single last account.
 */
class AccountStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(account: SavedAccount) {
        val encrypted = encrypt(account.credentials.password)
        prefs.edit()
            .putString(KEY_SERVER_NAME, account.server.name)
            .putString(KEY_BASE_URL, account.server.baseUrl)
            .putString(KEY_KIND, account.server.kind.name)
            .putString(KEY_USERNAME, account.credentials.username)
            .putString(KEY_PASSWORD_IV, encrypted.first)
            .putString(KEY_PASSWORD_CIPHER, encrypted.second)
            .apply()
    }

    fun load(): SavedAccount? {
        val name = prefs.getString(KEY_SERVER_NAME, null) ?: return null
        val baseUrl = prefs.getString(KEY_BASE_URL, null) ?: return null
        val kindName = prefs.getString(KEY_KIND, null) ?: return null
        val username = prefs.getString(KEY_USERNAME, null) ?: return null
        val iv = prefs.getString(KEY_PASSWORD_IV, null) ?: return null
        val cipherText = prefs.getString(KEY_PASSWORD_CIPHER, null) ?: return null
        val kind = try {
            ServerKind.valueOf(kindName)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val password = try {
            decrypt(iv, cipherText)
        } catch (e: Exception) {
            // Key invalidated or data corrupted: drop the account rather
            // than guessing (spec section 9.8).
            clear()
            return null
        }
        return SavedAccount(
            // Display name is always "cw Music" (lowercase cw), even for
            // accounts saved by older builds.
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

    /** Logout / account deletion: removes stored credentials (spec 9.8). */
    fun clear() {
        prefs.edit().clear().apply()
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
        const val KEY_SERVER_NAME = "server_name"
        const val KEY_BASE_URL = "base_url"
        const val KEY_KIND = "kind"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD_IV = "password_iv"
        const val KEY_PASSWORD_CIPHER = "password_cipher"
    }
}
