package io.github.artcraftandroid.capcraft.ai

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** A photo an animation may draw. */
data class AiPicture(val name: String, val path: String, val width: Int, val height: Int)

/** What an animation is of. */
data class AiBrief(
    val words: String,
    val width: Int,
    val height: Int,
    val seconds: Double,
    val pictures: List<AiPicture> = emptyList(),
    /** The script to change, rather than a new one to write. */
    val script: String? = null,
) {
    /** Whether its script is filmed as it is, nothing asked of a service: a template's. */
    val ready get() = words.isEmpty() && script != null
}

/** An animation to make, and the clips it takes the place of. */
data class AiMotion(val brief: AiBrief, val replaces: List<String> = emptyList())

/** The script the service wrote, and what to call it. */
data class AiScript(val name: String, val code: String)

/** Why an animation was not filmed. */
class AiHalt(val reason: Reason, val detail: String = "") : Exception("$reason $detail".trim()) {
    enum class Reason {
        /** The script does not run: the service can correct it. */
        SCRIPT,
        /** A photo does not open. */
        PICTURE,
        /** Android's WebView is missing, switched off or too old. */
        WEBVIEW,
        /** The phone's video encoder, or its memory, gave up. */
        PHONE,
    }
}

/** Frames a second. */
const val MOTION_FPS = 30
/** The longest animation, seconds: a phone draws each frame of it. */
const val MOTION_LONGEST = 60.0
/** How many times a script that does not run goes back to the service. */
private const val CORRECTIONS = 2

/** What the service is told, after the instructions; [failed] is a script of its that did not run, and why. */
fun motionTurns(brief: AiBrief, failed: Pair<AiScript, String>? = null, shown: List<AiShown> = emptyList()): List<AiTurn> {
    val photos = JSONArray(
        brief.pictures.mapIndexed { i, p -> JSONObject().put("number", i).put("name", p.name).put("width", p.width).put("height", p.height) },
    )
    val asked = buildString {
        append("Frame: ${brief.width} x ${brief.height}\nLength: ${brief.seconds} seconds\n")
        append("Photos: ${if (brief.pictures.isEmpty()) "none, do not call k.photo" else photos}\n")
        brief.script?.let { append("\nThe script as it is now:\n$it\n\nChange it as asked, keep the rest as it is, and answer with the whole new script.\n") }
        append("\nWhat is asked:\n${brief.words}")
    }
    val turns = mutableListOf(AiTurn(true, asked, shown))
    failed?.let { (script, why) ->
        turns += AiTurn(false, JSONObject().put("name", script.name).put("script", script.code).toString())
        turns += AiTurn(true, "It does not run: $why\nCorrect it and answer with the whole JSON object again.")
    }
    return turns
}

/** Reads the service's answer: the object asked for, or a fenced block of code. */
fun readScript(answer: String): AiScript {
    val text = answer.substringAfterLast("</think>")
    val from = text.indexOf('{')
    val to = text.lastIndexOf('}')
    val json = if (from in 0 until to) runCatching { JSONObject(text.substring(from, to + 1)) }.getOrNull() else null
    var code = json?.takeIf { it.has("script") }?.optString("script") ?: text
    if ("```" in code) code = code.substringAfter("```").substringAfter('\n').substringBefore("```")
    if ("draw" !in code) throw AiException(AiException.Reason.ANSWER)
    return AiScript(json?.optString("name").orEmpty().trim().take(60), code.trim())
}

/** Writes the script with [ask] and films it with [film]; one that does not run is told to the service, which corrects it. */
suspend fun makeMotion(
    brief: AiBrief,
    ask: suspend (List<AiTurn>) -> String,
    shown: List<AiShown> = emptyList(),
    film: suspend (AiScript) -> Unit,
): AiScript {
    if (brief.ready) return AiScript("", brief.script.orEmpty()).also { film(it) }
    var script = readScript(ask(motionTurns(brief, shown = shown)))
    var left = CORRECTIONS
    while (true) {
        try {
            film(script)
            return script
        } catch (e: AiHalt) {
            if (e.reason != AiHalt.Reason.SCRIPT || left-- == 0) throw e
            script = readScript(ask(motionTurns(brief, script to e.detail, shown)))
        }
    }
}

/** What is kept beside an animation's video, to change it later. */
private fun beside(video: File) = File(video.path.removeSuffix(".mp4") + ".json")

private val MADE = Regex("""animation-\d+\.mp4""")

/** The file of a new animation in [folder]. */
fun motionFile(folder: File) = File(folder, "animation-${System.currentTimeMillis()}.mp4")

/** Whether the media file at [path] is one of the animations made here. */
fun isMotion(path: String) = MADE.matches(path.substringAfterLast('/'))

/** Keeps what [video] was made from beside it. */
fun keepMotion(video: File, brief: AiBrief, script: AiScript) {
    val photos = JSONArray(brief.pictures.map { JSONObject().put("name", it.name).put("path", it.path).put("width", it.width).put("height", it.height) })
    beside(video).writeText(JSONObject().put("name", script.name).put("script", script.code).put("seconds", brief.seconds).put("pictures", photos).toString())
}

/** What the video at [path] was made from, its words and its frame left to fill in; null for any other video. */
fun keptMotion(path: String): AiBrief? {
    if (!isMotion(path)) return null
    val video = File(path)
    return runCatching {
        val json = JSONObject(beside(video).readText())
        val photos = json.getJSONArray("pictures")
        AiBrief(
            words = "", width = 0, height = 0, seconds = json.getDouble("seconds"),
            pictures = (0 until photos.length()).map { photos.getJSONObject(it) }.map { p ->
                // a project copied or moved has its photos beside the video still
                val at = File(p.getString("path")).let { if (it.exists()) it else File(video.parentFile, it.name) }
                AiPicture(p.optString("name"), at.path, p.optInt("width"), p.optInt("height"))
            },
            script = json.getString("script"),
        )
    }.getOrNull()
}

/** The largest animation for a [width] by [height] frame: Full HD at most, even sides. */
fun motionSize(width: Int, height: Int, shorter: Int = 1080): Pair<Int, Int> {
    val shrink = minOf(1.0, shorter.toDouble() / minOf(width, height))
    fun side(s: Int) = Math.round(s * shrink / 2).toInt() * 2
    return side(width) to side(height)
}
