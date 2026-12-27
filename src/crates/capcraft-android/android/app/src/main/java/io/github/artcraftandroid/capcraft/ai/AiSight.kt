package io.github.artcraftandroid.capcraft.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject

/** A photo as the service is shown it: what the words call it, and a small JPEG in base64. */
data class AiShown(val label: String, val jpeg: String)

/** The most photos sent with one request. */
const val MOST_SHOWN = 6

/** A picture of any kind the phone opens, upright, as a JPEG whose longer side is [longest] at most. */
fun smallJpeg(file: File, longest: Int): ByteArray? = runCatching {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val long = maxOf(info.size.width, info.size.height)
        if (long > longest) {
            fun side(s: Int) = (s.toLong() * longest / long).toInt().coerceAtLeast(1)
            decoder.setTargetSize(side(info.size.width), side(info.size.height))
        }
    }
    // what is see-through is shown on white, not on black
    val flat = if (!bitmap.hasAlpha()) bitmap else Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
    }
    ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
}.getOrNull()

/** The photo at [path] to show the service, or null when it does not open. */
fun showPhoto(label: String, path: String): AiShown? =
    smallJpeg(File(path), 900)?.let { AiShown(label, Base64.encodeToString(it, Base64.NO_WRAP)) }

private const val LOOK = "You check one step of a photo series made for an advert. You are shown the user's own photo or the step before, then the new picture, and told what the new one had to show. Answer with ONE JSON object and nothing else: {\"ok\": true or false, \"why\": \"...\"}. ok is false only for what would spoil the film: another product or colour, a very different framing or place, the moment asked for not there, or text added. Small differences are fine. why, when ok is false: one short sentence in the language of the request, saying what to change."

/** What is wrong with a picture just made, if anything is: a service that cannot tell finds nothing. */
suspend fun whatIsWrong(client: AiClient, shot: AiShot, before: String?, now: String): String? {
    val photos = listOfNotNull(before?.let { showPhoto("before", it) }, showPhoto("new", now) ?: return null)
    return readLook(client.ask(LOOK, listOf(AiTurn(true, "What the new picture had to show:\n${shot.name}\n${shot.prompt}", photos))))
}

internal fun readLook(answer: String): String? = runCatching {
    val o = JSONObject(answer.substring(answer.indexOf('{'), answer.lastIndexOf('}') + 1))
    o.optString("why").trim().take(240).takeIf { o.has("ok") && !o.getBoolean("ok") && it.isNotEmpty() }
}.getOrNull()
