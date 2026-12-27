package io.github.artcraftandroid.capcraft.ai

import io.github.artcraftandroid.capcraft.core.ClipView
import io.github.artcraftandroid.capcraft.core.MobileSessionInterface
import io.github.artcraftandroid.capcraft.core.PackageInfo
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.core.TimelineView
import java.io.File
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** What the service answered: a sentence for the user, and the edits to make. */
data class AiPlan(val reply: String, val actions: List<JSONObject>)

/** The most edits one answer may make. */
private const val MOST = 200

/** Reads an answer: the JSON asked for, whatever a model wrapped it in, or plain words with no edits. */
fun readPlan(answer: String): AiPlan {
    val text = answer.replace(Regex("(?s)<think>.*?</think>"), "").trim()
    val from = text.indexOf('{')
    val to = text.lastIndexOf('}')
    val json = if (from in 0 until to) runCatching { JSONObject(text.substring(from, to + 1)) }.getOrNull() else null
    if (json == null || !(json.has("reply") || json.has("actions"))) {
        // broken JSON is no answer to show; words are
        if (from >= 0) throw AiException(AiException.Reason.ANSWER)
        return AiPlan(text.take(1000), emptyList())
    }
    val a = json.optJSONArray("actions") ?: JSONArray()
    return AiPlan(json.optString("reply").take(8000), (0 until minOf(a.length(), MOST)).mapNotNull { a.optJSONObject(it) })
}

/** Something the editor does, rather than the engine, once the edits are made. */
sealed interface AiUi {
    data class Seek(val us: Long) : AiUi
    data object Play : AiUi
    data object Pause : AiUi
    data class Tool(val name: String) : AiUi
    data class Export(val resolution: Int?, val fps: Int?) : AiUi
}

/** One edit made, or refused with [error]. */
data class AiStep(val op: String, val error: String? = null)

/** An action that cannot be done as asked, with why. */
private class Refused(message: String) : Exception(message)

/**
 * Makes a plan's edits on the engine, one after another, each checked against the timeline as it then
 * is. An edit that cannot be made is noted and the rest go on. Runs on the engine's thread.
 */
class AiRunner(
    private val session: MobileSessionInterface,
    private val catalog: AiCatalog,
    var view: TimelineView,
    private var playhead: Long,
    var selected: String?,
    /** The file of one of the app's sound effects, made when it is not there yet. */
    private val sound: (String) -> File?,
    /** Lays a frame of a new shape. */
    private val frame: (Int, Int) -> Pair<Int, Int>,
) {
    /** What is left for the editor to do, in order. */
    val ui = mutableListOf<AiUi>()
    /** The animations to make, once the edits are made. */
    val motions = mutableListOf<AiMotion>()
    /** The photos to have made first. */
    var wanted: AiWanted? = null
        private set
    /** A realistic video, whose price the user has to press. */
    var priced: AiFilmAsk? = null
        private set
    private val named = HashMap<String, String>()
    /** The clips made to cover the frame, to cover the next one too. */
    private val covering = HashSet<String>()

    fun run(actions: List<JSONObject>): List<AiStep> = actions.map { a ->
        val op = a.optString("op")
        val failed = runCatching { act(op, a) }.exceptionOrNull()
        AiStep(op, failed?.let { it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName })
    }

    private fun act(op: String, a: JSONObject) {
        when (op) {
            "split" -> split(a)
            "delete" -> {
                done(session.delete(clips(a, needed = true).map { it.id }))
                if (selected != null && clip(selected!!) == null) selected = null
            }
            "cutRange" -> {
                val from = us(a, "start")
                val to = us(a, "end").coerceAtMost(mainEnd())
                if (to <= from) refuse(AiText.t("nothing between ${from / 1e6} and ${to / 1e6} s", "rien entre ${from / 1e6} et ${to / 1e6} s"))
                done(session.cutRange(from, to))
            }
            "trim" -> each(a, ::trim, a)
            "move" -> {
                val c = one(a)
                if (!main(c)) refuse(AiText.t("${c.id} is not on the main track", "ce clip n'est pas sur la piste principale"))
                done(session.reorderMain(c.id, (number(a, "position").roundToInt() - 1).coerceAtLeast(0).toUInt()))
            }
            "moveTo" -> {
                val c = one(a)
                if (main(c)) refuse(AiText.t("main clips are moved by position", "les clips principaux se déplacent par leur position"))
                done(session.moveClip(c.id, "", us(a, "start")))
            }
            "duplicate" -> made(a, session.duplicate(one(a).id))
            "speed" -> {
                val speed = number(a, "speed")
                if (speed <= 0) refuse(AiText.t("speed must be over 0", "la vitesse doit dépasser 0"))
                clips(a).filter { it.kind == "video" || it.kind == "audio" }.ifEmpty { refuse(AiText.t("no video or sound there", "ni vidéo ni son à cet endroit")) }.forEach { c ->
                    command(JSONObject().put("op", "setClipSpeed").put("clipId", c.id).put("speed", speed.coerceIn(0.1, 16.0)).put("ripple", main(c)))
                }
            }
            "reverse" -> clips(a).forEach { done(session.reverse(it.id)) }
            "freeze" -> {
                val at = if (a.has("at")) us(a, "at") else playhead
                val c = if (a.has("clip")) one(a) else mainAt(at)
                made(a, session.freeze(c.id, at))
            }
            "volume" -> patch(a) { JSONObject().put("volume", number(a, "volume").coerceIn(0.0, 10.0)).put("muted", false) }
            "mute" -> patch(a) { JSONObject().put("muted", flag(a, "on")) }
            "fade" -> patch(a) {
                JSONObject().apply {
                    optional(a, "in")?.let { put("fadeIn", it.coerceAtLeast(0.0)) }
                    optional(a, "out")?.let { put("fadeOut", it.coerceAtLeast(0.0)) }
                    if (length() == 0) refuse(AiText.t("no length given", "aucune durée donnée"))
                }
            }
            "extractAudio" -> made(a, session.extractAudio(one(a).id))
            "matchLoudness" -> clips(a).forEach { done(session.matchLoudness(it.id, flag(a, "on"))) }
            "denoise" -> chain(a, "filters", setOf("concat.denoise"), if (flag(a, "on")) link("concat.denoise") else null, first = true)
            "enhanceVoice" -> chain(a, "filters", setOf("concat.enhance-voice"), if (flag(a, "on")) link("concat.enhance-voice") else null, first = true)
            "voiceEffect" -> chain(a, "filters", catalog.voices.ids(), choice(a, catalog.voices)?.let { link(it.id) })
            "removeSilences" -> done(session.removePauses(((optional(a, "min") ?: 0.6).coerceIn(0.2, 60.0) * 1e6).toLong(), emptyList()).view)
            "filter" -> chain(a, "videoEffects", catalog.filters.ids(), choice(a, catalog.filters)?.let { p -> link(p.id, strength(p, optional(a, "intensity"))) })
            "effect" -> chain(a, "videoEffects", catalog.effects.ids(), choice(a, catalog.effects)?.let { link(it.id) })
            "layer" -> {
                val p = choice(a, catalog.filters + catalog.effects) ?: refuse(AiText.t("no look given", "aucun effet donné"))
                made(a, session.addLayer(p.id, p.name, us(a, "start"), length(a)))
                optional(a, "intensity")?.let { v ->
                    command(JSONObject().put("op", "updateClip").put("clipId", view.createdId).put("patch", JSONObject().put("opacity", (v / 100).coerceIn(0.0, 1.0))))
                }
            }
            "adjust" -> adjust(a)
            "transition" -> transition(a)
            "animate" -> animate(a)
            "transform" -> clips(a).forEach { c -> place(c.id, a) }
            "frame" -> clips(a).forEach { c ->
                val fit = a.optString("fit")
                if (fit != "fill" && fit != "fit") refuse(AiText.t("fit or fill", "adapter ou remplir"))
                reframe(c, fit == "fill")
            }
            "flip" -> {
                val key = if (a.optString("axis").startsWith("v")) "flipV" else "flipH"
                patch(a) { c -> JSONObject().put(key, !JSONObject(c.json).optBoolean(key, false)) }
            }
            "opacity" -> patch(a) { JSONObject().put("opacity", number(a, "opacity").coerceIn(0.0, 1.0)) }
            "text" -> {
                val content = a.optString("content").ifBlank { refuse(AiText.t("no words", "aucun texte")) }
                val style = style(a, JSONObject().put("content", content.take(2000)))
                made(a, session.addText(us(a, "start"), length(a), style.toString()))
                val id = view.createdId
                if (a.has("x") || a.has("y")) place(id, JSONObject().putOpt("x", a.opt("x")).putOpt("y", a.opt("y")))
            }
            "editText" -> clips(a).forEach { c ->
                val old = JSONObject(c.json).optJSONObject("text") ?: refuse(AiText.t("${c.id} is not a text", "ce clip n'est pas un texte"))
                if (a.optString("content").isNotBlank()) old.put("content", a.getString("content").take(2000))
                // words of a new length no longer line up with looks given to some of the old ones
                if (a.has("content")) old.remove("runs")
                command(JSONObject().put("op", "updateClip").put("clipId", c.id).put("patch", JSONObject().put("text", style(a, old))))
                if (a.has("x") || a.has("y")) place(c.id, JSONObject().putOpt("x", a.opt("x")).putOpt("y", a.opt("y")))
            }
            "captions" -> done(session.enterCaptions(a.optString("text").ifBlank { refuse(AiText.t("no words", "aucun texte")) }, if (a.has("at")) us(a, "at") else playhead))
            "sound" -> {
                val wanted = a.optString("name")
                val name = catalog.sounds.firstOrNull { it.equals(wanted, ignoreCase = true) } ?: refuse(AiText.t("no sound named $wanted", "aucun son nommé $wanted"))
                val file = sound(name) ?: refuse(AiText.t("could not make that sound", "ce son n'a pas pu être créé"))
                made(a, session.addAudio(session.importSound(file.absolutePath).id, if (a.has("at")) us(a, "at") else playhead))
                command(JSONObject().put("op", "updateClip").put("clipId", view.createdId).put("patch", JSONObject().put("name", name)))
            }
            "ratio" -> {
                val (w, h) = Regex("""(\d{1,3})\s*[:/x]\s*(\d{1,3})""").matchEntire(a.optString("ratio").trim())?.destructured
                    ?.let { (w, h) -> w.toInt() to h.toInt() } ?: refuse(AiText.t("not a ratio", "format impossible"))
                if (w == 0 || h == 0 || w > 4 * h || h > 4 * w) refuse(AiText.t("not a ratio", "format impossible"))
                val (fw, fh) = frame(w, h)
                val pictures = view.rows.flatMap { it.clips }.filter { it.kind == "video" || it.kind == "image" }
                val filled = pictures.filter { it.id in covering || framed(it) > 1.005 }.map { it.id }
                // shown whole and back, which takes the old frame's size out of a zoom before the new one's goes in
                filled.forEach { id -> clip(id)?.let { reframe(it, false) } }
                done(session.setCanvas(fw.toUInt(), fh.toUInt()))
                filled.forEach { id -> clip(id)?.let { reframe(it, true) } }
            }
            "background" -> done(
                session.setBackground(
                    when (a.optString("kind")) {
                        "blur" -> JSONObject().put("kind", "blur").put("level", (optional(a, "level") ?: 2.0).roundToInt().coerceIn(1, 4)).toString()
                        "color" -> JSONObject().put("kind", "color").put("color", colour(a, "color") ?: refuse(AiText.t("no colour", "aucune couleur"))).toString()
                        "none" -> ""
                        else -> refuse(AiText.t("blur, color or none", "flou, couleur ou aucun"))
                    },
                ),
            )
            // the clip keeps its id, so a name given here is a name for it
            "toOverlay" -> one(a).let { c -> done(session.toOverlay(c.id)); name(a, c.id) }
            "toMain" -> one(a).let { c -> done(session.toMain(c.id)); name(a, c.id) }
            "seek" -> { playhead = us(a, "at").coerceAtMost(view.durationUs); ui += AiUi.Seek(playhead) }
            "select" -> selected = one(a).id
            "play" -> ui += AiUi.Play
            "pause" -> ui += AiUi.Pause
            "undo" -> repeat((optional(a, "times") ?: 1.0).roundToInt().coerceIn(1, 50)) { if (view.canUndo) done(session.undo()) }
            "redo" -> repeat((optional(a, "times") ?: 1.0).roundToInt().coerceIn(1, 50)) { if (view.canRedo) done(session.redo()) }
            "motion" -> motion(a)
            "photos" -> photos(a)
            "video" -> video(a)
            "openTool" -> {
                val tool = a.optString("tool")
                if (tool !in AI_TOOLS) refuse(AiText.t("no tool named $tool", "aucun outil nommé $tool"))
                if (a.has("clip")) selected = one(a).id
                ui += AiUi.Tool(tool)
            }
            "export" -> ui += AiUi.Export(
                optional(a, "resolution")?.roundToInt()?.let { r -> listOf(480, 720, 1080, 1440, 2160).minBy { kotlin.math.abs(it - r) } },
                optional(a, "fps")?.roundToInt()?.coerceIn(24, 60),
            )
            else -> refuse(AiText.t("unknown action", "action inconnue"))
        }
    }

    // ── Animations ──

    private fun motion(a: JSONObject) {
        val words = a.optString("brief").trim().ifEmpty { refuse(AiText.t("nothing to show was said", "rien à montrer n'a été dit")) }
        if (motions.size >= 3) refuse(AiText.t("three animations at a time at most", "trois animations à la fois au plus"))
        val replaces = LinkedHashSet<String>()
        val old = if (a.has("clip") && !a.isNull("clip")) {
            val c = one(a)
            replaces += c.id
            keptMotion(c.path) ?: refuse(AiText.t("this clip is not an animation", "ce clip n'est pas une animation"))
        } else {
            null
        }
        if (a.has("replace") && !a.isNull("replace")) clips(JSONObject().put("clip", a.get("replace"))).mapTo(replaces) { it.id }
        replaces += soundsOfFilms(replaces)
        val pictures = when {
            old != null -> old.pictures
            !a.has("media") || a.isNull("media") -> emptyList()
            else -> clips(JSONObject().put("clip", a.get("media"))).filter { it.kind == "image" }.distinctBy { it.path }.take(30)
                .map { AiPicture(it.name, it.path, it.mediaWidth.toInt(), it.mediaHeight.toInt()) }
                .ifEmpty { refuse(AiText.t("no photo to use", "aucune photo à utiliser")) }
        }
        val (width, height) = motionSize(view.width.toInt(), view.height.toInt())
        val seconds = (optional(a, "duration") ?: old?.seconds ?: 8.0).coerceIn(0.5, MOTION_LONGEST)
        motions += AiMotion(AiBrief(words.take(4000), width, height, seconds, pictures, old?.script), replaces.toList())
    }

    /** The sounds made with those of [clips] that are animations: they go when the picture goes. */
    private fun soundsOfFilms(clips: Collection<String>): List<String> {
        val all = view.rows.flatMap { it.clips }
        val films = all.filter { it.id in clips && isMotion(it.path) }.map { it.path }
        return all.filter { c -> films.any { soundsWith(c.path, it) } }.map { it.id }
    }

    /** A realistic video: nothing is sent before the user has seen what it costs. */
    private fun video(a: JSONObject) {
        val prompt = a.optString("prompt").trim().take(3000).ifEmpty { refuse(AiText.t("nothing to film was said", "rien à filmer n'a été dit")) }
        val given = JSONObject().put("clip", if (a.has("media") && !a.isNull("media")) a.get("media") else "all")
        val own = runCatching { clips(given) }.getOrDefault(emptyList()).filter { it.kind == "image" }
        val later = JSONObject(a.toString()).apply { remove("media"); remove("clip"); put("brief", prompt) }
        if (!later.has("replace") && own.size == 1) later.put("replace", JSONArray(own.map { it.id }))
        motion(later)
        val made = motions.removeAt(motions.lastIndex)
        val seconds = filmLength(made.brief.seconds)
        priced = AiFilmAsk(prompt, seconds, own.firstOrNull()?.path, made.copy(brief = made.brief.copy(seconds = seconds.toDouble())))
    }

    /** Photos to have made in another app, before the animation they are for. */
    private fun photos(a: JSONObject) {
        val list = a.optJSONArray("photos") ?: JSONArray()
        val shots = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .map { AiShot(it.optString("name").trim().take(80), it.optString("prompt").trim().take(3000)) }
            .filter { it.prompt.isNotEmpty() }.take(MOST_SHOTS)
            .ifEmpty { refuse(AiText.t("no photo to make was said", "aucune photo à créer n'a été dite")) }
        val given = JSONObject().put("clip", if (a.has("media") && !a.isNull("media")) a.get("media") else "all")
        val own = runCatching { clips(given) }.getOrDefault(emptyList()).filter { it.kind == "image" }
        // the animation is checked now, and made once the photos are there
        val later = JSONObject(a.toString()).apply { remove("media"); remove("clip") }
        // their photo was only put there to show what it is of
        if (!later.has("replace") && (own.size == 1 || own.isNotEmpty() && a.has("media") && a.opt("media") != "all")) later.put("replace", JSONArray(own.map { it.id }))
        motion(later)
        wanted = AiWanted(shots, own.firstOrNull()?.path, motions.removeAt(motions.lastIndex))
    }

    /** Puts an animation's video in place of the clips it replaces, or at the end of the main track. */
    fun land(file: File, name: String, motion: AiMotion, sounds: List<AiSound> = emptyList()) {
        val there = view.rows.flatMap { it.clips }.filter { it.id in motion.replaces }
        val at = mainClips().firstOrNull { it.id in motion.replaces }?.startUs ?: view.durationUs
        val (width, height) = view.width to view.height
        done(session.addToMain(listOf(session.import(file.path).id), at))
        val made = view.createdId
        // the first clip of an empty timeline gives it its own frame
        if (view.width != width || view.height != height) done(session.setCanvas(width, height))
        if (there.isNotEmpty()) done(session.delete(there.map { it.id }))
        if (made.isNotEmpty()) {
            if (name.isNotEmpty()) command(JSONObject().put("op", "updateClip").put("clipId", made).put("patch", JSONObject().put("name", name)))
            val start = clip(made)?.startUs ?: at
            sounds.forEachIndexed { n, sound ->
                done(session.addAudio(session.importSound(sound.file.path).id, start + (sound.at * 1_000_000).toLong()))
                val called = if (sound.at == 0.0 && n == 0) AiText.t("Animation sound", "Son de l'animation") else AiText.t("Voice", "Voix") + " $n"
                if (view.createdId.isNotEmpty()) command(JSONObject().put("op", "updateClip").put("clipId", view.createdId).put("patch", JSONObject().put("name", called)))
            }
            selected = made
            clip(made)?.let { ui += AiUi.Seek(it.startUs) }
        }
    }

    // ── The edits that take more than a line ──

    private fun split(a: JSONObject) {
        val at = if (a.has("at")) us(a, "at") else playhead
        val on = if (a.has("clip")) clips(a) else listOf(mainAt(at))
        val inside = on.filter { at > it.startUs + 20_000 && at < it.startUs + it.durationUs - 20_000 }
        if (inside.isEmpty()) refuse(AiText.t("${at / 1e6} s is not inside the clip", "${at / 1e6} s n'est pas dans le clip"))
        made(a, session.split(inside.map { it.id }, at))
    }

    private fun trim(c: ClipView, a: JSONObject) {
        val head = optional(a, "cutStart") ?: 0.0
        val tail = optional(a, "cutEnd") ?: 0.0
        val length = optional(a, "duration")
        if (head == 0.0 && tail == 0.0 && length == null) refuse(AiText.t("no length given", "aucune durée donnée"))
        if (head < 0 || tail < 0 || (length != null && length < 0.05)) refuse(AiText.t("not a length", "durée impossible"))
        if (((head + tail) * 1e6) >= c.durationUs) refuse(AiText.t("the clip is only ${c.durationUs / 1e6} s long", "le clip ne dure que ${c.durationUs / 1e6} s"))
        if (head > 0) done(session.trim(c.id, true, (head * 1e6).toLong()))
        if (tail > 0) done(session.trim(c.id, false, -(tail * 1e6).toLong()))
        if (length != null) {
            val delta = (length * 1e6).toLong() - (clip(c.id) ?: refuse(AiText.t("the clip is gone", "le clip n'existe plus"))).durationUs
            if (delta != 0L) done(session.trim(c.id, false, delta))
        }
    }

    private fun adjust(a: JSONObject) {
        val knobs = catalog.adjust?.params.orEmpty().filter { it.max > it.min && it.max < 1e6 && a.has(it.key) }
        if (knobs.isEmpty()) refuse(AiText.t("nothing to adjust", "rien à régler"))
        clips(a).filter { it.kind == "video" || it.kind == "image" }.ifEmpty { refuse(AiText.t("no picture there", "aucune image à cet endroit")) }.forEach { c ->
            val links = links(c, "videoEffects")
            val link = links.firstOrNull { it.optString("id") == "concat.adjust" } ?: link("concat.adjust").also { links.add(0, it) }
            val params = link.optJSONObject("params") ?: JSONObject().also { link.put("params", it) }
            knobs.forEach { params.put(it.key, number(a, it.key).coerceIn(it.min, it.max)) }
            update(c, JSONObject().put("videoEffects", JSONArray(links)))
        }
    }

    private fun transition(a: JSONObject) {
        val p = choice(a, catalog.transitions)
        val every = mainClips()
        // nothing comes before the first
        val on = clips(a).filter { c -> every.indexOfFirst { it.id == c.id } > 0 }
        if (on.isEmpty()) refuse(AiText.t("a transition needs two main clips side by side", "une transition demande deux clips principaux côte à côte"))
        val value = p?.let { JSONObject().put("id", it.id).put("duration", (optional(a, "duration") ?: 0.5).coerceIn(0.1, 5.0)) } ?: JSONObject.NULL
        batch(on.map { change(it, JSONObject().put("transitionIn", value)) })
    }

    private fun animate(a: JSONObject) {
        val property = when (val p = a.optString("property")) { "x" -> "offsetX"; "y" -> "offsetY"; else -> p }
        val range = when (property) {
            "scale" -> 0.05..8.0
            "offsetX", "offsetY" -> -3.0..3.0
            "rotation" -> -3600.0..3600.0
            "opacity" -> 0.0..1.0
            else -> refuse(AiText.t("cannot animate $property", "impossible d'animer $property"))
        }
        val from = number(a, "from").coerceIn(range)
        val to = number(a, "to").coerceIn(range)
        clips(a).forEach { c ->
            val length = c.durationUs / 1e6
            val start = ((optional(a, "start") ?: 0.0) / length).coerceIn(0.0, 1.0)
            val end = ((optional(a, "end") ?: length) / length).coerceIn(0.0, 1.0)
            if (end <= start) refuse(AiText.t("nothing between start and end", "rien entre le début et la fin"))
            fun key(at: Double, value: Double) = JSONObject().put("op", "setClipKey").put("clipId", c.id).put("property", property)
                .put("at", at).put("value", value).put("ease", JSONArray(listOf(0.42, 0.0, 0.58, 1.0)))
            // 1 is the size the clip was framed at, so a zoom over a picture that covers the frame never uncovers it
            val base = if (property == "scale") framed(c) else 1.0
            batch(listOf(JSONObject().put("op", "clearClipKeys").put("clipId", c.id).put("property", property), key(start, from * base), key(end, to * base)))
        }
    }

    /** The scale at which a clip's picture covers the frame, 1 being the one that shows it whole; null with no picture. */
    private fun cover(c: ClipView): Double? {
        if (c.kind != "video" && c.kind != "image") return null
        val crop = json(c).optJSONObject("crop")
        fun off(side: String) = crop?.optDouble(side, 0.0) ?: 0.0
        val wide = view.width.toDouble() / (c.mediaWidth.toDouble() * (1 - off("left") - off("right")))
        val high = view.height.toDouble() / (c.mediaHeight.toDouble() * (1 - off("top") - off("bottom")))
        return (maxOf(wide, high) / minOf(wide, high)).takeIf { it.isFinite() }
    }

    private fun json(c: ClipView) = runCatching { JSONObject(c.json) }.getOrDefault(JSONObject())

    private fun zoom(c: ClipView): List<JSONObject> = json(c).optJSONArray("keys")
        ?.let { k -> (0 until k.length()).map { k.getJSONObject(it) }.filter { it.optString("property") == "scale" } }.orEmpty()

    /** The scale a zoom starts from: the one that covers the frame for a clip that does, or 1. */
    private fun framed(c: ClipView): Double {
        val cover = cover(c) ?: return 1.0
        val least = zoom(c).minOfOrNull { it.optDouble("value", 1.0) } ?: json(c).optDouble("scale", 1.0)
        return if (least >= cover * 0.995) cover else 1.0
    }

    /** Shows a clip whole or has it cover the frame, a zoom it has going on over its new size. */
    private fun reframe(c: ClipView, fill: Boolean) {
        val before = framed(c)
        val after = if (fill) cover(c) ?: 1.0 else 1.0
        val keys = zoom(c)
        val all = mutableListOf<JSONObject>()
        if (keys.isNotEmpty()) all += JSONObject().put("op", "clearClipKeys").put("clipId", c.id).put("property", "scale")
        all += JSONObject().put("op", "frameClip").put("clipId", c.id).put("framing", if (fill) "fill" else "fit").put("at", 0.0)
        keys.mapTo(all) { k ->
            JSONObject().put("op", "setClipKey").put("clipId", c.id).put("property", "scale").put("at", k.optDouble("at"))
                .put("value", k.optDouble("value", 1.0) / before * after).also { j -> k.opt("ease")?.let { j.put("ease", it) } }
        }
        batch(all)
        if (fill) covering += c.id else covering -= c.id
    }

    private fun place(id: String, a: JSONObject) {
        val j = JSONObject().put("op", "setClipTransform").put("clipId", id)
        optional(a, "scale")?.let { j.put("scale", it.coerceIn(0.05, 8.0)) }
        optional(a, "x")?.let { j.put("offsetX", it.coerceIn(-3.0, 3.0)) }
        optional(a, "y")?.let { j.put("offsetY", it.coerceIn(-3.0, 3.0)) }
        optional(a, "rotation")?.let { r -> j.put("rotation", ((r + 180).mod(360.0)) - 180) }
        if (j.length() == 2) refuse(AiText.t("nothing to change", "rien à changer"))
        command(j)
    }

    private fun style(a: JSONObject, into: JSONObject): JSONObject {
        optional(a, "size")?.let { into.put("fontSize", it.coerceIn(0.02, 0.5)) }
        colour(a, "color")?.let { into.put("color", it).put("gradient", "") }
        if (a.has("bold")) into.put("fontWeight", if (flag(a, "bold")) 700 else 400)
        if (a.has("italic")) into.put("italic", flag(a, "italic"))
        if (a.has("background")) into.put("background", if (a.isNull("background")) "" else colour(a, "background") ?: "")
        colour(a, "stroke")?.let { into.put("strokeColor", it).put("strokeWidth", 0.005) }
        return into
    }

    /** Takes every link of [replacing] off each clip's chain [key], and puts [with] on. */
    private fun chain(a: JSONObject, key: String, replacing: Set<String>, with: JSONObject?, first: Boolean = false) {
        val sound = key == "filters"
        val on = clips(a).filter { if (sound) it.kind == "video" || it.kind == "audio" else it.kind == "video" || it.kind == "image" }
        if (on.isEmpty()) refuse(if (sound) AiText.t("no sound there", "aucun son à cet endroit") else AiText.t("no picture there", "aucune image à cet endroit"))
        batch(
            on.map { c ->
                val next = links(c, key).filter { it.optString("id") !in replacing }.toMutableList()
                with?.let { if (first) next.add(0, it) else next.add(it) }
                change(c, JSONObject().put(key, JSONArray(next)))
            },
        )
    }

    private fun links(c: ClipView, key: String): MutableList<JSONObject> {
        val a = JSONObject(c.json).optJSONArray(key) ?: JSONArray()
        return (0 until a.length()).map { a.getJSONObject(it) }.toMutableList()
    }

    private fun link(id: String, params: JSONObject = JSONObject()) = JSONObject().put("id", id).put("params", params)

    /** The setting [percent] of the way along the package's own strength, when it has one. */
    private fun strength(p: PackageInfo, percent: Double?): JSONObject {
        val knob = p.params.firstOrNull { it.key == p.intensity }
        if (percent == null || knob == null) return JSONObject()
        return JSONObject().put(knob.key, knob.min + (knob.max - knob.min) * (percent / 100).coerceIn(0.0, 1.0))
    }

    /** The package "id" names, by id or by name; null to take it off. */
    private fun choice(a: JSONObject, from: List<PackageInfo>): PackageInfo? {
        if (!a.has("id")) refuse(AiText.t("nothing chosen", "aucun choix donné"))
        val id = if (a.isNull("id")) "" else a.optString("id").trim()
        if (id.isEmpty() || id == "none") return null
        return from.firstOrNull { it.id == id } ?: from.firstOrNull { it.name.equals(id, ignoreCase = true) || it.id.substringAfter('.') == id }
            ?: refuse(AiText.t("nothing named $id", "aucun effet nommé $id"))
    }

    private fun List<PackageInfo>.ids() = map { it.id }.toSet()

    // ── Applying ──

    private fun done(v: TimelineView) { view = v }

    /** Takes a view an edit that makes a clip left, and keeps the clip under the action's name for it. */
    private fun made(a: JSONObject, v: TimelineView) {
        view = v
        name(a, v.createdId)
    }

    private fun name(a: JSONObject, id: String) {
        val name = a.optString("as").removePrefix("$")
        if (name.isNotEmpty() && id.isNotEmpty()) named[name] = id
    }

    private fun command(j: JSONObject) = done(session.apply(j.toString(), null))

    private fun batch(all: List<JSONObject>) = done(session.applyBatch(JSONArray(all).toString()))

    private fun change(c: ClipView, patch: JSONObject) = JSONObject().put("op", "updateClip").put("clipId", c.id).put("patch", patch)

    private fun update(c: ClipView, patch: JSONObject) = command(change(c, patch))

    private fun patch(a: JSONObject, make: (ClipView) -> JSONObject) = batch(clips(a).map { change(it, make(it)) })

    private fun each(a: JSONObject, act: (ClipView, JSONObject) -> Unit, with: JSONObject) = clips(a).forEach { act(it, with) }

    // ── Finding clips ──

    private fun mainClips() = view.rows.firstOrNull { it.kind == RowKind.MAIN }?.clips.orEmpty().sortedBy { it.startUs }

    private fun mainEnd() = mainClips().maxOfOrNull { it.startUs + it.durationUs } ?: 0L

    private fun main(c: ClipView) = mainClips().any { it.id == c.id }

    private fun clip(id: String) = view.rows.firstNotNullOfOrNull { r -> r.clips.firstOrNull { it.id == id } }

    private fun mainAt(at: Long): ClipView = mainClips().let { all ->
        all.firstOrNull { at >= it.startUs && at < it.startUs + it.durationUs } ?: all.lastOrNull()?.takeIf { at >= it.startUs }
    } ?: refuse(AiText.t("there is no clip yet", "il n'y a pas encore de clip"))

    private fun one(a: JSONObject): ClipView = clips(a).singleOrNull() ?: refuse(AiText.t("one clip at a time", "un seul clip à la fois"))

    /** The clips an action is about, in the timeline's order. With [needed], it must say which. */
    private fun clips(a: JSONObject, needed: Boolean = false): List<ClipView> {
        val refs = when (val r = a.opt("clip") ?: a.opt("clips")) {
            null, JSONObject.NULL -> if (needed) refuse(AiText.t("which clip?", "quel clip ?")) else listOf("selected")
            is JSONArray -> (0 until r.length()).map { r.optString(it) }
            else -> listOf(r.toString())
        }
        val found = refs.flatMap { ref ->
            when {
                ref == "all" || ref == "main" -> mainClips()
                ref == "selected" -> listOf(selected?.let(::clip) ?: mainAt(playhead))
                ref.startsWith("main:") -> listOfNotNull(mainClips().getOrNull((ref.substringAfter(':').toIntOrNull() ?: 0) - 1))
                ref.startsWith("$") -> listOfNotNull(named[ref.drop(1)]?.let(::clip))
                else -> listOfNotNull(clip(ref))
            }.ifEmpty { refuse(if (ref == "all") AiText.t("there is no clip yet", "il n'y a pas encore de clip") else AiText.t("no clip $ref", "aucun clip $ref")) }
        }
        return found.distinctBy { it.id }.ifEmpty { refuse(AiText.t("which clip?", "quel clip ?")) }
    }

    // ── Reading what the model wrote ──

    private fun optional(a: JSONObject, key: String): Double? {
        if (!a.has(key) || a.isNull(key)) return null
        val v = a.optDouble(key)
        if (!v.isFinite()) refuse(AiText.t("$key is not a number", "$key n'est pas un nombre"))
        return v
    }

    private fun number(a: JSONObject, key: String) = optional(a, key) ?: refuse(AiText.t("$key is missing", "il manque $key"))

    /** A time or length in seconds, as microseconds. */
    private fun us(a: JSONObject, key: String): Long {
        val s = number(a, key)
        if (s < 0 || s > 360_000) refuse(AiText.t("$key is not a time", "$key n'est pas un temps"))
        return Math.round(s * 1e6)
    }

    private fun length(a: JSONObject): Long = (optional(a, "duration") ?: 3.0).let { if (it <= 0 || it > 36_000) refuse(AiText.t("not a length", "durée impossible")) else Math.round(it * 1e6) }

    private fun flag(a: JSONObject, key: String) = a.optBoolean(key, true)

    private fun colour(a: JSONObject, key: String): String? {
        if (!a.has(key) || a.isNull(key)) return null
        val c = a.optString(key).trim().lowercase()
        if (c.isEmpty()) return null
        if (!Regex("#([0-9a-f]{6}|[0-9a-f]{8})").matches(c)) refuse(AiText.t("$c is not a colour", "$c n'est pas une couleur"))
        return c
    }

    private fun refuse(why: String): Nothing = throw Refused(why)
}
