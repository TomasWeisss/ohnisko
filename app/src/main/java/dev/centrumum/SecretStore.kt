package dev.centrumum

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps small secrets encrypted with a key from the Android Keystore. That key never leaves the phone's secure hardware,
 * so the saved file is useless anywhere else.
 */
class SecretStore(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    fun has(name: String) = prefs.contains(name)

    /** Null when nothing is saved, or when it can't be decrypted any more. */
    fun get(name: String): String? {
        val saved = prefs.getString(name, null) ?: return null
        return try {
            val bytes = Base64.decode(saved, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
        } catch (e: Exception) {
            Log.e(TAG, "could not decrypt $name", e)
            null
        }
    }

    /** Returns false, and saves nothing, if the phone can't encrypt it. */
    fun set(name: String, value: String): Boolean = try {
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray())
        prefs.edit { putString(name, Base64.encodeToString(bytes, Base64.NO_WRAP)) }
        true
    } catch (e: Exception) {
        Log.e(TAG, "could not encrypt $name", e)
        false
    }

    fun remove(name: String) = prefs.edit { remove(name) }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as SecretKey?)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val TAG = "SecretStore"
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "secrets"
        const val AES = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
