package squareup.mobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SessionStorage(context: Context) {
    private val preferences = context.getSharedPreferences("squareup_sessions", Context.MODE_PRIVATE)

    fun read(address: String): String? {
        val saved = preferences.getString(address, null) ?: return null
        return runCatching {
            val (iv, encrypted) = saved.split('.', limit = 2)
            val key = loadKey() ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.updateAAD(address.encodeToByteArray())
            cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)).decodeToString()
        }.getOrNull()
    }

    fun write(address: String, session: String?) {
        if (session == null) {
            preferences.edit().remove(address).commit()
            return
        }
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, loadKey() ?: createKey())
            cipher.updateAAD(address.encodeToByteArray())
            val encrypted = cipher.doFinal(session.encodeToByteArray())
            val value = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." + Base64.encodeToString(encrypted, Base64.NO_WRAP)
            preferences.edit().putString(address, value).commit()
        }
    }

    private fun loadKey(): SecretKey? = KeyStore.getInstance("AndroidKeyStore")
        .apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "squareup.session"
    }
}
