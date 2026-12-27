package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray

/** A sound of an animation, and the second it starts at. */
data class AiSound(val file: File, val at: Double)

private fun stem(path: String) = path.substringBeforeLast('.')
internal fun musicOf(video: File) = File(stem(video.path) + ".wav")
internal fun linesOf(video: File) = File(stem(video.path) + ".voice.json")

/** Whether the file at [path] is the music, or a line of the voice, of the animation at [film]. */
fun soundsWith(path: String, film: String): Boolean =
    isMotion(film) && path.endsWith(".wav") && stem(path).let { it == stem(film) || it.startsWith(stem(film) + "-voice-") }

/** What the film left beside it to be said: the second, and the words. */
internal fun readLines(json: String): List<Pair<Double, String>> = runCatching {
    JSONArray(json).let { a -> (0 until minOf(12, a.length())).map { a.getJSONObject(it) } }
        .map { it.getDouble("at").coerceAtLeast(0.0) to it.getString("text").trim().take(400) }.filter { it.second.isNotEmpty() }
}.getOrDefault(emptyList())

/** The sounds of [film], its voice said here by the phone itself; false when it has no voice for the lines there are. */
suspend fun soundsOf(context: Context, film: File): Pair<List<AiSound>, Boolean> {
    val all = mutableListOf<AiSound>()
    musicOf(film).takeIf { it.exists() }?.let { all += AiSound(it, 0.0) }
    val lines = linesOf(film)
    val said = withContext(Dispatchers.IO) { runCatching { readLines(lines.readText()) }.getOrDefault(emptyList()).also { lines.delete() } }
    if (said.isEmpty()) return all to true
    val spoken = runCatching { withTimeoutOrNull(90_000) { speak(context, said.map { it.second }) { n -> File(stem(film.path) + "-voice-${n + 1}.wav") } } }.getOrNull().orEmpty()
    spoken.forEachIndexed { i, file -> all += AiSound(file, said[i].first) }
    return all to (spoken.size == said.size)
}

/** Says each line into a file of its own; those that worked, up to the first that did not. */
private suspend fun speak(context: Context, lines: List<String>, file: (Int) -> File): List<File> = withContext(Dispatchers.Main) {
    val ready = CompletableDeferred<Boolean>()
    val voice = TextToSpeech(context.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }
    try {
        if (!ready.await()) return@withContext emptyList()
        // the phone's own language, and French or English when it cannot be spoken: Malagasy has no voice on most
        listOf(Locale.getDefault(), if (AiText.french) Locale.FRANCE else Locale.US, Locale.FRANCE)
            .firstOrNull { voice.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }?.let { voice.language = it } ?: return@withContext emptyList()
        val waiting = lines.map { CompletableDeferred<Boolean>() }
        voice.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun tell(id: String?, good: Boolean) { id?.toIntOrNull()?.let { waiting.getOrNull(it)?.complete(good) } }
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = tell(id, true)
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = tell(id, false)
            override fun onError(id: String?, code: Int) = tell(id, false)
        })
        val files = mutableListOf<File>()
        for ((n, line) in lines.withIndex()) {
            val to = file(n)
            if (voice.synthesizeToFile(line, null, to, "$n") != TextToSpeech.SUCCESS || !waiting[n].await() || to.length() < 1000) { to.delete(); break }
            files += to
        }
        files
    } finally {
        voice.shutdown()
    }
}
