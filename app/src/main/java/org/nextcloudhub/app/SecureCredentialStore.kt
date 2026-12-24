package org.nextcloudhub.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Nextcloud account credentials. Persisted only in encrypted form. */
@Serializable
data class AccountCredentials(
    val origin: String,
    val loginName: String,
    val appPassword: String,
    val server: String = ""
)

/**
 * Stores account credentials encrypted with an Android Keystore AES-GCM key.
 * Nothing sensitive is ever written to SharedPreferences in plaintext.
 */
object SecureCredentialStore {
    private const val PREFS_NAME = "hub_account_secure"
    private const val KEY_BLOB = "credentials_blob"
    private const val KEY_ALIAS = "nextcloud_hub_account_key"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH = 12
    private val json = Json { ignoreUnknownKeys = true }

    fun save(context: Context, credentials: AccountCredentials): Boolean = runCatching {
        val plaintext = json.encodeToString(AccountCredentials.serializer(), credentials)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = Base64.getEncoder().encodeToString(iv + ciphertext)
        prefs(context).edit().putString(KEY_BLOB, payload).commit()
    }.getOrDefault(false)

    fun load(context: Context): AccountCredentials? = runCatching {
        val payload = prefs(context).getString(KEY_BLOB, null) ?: return null
        val bytes = Base64.getDecoder().decode(payload)
        if (bytes.size <= IV_LENGTH) return null
        val iv = bytes.copyOfRange(0, IV_LENGTH)
        val ciphertext = bytes.copyOfRange(IV_LENGTH, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plaintext = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        json.decodeFromString(AccountCredentials.serializer(), plaintext)
    }.getOrNull()

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_BLOB).apply()
    }

    fun hasAccount(context: Context): Boolean = load(context) != null

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
