package io.github.artcraftandroid.capcraft.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.artcraftandroid.capcraft.core.TimelineView
import io.github.artcraftandroid.capcraft.core.packages
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import io.github.artcraftandroid.capcraft.ui.editor.panels.SOUND_NAMES
import io.github.artcraftandroid.capcraft.ui.editor.panels.frameFor
import io.github.artcraftandroid.capcraft.ui.editor.panels.soundFxFile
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
    private var job: Job? = null
    private var catalog: AiCatalog? = null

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
                messages += answer(text, past)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("CapCraft", "assistant: ${(e as? AiException)?.reason ?: e.javaClass.simpleName}")
                // the words go back to the box, to send again
                if (input.isEmpty()) input = text
                messages += AiMessage(user = false, text = AiText.problem(e), problem = true)
            } finally {
                working = false
                vm.busy = null
            }
        }
    }

    /** Stops waiting for an answer. */
    fun cancel() { if (vm.busy == null) job?.cancel() }

    private suspend fun answer(text: String, past: List<AiTurn>): AiMessage {
        val looks = catalog ?: withContext(Threads.thumbnails) { AiCatalog.of(::packages, SOUND_NAMES) }.also { catalog = it }
        val now = vm.timeline ?: throw AiException(AiException.Reason.SERVICE)
        val asked = "Timeline now:\n${describe(now, vm.playhead, vm.selected)}\n\nRequest:\n$text"
        val config = withContext(Threads.thumbnails) { settings.config() }
        val plan = readPlan(AiClient(config).ask(systemPrompt(looks), alternate(past) + AiTurn(true, asked)))
        if (plan.actions.isEmpty()) return AiMessage(user = false, text = plan.reply)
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
        return AiMessage(user = false, text = plan.reply, steps = steps, revision = runner.view.revision.takeIf { changed }, before = before)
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
