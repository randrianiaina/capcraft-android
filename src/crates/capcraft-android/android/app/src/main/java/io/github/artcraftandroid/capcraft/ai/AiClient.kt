package io.github.artcraftandroid.capcraft.ai

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject

/** One turn of the conversation: the user's, or the assistant's. */
data class AiTurn(val user: Boolean, val text: String, val photos: List<AiShown> = emptyList())

/** Why the service gave no answer; the panel puts it in the user's language. */
class AiException(val reason: Reason, val detail: String = "") : Exception("$reason $detail".trim()) {
    enum class Reason { KEY, CREDIT, LIMIT, MODEL, NETWORK, TIMEOUT, SERVICE, ANSWER, ADDRESS, REFUSED }
}

/** Asks a service, over plain HTTPS and its own JSON: no SDK to carry. */
class AiClient(private val config: AiConfig) {
    private val base = baseAddress(config.base) ?: throw AiException(AiException.Reason.ADDRESS, config.base)

    /** The answer to [turns] (the last of them the user's), under the instructions [system]. */
    suspend fun ask(system: String, turns: List<AiTurn>): String {
        val model = config.model.ifBlank { automaticModel() }
        return try {
            when (config.provider.wire) {
                Wire.GEMINI -> gemini(model, system, turns)
                Wire.ANTHROPIC -> anthropic(model, system, turns)
                Wire.OPENAI -> openai(model, system, turns)
            }
        } catch (e: AiException) {
            // the list the choice was made from may be out of date
            if (e.reason == AiException.Reason.MODEL) synchronized(chosen) { chosen.remove(config.provider) }
            throw e
        }
    }

    /** The models the key can use. */
    suspend fun models(): List<AiModel> = when (config.provider.wire) {
        Wire.GEMINI -> list(request("$base/models?pageSize=1000").optJSONArray("models"))
            .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } == true }
            .map { AiModel(it.optString("name").removePrefix("models/")) }
        // newest first, as the service lists them
        Wire.ANTHROPIC -> list(request("$base/models?limit=100").optJSONArray("data"))
            .let { all -> all.mapIndexed { i, m -> AiModel(m.optString("id"), (all.size - i).toLong()) } }
        Wire.OPENAI -> list(request("$base/models").optJSONArray("data")).map { AiModel(it.optString("id"), it.optLong("created")) }
    }.filter { it.id.isNotBlank() }

    private suspend fun automaticModel(): String {
        config.provider.automatic?.let { return it }
        synchronized(chosen) { chosen[config.provider] }?.let { return it }
        val found = pickModel(config.provider, models()) ?: throw AiException(AiException.Reason.MODEL)
        synchronized(chosen) { chosen[config.provider] = found }
        return found
    }

    private suspend fun gemini(model: String, system: String, turns: List<AiTurn>): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put(
                "contents",
                JSONArray(turns.map { t ->
                    JSONObject().put("role", if (t.user) "user" else "model").put(
                        "parts",
                        JSONArray().apply {
                            t.photos.forEach {
                                put(JSONObject().put("text", it.label))
                                put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", it.jpeg)))
                            }
                            put(JSONObject().put("text", t.text))
                        },
                    )
                }),
            )
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
        val answer = request("$base/models/${URLEncoder.encode(model, "UTF-8")}:generateContent", body)
        val candidate = answer.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw AiException(AiException.Reason.REFUSED, answer.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty())
        return list(candidate.optJSONObject("content")?.optJSONArray("parts"))
            .filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }.orFail(candidate.optString("finishReason"))
    }

    private suspend fun anthropic(model: String, system: String, turns: List<AiTurn>): String {
        val body = JSONObject().put("model", model).put("max_tokens", 16_000).put("system", system).put("messages", messages(turns))
        val answer = request("$base/messages", body)
        return list(answer.optJSONArray("content")).filter { it.optString("type") == "text" }
            .joinToString("") { it.optString("text") }.orFail(answer.optString("stop_reason"))
    }

    private suspend fun openai(model: String, system: String, turns: List<AiTurn>): String {
        val all = messages(turns, system)
        val body = JSONObject().put("model", model).put("messages", all).put("stream", false)
        // the gateways pass this on to models that may not know it, so only OpenAI itself is asked for JSON this way
        if (config.provider == AiProvider.OPENAI) body.put("response_format", JSONObject().put("type", "json_object"))
        val choice = request("$base/chat/completions", body).optJSONArray("choices")?.optJSONObject(0)
        val message = choice?.optJSONObject("message")
        val text = when (val c = message?.opt("content")) {
            is String -> c
            is JSONArray -> list(c).joinToString("") { it.optString("text") }
            else -> ""
        }
        return text.orFail(choice?.optString("finish_reason").orEmpty())
    }

    private fun messages(turns: List<AiTurn>, system: String? = null) = JSONArray().apply {
        system?.let { put(JSONObject().put("role", "system").put("content", it)) }
        turns.forEach { put(JSONObject().put("role", if (it.user) "user" else "assistant").put("content", content(it))) }
    }

    private fun content(turn: AiTurn): Any {
        if (turn.photos.isEmpty()) return turn.text
        return JSONArray().apply {
            turn.photos.forEach {
                put(JSONObject().put("type", "text").put("text", it.label))
                put(
                    if (config.provider.wire == Wire.ANTHROPIC) {
                        JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", it.jpeg))
                    } else {
                        JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + it.jpeg))
                    },
                )
            }
            put(JSONObject().put("type", "text").put("text", turn.text))
        }
    }

    private fun String.orFail(why: String) = ifBlank { throw AiException(AiException.Reason.ANSWER, why) }

    private fun list(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    /** GETs [url], or POSTs [body] to it. Cancelling the coroutine closes the connection. */
    internal suspend fun request(url: String, body: JSONObject? = null): JSONObject = suspendCancellableCoroutine { waiting ->
        val connection = URL(url).openConnection() as HttpURLConnection
        waiting.invokeOnCancellation { thread { runCatching { connection.disconnect() } } }
        thread(name = "capcraft-ai") {
            val result = runCatching { exchange(connection, body) }
            if (waiting.isActive) result.fold({ waiting.resume(it) }, { waiting.resumeWithException(it) })
        }
    }

    private fun exchange(c: HttpURLConnection, body: JSONObject?): JSONObject {
        try {
            c.connectTimeout = 15_000
            // an animation's script is a long answer
            c.readTimeout = 240_000
            // a redirect would carry the key to another address
            c.instanceFollowRedirects = false
            c.setRequestProperty("Accept", "application/json")
            if (config.key.isNotBlank()) {
                val key = config.key.trim()
                when (config.provider.wire) {
                    Wire.GEMINI -> c.setRequestProperty("x-goog-api-key", key)
                    Wire.ANTHROPIC -> c.setRequestProperty("x-api-key", key)
                    Wire.OPENAI -> c.setRequestProperty("Authorization", "Bearer $key")
                }
            }
            if (config.provider.wire == Wire.ANTHROPIC) c.setRequestProperty("anthropic-version", "2023-06-01")
            if (config.provider == AiProvider.OPENROUTER) c.setRequestProperty("X-Title", "CapCraft")
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code !in 200..299) throw failure(code, text)
            val json = runCatching { JSONObject(text) }.getOrNull() ?: throw AiException(AiException.Reason.SERVICE, "HTTP $code")
            // OpenRouter can answer 200 with an error inside
            json.optJSONObject("error")?.let { throw failure(it.optInt("code", 500), text) }
            return json
        } catch (e: SocketTimeoutException) {
            throw AiException(AiException.Reason.TIMEOUT)
        } catch (e: IOException) {
            throw AiException(AiException.Reason.NETWORK, e.message.orEmpty())
        } finally {
            c.disconnect()
        }
    }

    companion object {
        /** The model chosen for each service, for as long as the app runs. */
        private val chosen = HashMap<AiProvider, String>()

        internal fun failure(code: Int, text: String): AiException {
            val json = runCatching { JSONObject(text) }.getOrNull()
            val detail = (json?.optJSONObject("error")?.optString("message") ?: json?.optString("error") ?: "").take(200)
            val reason = when {
                code == 401 || code == 403 || "api key not valid" in detail.lowercase() -> AiException.Reason.KEY
                code == 402 || "credit balance" in detail.lowercase() || "insufficient_quota" in text -> AiException.Reason.CREDIT
                code == 429 -> AiException.Reason.LIMIT
                code == 404 || ("model" in detail.lowercase() && code == 400) -> AiException.Reason.MODEL
                else -> AiException.Reason.SERVICE
            }
            return AiException(reason, detail.ifBlank { "HTTP $code" })
        }
    }
}
