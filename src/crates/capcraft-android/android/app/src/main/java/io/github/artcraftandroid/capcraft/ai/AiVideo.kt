package io.github.artcraftandroid.capcraft.ai

import android.util.Base64
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A realistic video to have made by a model: what happens in it, how long, and the picture it starts from. */
data class AiFilmAsk(val prompt: String, val seconds: Int, val first: String?, val motion: AiMotion)

/** A model that can film it, and for how many dollars a second. */
data class AiOffer(val model: String, val name: String, val rate: Double)

/** The models offered, cheapest first: each films from a first picture. */
private val FILMERS = listOf("google/veo-3.1-lite" to "Veo 3.1 Lite", "google/veo-3.1-fast" to "Veo 3.1 Fast")

/** The nearest length that can be filmed, not shorter when there is one. */
fun filmLength(seconds: Double) = listOf(4, 6, 8).firstOrNull { it >= seconds - 0.5 } ?: 8

/** Today's prices out of the service's list; a model whose price is not known is not offered. */
fun offersOf(models: JSONObject): List<AiOffer> {
    val all = models.optJSONArray("data") ?: return emptyList()
    return FILMERS.mapNotNull { (id, name) ->
        val prices = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.firstOrNull { it.optString("id") == id }?.optJSONObject("pricing_skus")
        listOf("duration_seconds_without_audio_720p", "duration_seconds_without_audio")
            .firstNotNullOfOrNull { prices?.optString(it)?.toDoubleOrNull()?.takeIf { rate -> rate > 0 } }?.let { AiOffer(id, name, it) }
    }
}

/**
 * Realistic videos through OpenRouter, with the user's own key. They are paid for by the second, so
 * one is only ever started by the user pressing its price; once sent, the way back to it is kept in
 * [folder] until it is here.
 */
class AiVideo(private val config: AiConfig, private val folder: File) {
    private val client = AiClient(config)
    private val base = baseAddress(config.base) ?: throw AiException(AiException.Reason.ADDRESS, config.base)
    private val host = URL(base).let { "${it.protocol}://${it.authority}" }
    private val pending = File(folder, "video-pending.json")

    suspend fun offers(): List<AiOffer> = offersOf(client.request("$base/videos/models")).ifEmpty { throw AiException(AiException.Reason.MODEL) }

    /** Sends the video, and waits for it: a new file of [folder]. */
    suspend fun make(offer: AiOffer, ask: AiFilmAsk): File {
        val body = JSONObject().put("model", offer.model).put("prompt", ask.prompt).put("duration", ask.seconds).put("resolution", "720p")
            .put("aspect_ratio", if (ask.motion.brief.width > ask.motion.brief.height) "16:9" else "9:16").put("generate_audio", false)
        ask.first?.let { path ->
            val jpeg = withContext(Dispatchers.IO) { smallJpeg(File(path), 1600) } ?: throw AiHalt(AiHalt.Reason.PICTURE, path.substringAfterLast('/'))
            val url = "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)
            body.put("frame_images", JSONArray().put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)).put("frame_type", "first_frame")))
        }
        val id = client.request("$base/videos", body).optString("id")
        if (!id.matches(Regex("[A-Za-z0-9_-]+"))) throw AiException(AiException.Reason.ANSWER)
        withContext(Dispatchers.IO) { pending.writeText(id) }
        return fetch(id)
    }

    /** The video paid for and not here yet, if there is one. */
    fun waiting(): String? = runCatching { pending.readText().trim() }.getOrNull()?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }

    suspend fun fetch(id: String): File {
        var missed = 0
        repeat(150) {
            val now = try {
                client.request("$base/videos/$id")
            } catch (e: AiException) {
                // the network can be gone for a moment; the video is still there
                if (e.reason != AiException.Reason.NETWORK && e.reason != AiException.Reason.TIMEOUT || ++missed > 8) throw e
                JSONObject()
            }
            when (now.optString("status")) {
                "completed" -> {
                    val at = now.optJSONArray("unsigned_urls")?.optString(0).orEmpty()
                    val url = if (at.startsWith("/")) host + at else at
                    if (!url.startsWith("$host/")) throw AiException(AiException.Reason.ANSWER)
                    val file = File(folder, "video-ia-${System.currentTimeMillis()}.mp4")
                    withContext(Dispatchers.IO) { download(url, file); pending.delete() }
                    return file
                }
                "failed", "cancelled", "expired" -> {
                    withContext(Dispatchers.IO) { pending.delete() }
                    throw AiException(AiException.Reason.SERVICE, (now.optJSONObject("error")?.optString("message") ?: now.optString("error")).take(300))
                }
            }
            delay(8_000)
        }
        throw AiException(AiException.Reason.TIMEOUT)
    }

    /** The key goes to the service's own host only; the file itself can be elsewhere. */
    private fun download(url: String, to: File, key: Boolean = true) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = !key
            if (key) c.setRequestProperty("Authorization", "Bearer ${config.key.trim()}")
            val code = c.responseCode
            val elsewhere = c.getHeaderField("Location")
            if (key && code in 300..399 && elsewhere?.startsWith("https://") == true) return download(elsewhere, to, key = false)
            if (code !in 200..299) throw AiException(AiException.Reason.SERVICE, "HTTP $code")
            val part = File(to.path + ".part")
            c.inputStream.use { from -> part.outputStream().use { from.copyTo(it) } }
            if (!part.renameTo(to)) throw AiException(AiException.Reason.SERVICE)
        } catch (e: java.io.IOException) {
            throw AiException(AiException.Reason.NETWORK, e.message.orEmpty())
        } finally {
            c.disconnect()
        }
    }
}
