package dev.fluwy.app.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Variáveis de ambiente do Cofre (importadas de `.env` ou criadas à mão). Cifradas com AES-256-GCM e chave
 * própria no Android Keystore. O modelo só vê o NOME (`{{secret:openai_api_key}}`); o valor entra na execução
 * da ferramenta via [dev.fluwy.app.agent.SecretVault] e é redigido em toda saída.
 */
class EnvVault(context: Context) {
    @Serializable
    data class Variable(val key: String, val value: String, val source: String = "", val addedAt: Long = 0) {
        val secretName get() = EnvRules.secretName(key)
    }

    private val prefs = context.applicationContext.getSharedPreferences("fluwy_cofre_env", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return gen.generateKey()
    }

    fun list(): List<Variable> = cache ?: runCatching {
        val raw = prefs.getString(ENTRY, null) ?: return emptyList<Variable>().also { cache = it }
        val blob = Base64.decode(raw, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, 12)) }
        json.decodeFromString(ListSerializer(Variable.serializer()), cipher.doFinal(blob, 12, blob.size - 12).toString(Charsets.UTF_8))
    }.getOrDefault(emptyList()).also { cache = it }

    private fun write(vars: List<Variable>) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val blob = cipher.iv + cipher.doFinal(json.encodeToString(ListSerializer(Variable.serializer()), vars).toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(ENTRY, Base64.encodeToString(blob, Base64.NO_WRAP)).commit()) { "Não foi possível gravar no Cofre." }
        cache = vars
    }

    data class ImportResult(val added: Int, val updated: Int, val skippedLines: List<Int>, val tooLong: List<String>)

    /** Mescla um `.env`: chave existente é atualizada, nova é adicionada. */
    fun import(text: String, source: String): ImportResult {
        val parsed = EnvRules.parse(text)
        val cur = list().associateBy { it.key }.toMutableMap()
        var added = 0; var updated = 0
        val tooLong = mutableListOf<String>()
        val now = System.currentTimeMillis()
        parsed.entries.forEach { e ->
            if (EnvRules.secretName(e.key) == null) { tooLong += e.key; return@forEach }
            if (cur.containsKey(e.key)) updated++ else added++
            cur[e.key] = Variable(e.key, e.value, source, now)
        }
        write(cur.values.sortedBy { it.key })
        return ImportResult(added, updated, parsed.skipped, tooLong)
    }

    fun put(key: String, value: String): String? {
        if (!Regex("^[A-Za-z_][A-Za-z0-9_.-]*$").matches(key.trim())) return "Nome inválido. Use letras, números e _."
        if (EnvRules.secretName(key.trim()) == null) return "Nome muito longo (máx. 32)."
        write((list().filterNot { it.key == key.trim() } + Variable(key.trim(), value, "manual", System.currentTimeMillis())).sortedBy { it.key })
        return null
    }

    fun remove(key: String) = write(list().filterNot { it.key == key })
    fun clear() = write(emptyList())

    /** Mapa nome-do-marcador → valor, para o SecretVault. */
    fun secrets(): Map<String, String> = list().mapNotNull { v -> v.secretName?.let { it to v.value } }.filter { it.second.isNotEmpty() }.toMap()

    companion object {
        private const val ALIAS = "fluwy_cofre_env_v1"
        private const val ENTRY = "env"
        @Volatile private var cache: List<Variable>? = null
    }
}
