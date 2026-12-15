package kr.ai.cw.music.connect

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/**
 * 기기 식별자와 계정별 Connect 토큰, 설정 동기화 동의를 보관한다.
 * 토큰은 Android Keystore의 AES-GCM 키로 암호화해서만 저장한다.
 */
class ConnectStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 이 설치의 기기 UUID를 돌려준다. 없으면 만들어 영속한다. */
    fun deviceId(): String {
        prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotEmpty() }?.let { return it }
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    /** 계정별 세션 토큰을 암호화해 저장한다. */
    fun saveTokens(accountKey: String, session: ConnectSession) {
        val plain = JSONObject()
            .put("sessionId", session.sessionId)
            .put("accessToken", session.accessToken)
            .put("refreshToken", session.refreshToken)
            .put("expiresAtMs", session.expiresAtMs)
            .put("refreshExpiresAtMs", session.refreshExpiresAtMs)
            .put("canonicalName", session.canonicalName)
            .toString()
        val encrypted = encrypt(plain)
        prefs.edit()
            .putString(tokenKey(accountKey) + "_iv", encrypted.first)
            .putString(tokenKey(accountKey) + "_cipher", encrypted.second)
            .apply()
    }

    /** 계정별 세션 토큰을 읽는다. 없거나 복호화에 실패하면 null이다. */
    fun loadTokens(accountKey: String): ConnectSession? {
        val iv = prefs.getString(tokenKey(accountKey) + "_iv", null) ?: return null
        val cipherText = prefs.getString(tokenKey(accountKey) + "_cipher", null) ?: return null
        return try {
            val session = parseConnectSession(JSONObject(decrypt(iv, cipherText)))
            session.takeIf { it.accessToken.isNotEmpty() && it.refreshToken.isNotEmpty() }
        } catch (e: Exception) {
            // 키가 무효화됐거나 데이터가 깨졌으면 추측하지 않고 없는 것으로 본다.
            null
        }
    }

    /** 계정별 세션 토큰만 지운다. 기기 식별자와 동의 상태는 남긴다. */
    fun clearTokens(accountKey: String) {
        prefs.edit()
            .remove(tokenKey(accountKey) + "_iv")
            .remove(tokenKey(accountKey) + "_cipher")
            .apply()
    }

    /** 계정별 설정 동기화 동의 상태를 읽는다. */
    fun settingsConsent(accountKey: String): ConnectSettingsConsent {
        val raw = prefs.getString(consentKey(accountKey), null) ?: return ConnectSettingsConsent.UNKNOWN
        return try {
            ConnectSettingsConsent.valueOf(raw)
        } catch (e: IllegalArgumentException) {
            ConnectSettingsConsent.UNKNOWN
        }
    }

    /** 계정별 설정 동기화 동의 상태를 저장한다. */
    fun setSettingsConsent(accountKey: String, consent: ConnectSettingsConsent) {
        prefs.edit().putString(consentKey(accountKey), consent.name).apply()
    }

    /** 계정에 묶인 토큰과 동의 상태를 모두 지운다. 기기 UUID는 유지한다. */
    fun clearAccount(accountKey: String) {
        clearTokens(accountKey)
        prefs.edit().remove(consentKey(accountKey)).apply()
    }

    /** 전체 초기화용으로 연동 저장소를 모두 지운다. */
    fun clearAll() {
        prefs.edit().clear().apply()
    }

    /** 계정 키를 해시로 바꿔 사용자명이 저장 키에 드러나지 않게 한다. */
    private fun accountHash(accountKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(accountKey.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun tokenKey(accountKey: String): String = "tokens_" + accountHash(accountKey)

    private fun consentKey(accountKey: String): String = "consent_" + accountHash(accountKey)

    /** Keystore에서 암호화 키를 가져오거나 새로 만든다. */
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

    /** 평문을 암호화해 IV와 암호문을 Base64 쌍으로 돌려준다. */
    private fun encrypt(plainText: String): Pair<String, String> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) to
            Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
    }

    /** IV와 암호문으로 평문을 복원한다. */
    private fun decrypt(ivBase64: String, cipherBase64: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        val plainBytes = cipher.doFinal(Base64.decode(cipherBase64, Base64.NO_WRAP))
        return String(plainBytes, Charsets.UTF_8)
    }

    private companion object {
        const val PREFS_NAME = "cw_music_connect"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "cw_music_connect_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_DEVICE_ID = "device_id"
    }
}
