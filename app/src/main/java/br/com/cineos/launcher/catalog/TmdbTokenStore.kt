package br.com.cineos.launcher.catalog

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class TmdbTokenStore(context: Context, private val slot: String = "token") {
    private val store = SecureTokenStore(context, "tmdb_access", slot,
        if (slot == "token") "cineos_tmdb_access" else "cineos_tmdb_$slot")
    val kept: Boolean get() = store.kept
    fun read(): String? = store.read()
    fun write(token: String?): Boolean = store.write(token)
}

internal class SecureTokenStore(context: Context, name: String, private val slot: String, private val keyAlias: String) {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    /** There is something to read, without opening it. */
    val kept: Boolean get() = prefs.contains(slot)

    fun read(): String? {
        val encoded = prefs.getString(slot, null) ?: return null
        val parts = encoded.split(':', limit = 2)
        if (parts.size != 2) return null
        return runCatching {
            val key = keyStore().getKey(keyAlias, null) as? SecretKey ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)).decodeToString()
        }.getOrNull()
    }

    fun write(token: String?): Boolean = runCatching {
        if (token == null) return prefs.edit().remove(slot).commit()
        val key = keyStore().getKey(keyAlias, null) as? SecretKey ?: createKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val encrypted = Base64.encodeToString(cipher.doFinal(token.encodeToByteArray()), Base64.NO_WRAP)
        prefs.edit().putString(slot, "$iv:$encrypted").commit()
    }.getOrDefault(false)

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        init(KeyGenParameterSpec.Builder(keyAlias, purposes)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        generateKey()
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
