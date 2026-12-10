package app.crate.feature.records

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the Discogs token (and the GetSongBPM key, as entry [GETSONGBPM]) encrypted on the phone. The key lives in the phone's secure key store
 * and never leaves it; only the scrambled token is saved. The token is never logged or put in
 * bug reports.
 */
class TokenVault(context: Context, private val entry: String = KEY_TOKEN) {
    private val prefs = context.getSharedPreferences("discogs", Context.MODE_PRIVATE)

    val hasToken: Boolean get() = prefs.contains(entry)

    fun save(token: String) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(token.trim().toByteArray())
        prefs.edit { putString(entry, Base64.encodeToString(sealed, Base64.NO_WRAP)) }
    }

    /** The token, or null if none is saved or it can't be unlocked any more. */
    fun read(): String? {
        val sealed = prefs.getString(entry, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES))
            cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES).decodeToString()
        }.getOrNull()
    }

    fun clear() = prefs.edit { remove(entry) }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        const val GETSONGBPM = "getsongbpm"
        private const val ALIAS = "crate_discogs_token"
        const val KEY_TOKEN = "token"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
    }
}
