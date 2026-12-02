package dev.fluwy.app.llm.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** [CredentialStore] cifrado com AES-256-GCM; a chave vive no Android Keystore (não exportável). */
class KeystoreCredentialStore(context: Context) : CredentialStore() {
    private val prefs = context.applicationContext.getSharedPreferences("provider_credentials", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    override fun readRaw(key: String): String? = runCatching {
        val raw = prefs.getString(key, null) ?: return null
        val blob = Base64.decode(raw, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, IV)) }
        c.doFinal(blob, IV, blob.size - IV).toString(Charsets.UTF_8)
    }.getOrNull()

    override fun writeRaw(key: String, value: String?) {
        if (value == null) { prefs.edit().remove(key).commit(); return }
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val blob = c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(key, Base64.encodeToString(blob, Base64.NO_WRAP)).commit()) { "Não foi possível gravar a credencial." }
    }

    private companion object {
        const val ALIAS = "fluwy_provider_credentials"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
