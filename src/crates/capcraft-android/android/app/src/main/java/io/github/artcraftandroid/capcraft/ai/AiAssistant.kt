package io.github.artcraftandroid.capcraft.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.artcraftandroid.capcraft.core.TimelineView
import io.github.artcraftandroid.capcraft.core.mediaFolder
import io.github.artcraftandroid.capcraft.core.packages
import io.github.artcraftandroid.capcraft.engine.Media
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import io.github.artcraftandroid.capcraft.ui.editor.panels.SOUND_NAMES
import io.github.artcraftandroid.capcraft.ui.editor.panels.frameFor
import io.github.artcraftandroid.capcraft.ui.editor.panels.soundFxFile
import android.net.Uri
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One line of the conversation as the panel shows it. */
data class AiMessage(
    val user: Boolean,
    val text: String,
    val steps: List<AiStep> = emptyList(),
    val problem: Boolean = false,
    /** The timeline's revision its edits left: while it is still that one, they can be undone together. */
    val revision: ULong? = null,
    /** The document as it was before them. */
    val before: String? = null,
)

/** The conversation with the assistant for one open project, and the edits it makes on it. */
class AiAssistant(private val vm: EditorViewModel, private val scope: CoroutineScope) {
    val settings = AiSettings(vm.getApplication())
    val messages = mutableStateListOf<AiMessage>()
    /** What is being written, or heard. */
    var input by mutableStateOf("")
    var working by mutableStateOf(false)
        private set
    /** Whether it is making an animation, and what is drawn of it, from 0 to 1. */
    var making by mutableStateOf(false)
        private set
    var share by mutableFloatStateOf(0f)
        private set
    /** The photos an animation waits for, made by the user in another app. */
    var gathering by mutableStateOf<AiGathering?>(null)
        private set
    /** What to do now about them. */
    var hint by mutableStateOf("")
        private set
    private var looking = false
    private var job: Job? = null
    private var catalog: AiCatalog? = null

    init {
        // those of the last time, when the phone closed the app while the other one was in use
        scope.launch {
            val kept = withContext(Threads.thumbnails) { runCatching { AiGathering.of(waiting().readText()) }.getOrNull() }
            if (gathering == null) gathering = kept
        }
    }

    private fun waiting() = File(mediaFolder(vm.path), "photos-wanted.json")

    private suspend fun gather(next: AiGathering?) {
        gathering = next
        withContext(Threads.thumbnails) { runCatching { if (next == null) waiting().delete() else waiting().writeText(next.toJson()) } }
    }

    fun dropPhotos() { hint = ""; scope.launch { gather(null) } }

    /** Has the photo at [at] made again. */
    fun photoAgain(at: Int) { val g = gathering ?: return; hint = ""; scope.launch { gather(g.without(at)) } }

    fun copyPrompt() {
        val g = gathering ?: return
        val at = g.now ?: return
        copyWords(vm.getApplication(), g.wanted.shots[at].prompt)
        hint = AiText.shotSent(at + 1)
    }

    /** Hands the photo to make now to [generator]. */
    fun openIn(generator: AiGenerator) {
        val g = gathering ?: return
        val at = g.now ?: return
        hint = AiText.shotSent(at + 1) + if (seesPictures(vm.getApplication())) "" else "\n" + AiText.shotsBlind
        scope.launch {
            val joined = g.joined?.let(::File)
            runCatching { openGenerator(vm.getApplication(), generator, g.wanted.shots[at].prompt, joined?.takeIf { it.exists() }) }
                .onFailure { vm.message = AiText.problem(it) }
        }
    }

    /** Brings in the pictures saved on the phone since the photos were asked for. */
    suspend fun lookForPhotos() {
        val g = gathering ?: return
        if (looking || g.now == null) return
        val found = withContext(Threads.thumbnails) { newPictures(vm.getApplication(), g.since, g.taken) }
        if (found.isNotEmpty()) bringIn(found.map { it.second }, found.map { it.first })
    }

    /** Brings in pictures the user chose. */
    fun choosePhotos(uris: List<Uri>) { scope.launch { bringIn(uris, emptyList()) } }

    private suspend fun bringIn(uris: List<Uri>, ids: List<Long>) {
        var g = gathering ?: return
        if (looking) return
        looking = true
        try {
            for ((i, uri) in uris.withIndex()) {
                if (g.now == null) break
                val picture = withContext(Threads.thumbnails) {
                    runCatching {
                        val file = Media.importUri(vm.getApplication(), vm.path, uri)
                        pictureSize(file)?.let { file to it } ?: null.also { file.delete() }
                    }.getOrNull()
                }
                ids.getOrNull(i)?.let { g = g.copy(taken = g.taken + it) }
                if (picture == null) hint = AiText.shotUnread
                else { g = g.with(picture.first.path, picture.second.first, picture.second.second); hint = "" }
            }
            if (gathering == null) return
            gather(g)
        } finally {
            looking = false
        }
        if (g.now == null) makeOfPhotos()
    }

    /** Makes the animation of the photos there are. */
    fun makeOfPhotos() {
        val g = gathering ?: return
        if (working || g.there == 0 || vm.session == null) return
        vm.stop()
        hint = ""
        gathering = null
        messages += AiMessage(user = false, text = AiText.shotsThere)
        val words = messages.lastOrNull { it.user }?.text.orEmpty()
        working = true
        job = scope.launch {
            var made = false
            try {
                messages += make(g.motion(), words)
                made = true
            } catch (e: CancellationException) {
                messages += AiMessage(user = false, text = AiText.stopped)
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("CapCraft", "assistant: ${e.javaClass.simpleName}")
                messages += AiMessage(user = false, text = AiText.problem(e), problem = true)
            } finally {
                working = false
                making = false
                vm.busy = null
                // not made, the photos stay, to try again
                if (!made) gathering = g else waiting().delete()
            }
        }
    }

    fun send(words: String) {
        val text = words.trim().take(4000)
        if (text.isEmpty() || working || vm.session == null) return
        input = ""
        vm.stop()
        // the last few exchanges, for "the other one", "a little more": what was said, not the edits
        val past = messages.filter { !it.problem }.takeLast(6).map { AiTurn(it.user, if (it.user) it.text else org.json.JSONObject().put("reply", it.text).put("actions", org.json.JSONArray()).toString()) }
            .dropWhile { !it.user }
        messages += AiMessage(user = true, text = text)
        working = true
        job = scope.launch {
            try {
                val (said, motions) = answer(text, past)
                messages += said
                motions.forEach { messages += make(it, text) }
            } catch (e: CancellationException) {
                if (making) messages += AiMessage(user = false, text = AiText.stopped)
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("CapCraft", "assistant: ${(e as? AiException)?.reason ?: e.javaClass.simpleName}")
                // the words go back to the box, to send again
                if (input.isEmpty()) input = text
                messages += AiMessage(user = false, text = AiText.problem(e), problem = true)
            } finally {
                working = false
                making = false
                vm.busy = null
            }
        }
    }

    /** Has an animation written and draws it, then puts it on the timeline. */
    private suspend fun make(motion: AiMotion, words: String): AiMessage {
        making = true
        share = 0f
        val config = withContext(Threads.thumbnails) { settings.config() }
        val system = withContext(Threads.thumbnails) { vm.getApplication<android.app.Application>().assets.open("motion/instructions.txt").use { it.readBytes().decodeToString() } }
        val client = AiClient(config)
        val film = AiFilm(vm.getApplication())
        val target = withContext(Threads.thumbnails) { motionFile(File(mediaFolder(vm.path))) }
        val brief = motion.brief.copy(words = motion.brief.words + "\n\nIn the user's own words:\n" + words)
        val script = makeMotion(brief, ask = { share = 0f; client.ask(system, it) }) { film.film(brief, it.code, target) { done -> share = done } }
        making = false
        val session = vm.session ?: throw AiException(AiException.Reason.SERVICE)
        vm.stop()
        vm.busy = AiText.editing
        val at = vm.playhead
        val (runner, before) = withContext(Threads.commands) {
            keepMotion(target, brief, script)
            val before = session.document()
            val runner = AiRunner(session, AiCatalog.EMPTY, session.view(), at, null, sound = { null }, frame = { w, h -> w to h })
            // half landed is not landed: what was done of it is taken back
            runCatching { runner.land(target, script.name, motion) }.onFailure { undoTo(session, before); throw it }
            runner to before
        }
        vm.busy = null
        vm.applyView(runner.view)
        vm.selected = runner.selected?.takeIf { vm.clip(it) != null }
        runner.ui.forEach(::show)
        return AiMessage(user = false, text = AiText.made, revision = runner.view.revision, before = before)
    }

    /** Stops waiting for an answer. */
    fun cancel() { if (vm.busy == null) job?.cancel() }

    private suspend fun answer(text: String, past: List<AiTurn>): Pair<AiMessage, List<AiMotion>> {
        val looks = catalog ?: withContext(Threads.thumbnails) { AiCatalog.of(::packages, SOUND_NAMES) }.also { catalog = it }
        val now = vm.timeline ?: throw AiException(AiException.Reason.SERVICE)
        val asked = "Timeline now:\n${describe(now, vm.playhead, vm.selected)}\n\nRequest:\n$text"
        val config = withContext(Threads.thumbnails) { settings.config() }
        val plan = readPlan(AiClient(config).ask(systemPrompt(looks), alternate(past) + AiTurn(true, asked)))
        if (plan.actions.isEmpty()) return AiMessage(user = false, text = plan.reply) to emptyList()
        val session = vm.session ?: throw AiException(AiException.Reason.SERVICE)
        vm.busy = AiText.editing
        val at = vm.playhead
        val selected = vm.selected
        val (runner, steps, before) = withContext(Threads.commands) {
            val before = session.document()
            val runner = AiRunner(
                session, looks, session.view(), at, selected,
                sound = { soundFxFile(vm.path, it) },
                frame = { w, h -> frameFor(w, h) },
            )
            Triple(runner, runner.run(plan.actions), before)
        }
        vm.busy = null
        val changed = runner.view.revision != now.revision
        if (changed) vm.applyView(runner.view)
        vm.selected = runner.selected?.takeIf { vm.clip(it) != null }
        runner.ui.forEach(::show)
        runner.wanted?.let { hint = ""; gather(AiGathering(it, since = System.currentTimeMillis() / 1000)) }
        return AiMessage(user = false, text = plan.reply, steps = steps, revision = runner.view.revision.takeIf { changed }, before = before) to runner.motions
    }

    /** The turns with no two of the same side in a row, which some services refuse. */
    private fun alternate(turns: List<AiTurn>): List<AiTurn> =
        turns.filterIndexed { i, t -> i == turns.lastIndex || turns[i + 1].user != t.user }.let { if (it.lastOrNull()?.user == true) it.dropLast(1) else it }

    /** Whether [message]'s edits are the last thing done to the timeline. */
    fun canUndo(message: AiMessage) = message.revision != null && message.revision == vm.timeline?.revision && !working

    /** Takes back every edit [message] made, however many steps they were. */
    fun undo(message: AiMessage) {
        val session = vm.session ?: return
        val before = message.before ?: return
        if (!canUndo(message)) return
        vm.stop()
        scope.launch {
            val view = withContext(Threads.commands) { runCatching { undoTo(session, before) }.getOrNull() } ?: return@launch
            vm.applyView(view)
            if (vm.selected?.let { vm.clip(it) } == null) vm.selected = null
            vm.message = AiText.undone
        }
    }

    private fun show(what: AiUi) {
        when (what) {
            is AiUi.Seek -> vm.scrub(what.us)
            AiUi.Play -> vm.start()
            AiUi.Pause -> vm.stop()
            is AiUi.Export -> {
                what.resolution?.let { vm.exportResolution = it }
                what.fps?.let { vm.exportFps = it }
                vm.panel = null
                vm.exportSheet = true
            }
            is AiUi.Tool -> open(what.name)
        }
    }

    /** Opens the tool, on the selected clip or the main one under the playhead for those that need one. */
    private fun open(name: String) {
        val panel = when (name) {
            "captions" -> Panel.Captions
            "lyrics" -> Panel.Lyrics
            "captionTemplates" -> Panel.CaptionTemplates
            "transcript" -> Panel.Transcript
            "stickers" -> Panel.Stickers
            "draw" -> Panel.Draw
            "soundEffects" -> Panel.SoundFx
            "music" -> Panel.Sounds
            "voiceover" -> Panel.Voiceover
            "textToSpeech" -> Panel.Speech(null)
            "bodyEffects" -> Panel.BodyEffects
            "adjust" -> Panel.Adjust
            "cover" -> { vm.panel = null; vm.editingCover = true; return }
            else -> null
        }
        if (panel != null) { vm.panel = panel; return }
        val clip = vm.selectedClip?.takeIf { it.kind != "layer" } ?: vm.mainClipAtPlayhead() ?: return
        vm.selected = clip.id
        vm.panel = when (name) {
            "removeBackground" -> Panel.RemoveBg
            "customCutout" -> Panel.CustomCutout
            "chromaKey" -> Panel.Chroma
            "stabilize" -> Panel.Stabilize
            "crop" -> Panel.Crop
            "mask" -> Panel.Mask
            "animations" -> Panel.Animation
            "speedCurve" -> Panel.Speed(curve = true)
            "beats" -> Panel.Beats
            "tracking" -> Panel.Tracking
            "retouch" -> Panel.Retouch
            "relight" -> Panel.Relight
            "isolateVoice" -> Panel.IsolateVoice
            "autoReframe" -> Panel.AutoReframe
            "motionBlur" -> Panel.MotionBlur
            "videoQuality" -> Panel.Quality
            "filters" -> Panel.Packages("filter", Panel.Target.Clip)
            "effects" -> Panel.Packages("effect", Panel.Target.Clip)
            else -> return
        }
    }
}

/** Undoes until the document reads as [before] did; when it never does, puts everything back. */
internal fun undoTo(session: io.github.artcraftandroid.capcraft.core.MobileSessionInterface, before: String): TimelineView {
    var steps = 0
    var view = session.view()
    while (session.document() != before && view.canUndo && steps < 1000) {
        view = session.undo()
        steps++
    }
    if (session.document() != before) repeat(steps) { view = session.redo() }
    return view
}
