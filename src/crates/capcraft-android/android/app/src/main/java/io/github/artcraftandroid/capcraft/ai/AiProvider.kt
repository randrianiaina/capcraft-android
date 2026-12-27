package io.github.artcraftandroid.capcraft.ai

import java.net.URI

/** The way a service is spoken to. */
enum class Wire { GEMINI, ANTHROPIC, OPENAI }

/**
 * A service the assistant can ask, with a key of the user's own. [automatic] is the model asked when
 * none is chosen, for those that route by themselves; the others are looked up in the service's own
 * list ([pickModel]), so a new release needs no new version of the app.
 */
enum class AiProvider(
    val label: String,
    val wire: Wire,
    val base: String,
    val automatic: String?,
    /** Where a key is made, or empty. */
    val keys: String,
    /** The service can be asked without a key (a gateway on the user's own network). */
    val keyOptional: Boolean = false,
) {
    GEMINI("Gemini", Wire.GEMINI, "https://generativelanguage.googleapis.com/v1beta", null, "https://aistudio.google.com/apikey"),
    OPENROUTER("OpenRouter", Wire.OPENAI, "https://openrouter.ai/api/v1", "openrouter/auto", "https://openrouter.ai/keys"),
    OMNIROUTE("OmniRoute", Wire.OPENAI, "http://192.168.1.10:20128/v1", "auto", "", keyOptional = true),
    CLAUDE("Claude", Wire.ANTHROPIC, "https://api.anthropic.com/v1", null, "https://platform.claude.com/settings/keys"),
    OPENAI("OpenAI", Wire.OPENAI, "https://api.openai.com/v1", null, "https://platform.openai.com/api-keys"),
    ;

    /** OmniRoute runs wherever the user put it; the others have one address. */
    val ownAddress: Boolean get() = this == OMNIROUTE

    companion object {
        /** The service a pasted key belongs to, when its first letters say so. */
        fun ofKey(key: String): AiProvider? = when {
            key.startsWith("sk-ant-") -> CLAUDE
            key.startsWith("sk-or-") -> OPENROUTER
            key.startsWith("sk-proj-") -> OPENAI
            key.startsWith("AIza") -> GEMINI
            else -> null
        }
    }
}

/** One model of a service's list; [created] is when it came out, in whatever count the service keeps, or 0. */
data class AiModel(val id: String, val created: Long = 0)

/** Everything a request needs. */
data class AiConfig(val provider: AiProvider, val key: String, val base: String = provider.base, val model: String = "", val sees: Boolean = false) {
    val ready: Boolean get() = key.isNotBlank() || provider.keyOptional
}

private val GEMINI_FLASH = Regex("""gemini-(\d+(?:\.\d+)?)-flash""")
private val GPT = Regex("""gpt-(\d+(?:\.\d+)?)(-mini)?""")

/** The model to ask when the user chose none: the newest quick, capable one the key can use. */
fun pickModel(provider: AiProvider, models: List<AiModel>): String? {
    provider.automatic?.let { return it }
    fun newest(pattern: Regex, only: (MatchResult) -> Boolean = { true }): String? = models
        .mapNotNull { m -> pattern.matchEntire(m.id)?.takeIf(only)?.let { m.id to (it.groupValues[1].toDoubleOrNull() ?: 0.0) } }
        .maxByOrNull { it.second }?.first
    return when (provider) {
        AiProvider.GEMINI -> newest(GEMINI_FLASH) ?: models.firstOrNull { it.id == "gemini-flash-latest" }?.id
            ?: models.firstOrNull { "flash" in it.id && "image" !in it.id && "live" !in it.id && "tts" !in it.id }?.id
        AiProvider.CLAUDE -> (models.filter { "sonnet" in it.id }.maxByOrNull { it.created } ?: models.maxByOrNull { it.created })?.id
        else -> newest(GPT) { it.groupValues[2].isNotEmpty() } ?: newest(GPT)
    }
}

/**
 * [typed] as a base address, or null when it cannot be one. Plain http sends the key unencrypted, so it is
 * taken only for machines on the user's own network, never for one on the internet.
 */
fun baseAddress(typed: String): String? {
    var s = typed.trim().trimEnd('/')
    if (s.isEmpty()) return null
    if ("://" !in s) s = (if (isPrivateHost(s.substringBefore('/').substringBefore(':'))) "http://" else "https://") + s
    val uri = runCatching { URI(s) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
    when (uri.scheme?.lowercase()) {
        "https" -> {}
        "http" -> if (!isPrivateHost(host)) return null
        else -> return null
    }
    return if (uri.path.isNullOrEmpty()) "$s/v1" else s
}

/** Whether [host] is this phone or a machine on a private network. */
fun isPrivateHost(host: String): Boolean {
    val h = host.lowercase()
    if (h == "localhost" || h.endsWith(".local")) return true
    val parts = h.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    val (a, b) = parts
    return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127)
}
