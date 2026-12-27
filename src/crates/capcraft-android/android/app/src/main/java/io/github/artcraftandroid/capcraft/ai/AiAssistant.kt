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
    /** The service found something wrong with a photo: the user decides when to go on. */
    private var doubt = false
    /** The advert being filled in, and its words. */
    var template by mutableStateOf<Pair<AiTemplate, AiTemplateWords>?>(null)
    /** A realistic video waiting for its price to be pressed, the prices, and why there is none yet. */
    var priced by mutableStateOf<AiFilmAsk?>(null)
        private set
    var offers by mutableStateOf<List<AiOffer>>(emptyList())
        private set
    var priceNote by mutableStateOf("")
        private set
    /** Whether a model films, which tells no share. */
    var filming by mutableStateOf(false)
        private set
    private var looking = false
    private var job: Job? = null
    private var catalog: AiCatalog? = null

    init {
        // those of the last time, when the phone closed the app while the other one was in use
        scope.launch {
            val kept = withContext(Threads.thumbnails) { runCatching { AiGathering.of(waiting().readText()) }.getOrNull() }
            if (gathering == null) gathering = kept
            // a video paid for, and the app closed before it came
            val paid = withContext(Threads.thumbnails) { settings.config(AiProvider.OPENROUTER).takeIf { it.key.isNotBlank() }?.let { c -> AiVideo(c, File(mediaFolder(vm.path))).let { v -> v.waiting()?.let { v to it } } } }
            while (paid != null && vm.session == null) kotlinx.coroutines.delay(500)
            if (paid != null && !working) {
                messages += AiMessage(user = false, text = AiText.videoFound)
                film(AiMotion(AiBrief("", 0, 0, 0.0))) { paid.first.fetch(paid.second) }
            }
        }
    }

    private fun waiting() = File(mediaFolder(vm.path), "photos-wanted.json")

    private suspend fun gather(next: AiGathering?) {
        gathering = next
        withContext(Threads.thumbnails) { runCatching { if (next == null) waiting().delete() else waiting().writeText(next.toJson()) } }
    }

    fun dropPhotos() { Hand.over(); hint = ""; scope.launch { gather(null) } }

    /** Has the photo at [at] made again. */
    fun photoAgain(at: Int) { val g = gathering ?: return; hint = ""; doubt = false; scope.launch { gather(g.without(at)) } }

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
                .onSuccess {
                    if (generator == AiGenerator.GEMINI && Hand.on(vm.getApplication()) && seesPictures(vm.getApplication())) {
                        Hand.begin(HandTask(g.wanted.shots[at].prompt, g.since, g.taken))
                    }
                }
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
                val last = g.got.lastOrNull { it != null }?.path
                val same = picture != null && last != null && withContext(Threads.thumbnails) { sameFile(File(last), picture.first) }
                if (picture == null) hint = AiText.shotUnread
                else if (same) { picture.first.delete(); hint = AiText.shotSame; Hand.over() }
                else {
                    val at = g.now ?: break
                    val before = g.got.take(at).lastOrNull { it != null }?.path ?: g.wanted.reference
                    g = g.with(picture.first.path, picture.second.first, picture.second.second)
                    hint = ""
                    val config = withContext(Threads.thumbnails) { settings.config() }
                    if (config.sees && config.ready) {
                        gather(g)
                        hint = AiText.shotChecking(at + 1)
                        // a help, never in the way: no answer is nothing wrong
                        val wrong = withContext(Threads.thumbnails) { runCatching { whatIsWrong(AiClient(config), g.wanted.shots[at], before, picture.first.path) }.getOrNull() }
                        if (gathering == null) return
                        hint = wrong?.let { doubt = true; AiText.shotDoubt(at + 1, it) }.orEmpty()
                    }
                }
            }
            if (gathering == null) return
            gather(g)
        } finally {
            looking = false
        }
        if (doubt) {
            // the user looks first, and the helper waits with them
            Hand.over()
            if (g.now == null) hint = listOf(hint, AiText.shotsReady).filter { it.isNotEmpty() }.joinToString("\n")
        } else if (g.now == null) makeOfPhotos()
        // the helper goes on with the next one, as long as it did this one
        else if (Hand.takeDone()) openIn(AiGenerator.GEMINI)
    }

    /** Makes the animation of the photos there are. */
    fun makeOfPhotos() {
        val g = gathering ?: return
        if (working || g.there == 0 || vm.session == null) return
        vm.stop()
        hint = ""
        doubt = false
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

    /** Makes the advert being filled in: no service is asked. */
    fun makeTemplate() {
        val (which, words) = template ?: return
        val now = vm.timeline ?: return
        if (working || words.name.isBlank() || vm.session == null) return
        vm.stop()
        template = null
        messages += AiMessage(user = true, text = AiText.templateAsked(words.name.trim()))
        val clips = now.rows.flatMap { it.clips }
        val photos = clips.filter { it.kind == "image" }.distinctBy { it.path }.take(4)
        // photos put there for it make way for it; in a montage it goes at the end
        val replaces = if (clips.any { it.kind == "video" }) emptyList() else photos.map { it.id }
        val (width, height) = motionSize(now.width.toInt(), now.height.toInt())
        run {
            val code = withContext(Threads.thumbnails) { vm.getApplication<android.app.Application>().assets.open("motion/templates/${which.file}.js").use { it.readBytes().decodeToString() } }
            val pictures = photos.map { AiPicture(it.name, it.path, it.mediaWidth.toInt(), it.mediaHeight.toInt()) }
            make(AiMotion(AiBrief("", width, height, TEMPLATE_SECONDS, pictures, templateScript(code, words, AiText.french)), replaces), "")
        }
    }

    /** Asks what a video costs, and shows it: nothing is bought here. */
    private fun price(ask: AiFilmAsk) {
        priced = ask
        offers = emptyList()
        priceNote = AiText.videoPricing
        scope.launch {
            val config = withContext(Threads.thumbnails) { settings.config(AiProvider.OPENROUTER) }
            if (config.key.isBlank()) { priceNote = AiText.videoNoKey; return@launch }
            runCatching { AiVideo(config, File(mediaFolder(vm.path))).offers() }
                .onSuccess { if (priced == ask) { offers = it; priceNote = "" } }.onFailure { if (priced == ask) priceNote = AiText.problem(it) }
        }
    }

    fun dropVideo() { priced = null; offers = emptyList(); priceNote = "" }

    /** Has the video made: the user pressed its price. */
    fun makeVideo(offer: AiOffer) {
        val ask = priced ?: return
        if (working || vm.session == null) return
        dropVideo()
        film(ask.motion) {
            val config = withContext(Threads.thumbnails) { settings.config(AiProvider.OPENROUTER) }
            AiVideo(config, File(mediaFolder(vm.path))).make(offer, ask)
        }
    }

    private fun film(motion: AiMotion, video: suspend () -> File) {
        filming = true
        run { land(video(), AiText.videoName, motion, emptyList(), AiText.videoMade) }
    }

    /** Does one long thing, and says how it went. */
    private fun run(work: suspend () -> AiMessage) {
        working = true
        job = scope.launch {
            try {
                messages += work()
            } catch (e: CancellationException) {
                messages += AiMessage(user = false, text = if (filming) AiText.videoLater else AiText.stopped)
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("CapCraft", "assistant: ${e.javaClass.simpleName}")
                messages += AiMessage(user = false, text = AiText.problem(e), problem = true)
            } finally {
                working = false
                making = false
                filming = false
                vm.busy = null
            }
        }
    }

    fun send(words: String) {
        val text = words.trim().take(4000)
        if (text.isEmpty() || working || vm.session == null) return
        input = ""
        template = null
        dropVideo()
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
        val film = AiFilm(vm.getApplication())
        val target = withContext(Threads.thumbnails) { motionFile(File(mediaFolder(vm.path))) }
        val brief = if (motion.brief.ready) motion.brief else motion.brief.copy(words = motion.brief.words + "\n\nIn the user's own words:\n" + words)
        val shown = if (config.sees && !brief.ready) withContext(Threads.thumbnails) { brief.pictures.take(MOST_SHOTS).mapIndexedNotNull { i, p -> showPhoto("photo $i", p.path) } } else emptyList()
        val script = makeMotion(brief, ask = { share = 0f; AiClient(config).ask(system, it) }, shown = shown) { film.film(brief, it.code, target) { done -> share = done } }
        val (sounds, said) = soundsOf(vm.getApplication(), target)
        withContext(Threads.thumbnails) { keepMotion(target, brief, script) }
        making = false
        return land(target, script.name, motion, sounds, if (said) AiText.made else AiText.made + "\n" + AiText.noVoiceOver)
    }

    /** Puts a finished video on the timeline, its sounds under it. */
    private suspend fun land(target: File, name: String, motion: AiMotion, sounds: List<AiSound>, text: String): AiMessage {
        val session = vm.session ?: throw AiException(AiException.Reason.SERVICE)
        vm.stop()
        vm.busy = AiText.editing
        val at = vm.playhead
        val (runner, before) = withContext(Threads.commands) {
            val before = session.document()
            val runner = AiRunner(session, AiCatalog.EMPTY, session.view(), at, null, sound = { null }, frame = { w, h -> w to h })
            // half landed is not landed: what was done of it is taken back
            runCatching { runner.land(target, name, motion, sounds) }.onFailure { undoTo(session, before); throw it }
            runner to before
        }
        vm.busy = null
        vm.applyView(runner.view)
        vm.selected = runner.selected?.takeIf { vm.clip(it) != null }
        runner.ui.forEach(::show)
        return AiMessage(user = false, text = text, revision = runner.view.revision, before = before)
    }

    /** Stops waiting for an answer. */
    fun cancel() { if (vm.busy == null) job?.cancel() }

    private suspend fun answer(text: String, past: List<AiTurn>): Pair<AiMessage, List<AiMotion>> {
        val looks = catalog ?: withContext(Threads.thumbnails) { AiCatalog.of(::packages, SOUND_NAMES) }.also { catalog = it }
        val now = vm.timeline ?: throw AiException(AiException.Reason.SERVICE)
        val asked = "Timeline now:\n${describe(now, vm.playhead, vm.selected)}\n\nRequest:\n$text"
        val config = withContext(Threads.thumbnails) { settings.config() }
        val shown = if (!config.sees) emptyList() else withContext(Threads.thumbnails) {
            now.rows.flatMap { it.clips }.filter { it.kind == "image" }.distinctBy { it.path }.take(MOST_SHOWN).mapNotNull { showPhoto("photo ${it.id} \"${it.name}\"", it.path) }
        }
        val plan = readPlan(AiClient(config).ask(systemPrompt(looks), alternate(past) + AiTurn(true, asked, shown)))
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
        runner.priced?.let(::price)
        runner.wanted?.let { doubt = false; hint = ""; gather(AiGathering(it, since = System.currentTimeMillis() / 1000)) }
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
