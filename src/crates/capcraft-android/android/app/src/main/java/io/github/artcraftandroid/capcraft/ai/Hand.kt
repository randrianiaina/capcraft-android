package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** One photo to have made in Gemini: its words, and which of the phone's pictures are not it. */
data class HandTask(val prompt: String, val since: Long, val taken: Set<Long>)

/** Something on the screen that can be pressed: its id, its words, and where it is. */
data class Spot(val id: String, val label: String, val kind: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun holds(x: Int, y: Int) = x in left until right && y in top until bottom
    val area get() = (right - left).toLong() * (bottom - top)
}

/** How a button is known again: never by where it is alone, unless it has no name at all. */
data class Sign(val id: String, val label: String, val kind: String, val x: Float, val y: Float) {
    val named get() = id.isNotEmpty() || label.isNotEmpty()

    fun toJson(): JSONObject = JSONObject().put("id", id).put("label", label).put("kind", kind).put("x", x.toDouble()).put("y", y.toDouble())

    companion object {
        fun of(spot: Spot, width: Int, height: Int) =
            Sign(spot.id, spot.label, spot.kind, (spot.left + spot.right) / 2f / maxOf(1, width), (spot.top + spot.bottom) / 2f / maxOf(1, height))

        fun of(o: JSONObject) = Sign(o.getString("id"), o.getString("label"), o.getString("kind"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat())
    }
}

/** The button of [sign] among [spots], the lowest one when a conversation shows it more than once. */
fun find(sign: Sign, spots: List<Spot>, width: Int, height: Int): Spot? {
    if (!sign.named) {
        val x = (sign.x * width).toInt()
        val y = (sign.y * height).toInt()
        return spots.filter { it.holds(x, y) && it.kind == sign.kind && it.id.isEmpty() && it.label.isEmpty() }.minByOrNull { it.area }
    }
    // a button that has both must have both: an id alone can serve a whole row of them
    return spots.filter {
        (sign.id.isEmpty() || it.id == sign.id) && (sign.label.isEmpty() || it.label.equals(sign.label, ignoreCase = true))
    }.maxByOrNull { it.bottom }
}

/** What the buttons are called, for a first guess: the whole name and nothing else. */
private val SEND = setOf("envoyer", "envoyer le message", "envoyer la requête", "soumettre", "send", "send message", "submit")
private val SAVE = setOf(
    "télécharger", "télécharger l'image", "télécharger l'image en taille réelle", "enregistrer l'image",
    "download", "download image", "download full size image", "download full-sized image", "save image",
)

private fun named(names: Set<String>, spots: List<Spot>) = spots.filter { it.label.lowercase().replace('’', '\'').trim() in names }.maxByOrNull { it.bottom }

fun guessSend(spots: List<Spot>) = named(SEND, spots)
fun guessSave(spots: List<Spot>) = named(SAVE, spots)

/** The button at a point the user touched: the smallest that holds it. */
fun spotAt(spots: List<Spot>, x: Int, y: Int) = spots.filter { it.holds(x, y) }.minByOrNull { it.area }

fun signsToJson(signs: List<Sign>) = JSONArray(signs.map { it.toJson() }).toString()
fun signsOf(json: String?): List<Sign> =
    runCatching { JSONArray(json).let { a -> (0 until a.length()).map { Sign.of(a.getJSONObject(it)) } } }.getOrDefault(emptyList())

/**
 * What the app and the helper know of each other: whether it is wanted and on, the photo it is at, and
 * how that went. The helper itself is [GeminiHand].
 */
object Hand {
    /** What it is at, or why it stopped, for the panel. */
    var said by mutableStateOf("")
        internal set
    var connected by mutableStateOf(false)
        internal set
    private var changes by mutableIntStateOf(0)
    internal var service: GeminiHand? = null
    private var done = false

    private fun prefs(context: Context) = context.getSharedPreferences("hand", Context.MODE_PRIVATE)

    /** Whether the user asked for it, in the app. */
    fun wanted(context: Context): Boolean = changes.let { prefs(context).getBoolean("wanted", false) }

    fun want(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("wanted", on).apply()
        said = ""
        changes++
    }

    /** Whether it can work: asked for, and turned on in the phone's settings. */
    fun on(context: Context) = wanted(context) && service != null

    fun openSettings(context: Context) {
        runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** The buttons it was shown, by what they are for. */
    internal fun signs(context: Context, what: String) = signsOf(prefs(context).getString(what, null))
    internal fun learn(context: Context, what: String, signs: List<Sign>) {
        prefs(context).edit().putString(what, signsToJson(signs)).apply()
        changes++
    }

    fun taught(context: Context) = changes.let { signs(context, "send").isNotEmpty() || signs(context, "save").isNotEmpty() }
    fun forget(context: Context) {
        prefs(context).edit().remove("send").remove("save").apply()
        changes++
    }

    fun begin(task: HandTask) {
        done = false
        service?.begin(task)
    }

    /** Stops it where it is. */
    fun over() {
        done = false
        service?.halt()
    }

    internal fun finished() { done = true }

    /** Whether it just had a photo made, told once. */
    fun takeDone(): Boolean = done.also { done = false }
}
