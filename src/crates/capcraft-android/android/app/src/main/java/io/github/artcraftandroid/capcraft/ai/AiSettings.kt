package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The assistant's settings. API keys are kept encrypted, under a key the phone's own keystore holds and
 * never hands out; the app is not backed up, so they stay on this phone.
 */
class AiSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("capcraft-ai", Context.MODE_PRIVATE)

    var provider: AiProvider
        get() = AiProvider.entries.firstOrNull { it.name == prefs.getString("provider", null) } ?: AiProvider.GEMINI
        set(value) = prefs.edit().putString("provider", value.name).apply()

    /** The language the microphone listens for, or empty for the phone's. */
    var voice: String
        get() = prefs.getString("voice", "").orEmpty()
        set(value) = prefs.edit().putString("voice", value).apply()

    /** Whether the service is shown the project's photos: only once the user agreed. */
    var sees: Boolean
        get() = prefs.getBoolean("sees", false)
        set(value) = prefs.edit().putBoolean("sees", value).apply()

    fun config(p: AiProvider = provider) = AiConfig(
        p,
        key(p),
        if (p.ownAddress) prefs.getString("base-${p.name}", null) ?: p.base else p.base,
        prefs.getString("model-${p.name}", "").orEmpty(),
        sees = sees,
    )

    /** Whether the assistant can be asked: a key, or a gateway whose address was given. */
    val ready: Boolean get() = provider.let { p -> config(p).key.isNotBlank() || (p.keyOptional && prefs.contains("base-${p.name}")) }

    fun save(c: AiConfig) {
        val e = prefs.edit().putString("provider", c.provider.name).putString("model-${c.provider.name}", c.model.trim())
        if (c.provider.ownAddress) e.putString("base-${c.provider.name}", c.base)
        if (c.key.isBlank()) e.remove("key-${c.provider.name}") else e.putString("key-${c.provider.name}", encrypt(c.key.trim()))
        e.apply()
    }

    private fun key(p: AiProvider): String =
        prefs.getString("key-${p.name}", null)?.let { runCatching { decrypt(it) }.getOrNull() }.orEmpty()

    private fun encrypt(text: String): String {
        val c = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(kept: String): String {
        val bytes = Base64.decode(kept, Base64.NO_WRAP)
        val c = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, IV)) }
        return String(c.doFinal(bytes, IV, bytes.size - IV))
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "capcraft-ai"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
