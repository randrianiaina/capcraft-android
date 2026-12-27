package io.github.artcraftandroid.capcraft.ui.editor.panels

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.artcraftandroid.capcraft.ai.AiAssistant
import io.github.artcraftandroid.capcraft.ai.AiClient
import io.github.artcraftandroid.capcraft.ai.AiConfig
import io.github.artcraftandroid.capcraft.ai.AiException
import io.github.artcraftandroid.capcraft.ai.AiGathering
import io.github.artcraftandroid.capcraft.ai.AiGenerator
import io.github.artcraftandroid.capcraft.ai.AiMessage
import io.github.artcraftandroid.capcraft.ai.AiModel
import io.github.artcraftandroid.capcraft.ai.AiProvider
import io.github.artcraftandroid.capcraft.ai.AiSettings
import io.github.artcraftandroid.capcraft.ai.AiTemplate
import io.github.artcraftandroid.capcraft.ai.AiTemplateWords
import io.github.artcraftandroid.capcraft.ai.AiText
import io.github.artcraftandroid.capcraft.ai.AiTurn
import io.github.artcraftandroid.capcraft.ai.AiVoice
import io.github.artcraftandroid.capcraft.ai.Hand
import io.github.artcraftandroid.capcraft.ai.baseAddress
import io.github.artcraftandroid.capcraft.ai.picturesPermission
import io.github.artcraftandroid.capcraft.ai.seesPictures
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.common.MediaKinds
import io.github.artcraftandroid.capcraft.ui.common.MediaPick
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Raised = Color(0xFF3A3A3A)

/**
 * The assistant: what was asked and done, a line to write the next request in, and a microphone to say
 * it instead, which sends it as soon as the user stops talking. The preview stays in sight above.
 */
@Composable
fun AssistantPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val ai = vm.assistant
    var settings by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(ai.settings.ready) }
    var listening by remember { mutableStateOf(false) }
    val voice = remember { AiVoice(context) }
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    DisposableEffect(Unit) { onDispose { voice.stop() } }
    // an animation takes a minute or more, and a phone gone to sleep would not finish it
    val screen = LocalView.current
    DisposableEffect(ai.making || ai.filming) {
        screen.keepScreenOn = ai.making || ai.filming
        onDispose { screen.keepScreenOn = false }
    }
    // back from the other app, what it saved comes in
    val life = LocalLifecycleOwner.current
    LaunchedEffect(ai.gathering != null) {
        if (ai.gathering != null) life.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (!ai.working && seesPictures(context)) ai.lookForPhotos()
                delay(1500)
            }
        }
    }
    LaunchedEffect(ai.messages.size, ai.working, ai.gathering?.there, ai.priced, ai.template != null) {
        val last = ai.messages.size - 1 + listOf(ai.working, ai.gathering != null, ai.priced != null, ai.template != null && !ai.working).count { it }
        if (last >= 0) list.animateScrollToItem(last)
    }

    fun send(text: String) {
        keyboard?.hide()
        if (!ready) settings = true else ai.send(text)
    }

    fun listen() {
        keyboard?.hide()
        vm.stop()
        listening = true
        voice.listen(
            ai.settings.voice,
            heard = { words, final ->
                ai.input = words
                if (final) {
                    listening = false
                    send(words)
                }
            },
            failed = { why ->
                listening = false
                vm.message = why
            },
        )
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() else vm.message = AiText.noMic }

    if (settings) AssistantSettings(ai.settings) { settings = false; ready = ai.settings.ready }

    PanelFrame(
        AiText.title,
        vm,
        tall = true,
        titleOnTop = true,
        left = {
            Box(Modifier.size(44.dp).clickable { settings = true }, contentAlignment = Alignment.CenterStart) {
                Glyph(LucideIcons.Settings, Palette.DockText, size = 21.dp, description = AiText.settings)
            }
        },
    ) {
        if (ai.messages.isEmpty() && !ai.working && ai.gathering == null && ai.template == null && ai.priced == null) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(if (ready) AiText.intro else AiText.introKey, style = Type.Body.copy(color = Palette.DockText, lineHeight = 20.sp))
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!ready) Pill(AiText.setUp, strong = true) { settings = true }
                    Pill(AiText.templates) { ai.template = AiTemplate.PRODUCT to AiTemplateWords() }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), state = list) {
                itemsIndexed(ai.messages) { _, m -> Line(m, canUndo = ai.canUndo(m)) { ai.undo(m) } }
                ai.gathering?.let { g -> item { Shots(ai, g) } }
                if (ai.priced != null) item { VideoCard(ai) }
                if (ai.template != null && !ai.working) item { TemplateCard(ai) }
                if (ai.working) {
                    item {
                        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = Palette.Accent, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(if (ai.filming) AiText.videoFilming else if (ai.making) AiText.making(ai.share) else AiText.working, style = Type.Small.copy(fontSize = 13.sp))
                        }
                    }
                }
            }
        }
        // things to ask, until the first is
        if (ready && ai.messages.isEmpty() && ai.gathering == null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AiText.examples.forEach { line -> Pill(line) { ai.input = line } }
            }
        } else if (ai.messages.isNotEmpty() && !ai.working && ai.template == null && ai.gathering == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) { Pill(AiText.templates) { ai.template = AiTemplate.PRODUCT to AiTemplateWords() } }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            // photos and videos for it to work on, put at the end of the main track
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Raised).clickable(enabled = !ai.working && !listening) {
                    keyboard?.hide()
                    vm.stop()
                    MediaPick.open(MediaKinds.BOTH, multiple = true) { uris -> vm.addToMain(uris, atEnd = true) }
                },
                contentAlignment = Alignment.Center,
            ) { Glyph(LucideIcons.ImagePlus, Palette.DockText, size = 21.dp, description = AiText.addMedia) }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp, max = 104.dp).clip(RoundedCornerShape(22.dp)).background(Raised)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (ai.input.isEmpty()) {
                    Text(if (listening) AiText.listening else AiText.hint, style = Type.Body.copy(color = if (listening) Palette.Accent else Palette.TextSecondary), maxLines = 1)
                }
                BasicTextField(
                    value = ai.input,
                    onValueChange = { ai.input = it },
                    readOnly = listening,
                    textStyle = Type.Body.copy(lineHeight = 19.sp),
                    cursorBrush = SolidColor(Palette.Accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send(ai.input) }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            // one button: stop while it works or listens, send once there are words, else the microphone
            val typed = ai.input.isNotBlank() && !listening
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (listening) Palette.Danger else Palette.Accent).clickable {
                    when {
                        ai.working -> ai.cancel()
                        listening -> voice.finish()
                        typed -> send(ai.input)
                        !ready -> settings = true
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listen()
                        else -> ask.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    ai.working || listening -> Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(if (listening) Color.White else Palette.OnAccent))
                    typed -> Glyph(LucideIcons.ArrowUp, Palette.OnAccent, size = 22.dp, description = "Send")
                    else -> Glyph(LucideIcons.Mic, Palette.OnAccent, size = 22.dp, description = "Speak")
                }
            }
        }
    }
}

/** One line of the conversation: the user's at the right, the assistant's at the left with what it did. */
@Composable
private fun Line(m: AiMessage, canUndo: Boolean, onUndo: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalAlignment = if (m.user) Alignment.End else Alignment.Start) {
        // held, its words can be copied: a prompt to take to an image generator, most of all
        if (m.text.isNotBlank()) SelectionContainer {
            Text(
                m.text,
                style = Type.Body.copy(lineHeight = 19.sp, color = if (m.user) Palette.OnAccent else Palette.Text),
                modifier = Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (m.user) Palette.Accent else Raised)
                    .then(if (m.problem) Modifier.border(1.dp, Palette.Danger, RoundedCornerShape(14.dp)) else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        // an animation is made after the edits are, and says so itself
        val done = m.steps.count { it.error == null && it.op != "motion" && it.op != "photos" && it.op != "video" }
        if (done > 0 || canUndo) {
            Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (done > 0) {
                    Glyph(LucideIcons.Check, Palette.Accent, size = 14.dp)
                    Text(AiText.made(done), style = Type.Small, modifier = Modifier.padding(start = 5.dp, top = 6.dp, bottom = 6.dp))
                }
                if (canUndo) {
                    Text(
                        AiText.undo,
                        style = Type.Small.copy(color = Palette.Accent, fontSize = 13.sp),
                        modifier = Modifier.clickable(onClick = onUndo).padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        m.steps.filter { it.error != null }.take(4).forEach {
            Text(AiText.failed(it.op, it.error.orEmpty()), style = Type.Small.copy(color = Color(0xFFFF8A8B)), modifier = Modifier.padding(start = 4.dp, top = 3.dp))
        }
    }
}

@Composable
private fun CardFrame(title: String, away: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Raised).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Type.Body, modifier = Modifier.weight(1f))
            Text(AiText.shotsDrop, style = Type.Small, modifier = Modifier.clickable(onClick = away).padding(8.dp))
        }
        content()
    }
}

/** An advert to fill in: no service is asked, so it needs no key. */
@Composable
private fun TemplateCard(ai: AiAssistant) {
    val (which, words) = ai.template ?: return
    fun set(w: AiTemplateWords) { ai.template = which to w }
    CardFrame(AiText.templates, { ai.template = null }) {
        Choices(AiTemplate.entries.map { it to it.label }, which) { ai.template = it to words }
        val shop = which == AiTemplate.OPENING
        Blank(if (shop) AiText.templateShop else AiText.templateThing, words.name) { set(words.copy(name = it)) }
        Blank(AiText.templateLine, words.line) { set(words.copy(line = it)) }
        Blank(if (shop) AiText.templateWhen else AiText.templatePrice, words.price) { set(words.copy(price = it)) }
        if (which == AiTemplate.PROMO) Blank(AiText.templateOld, words.old) { set(words.copy(old = it)) }
        Blank(AiText.templateContact, words.contact) { set(words.copy(contact = it)) }
        Text(AiText.templateNote, style = Type.Small.copy(lineHeight = 17.sp))
        if (words.name.isNotBlank()) Pill(AiText.templateMake, strong = true) { ai.makeTemplate() }
    }
}

@Composable
private fun Blank(label: String, value: String, onChange: (String) -> Unit) {
    Column {
        Text(label, style = Type.Small, modifier = Modifier.padding(bottom = 3.dp))
        BasicTextField(
            value = value,
            onValueChange = { onChange(it.take(120)) },
            singleLine = true,
            textStyle = Type.Body,
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Panel).padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

/** A realistic video: its price is the button. */
@Composable
private fun VideoCard(ai: AiAssistant) {
    val ask = ai.priced ?: return
    CardFrame(AiText.video, { ai.dropVideo() }) {
        Text(AiText.videoWhat(ask.seconds, ask.prompt), style = Type.Small.copy(lineHeight = 17.sp), maxLines = 8)
        if (ai.priceNote.isNotEmpty()) Text(ai.priceNote, style = Type.Small.copy(lineHeight = 17.sp, color = Palette.Accent))
        ai.offers.forEachIndexed { i, offer -> Pill(AiText.price(offer.name, offer.rate * ask.seconds), strong = i == 0) { ai.makeVideo(offer) } }
        if (ai.offers.isNotEmpty()) Text(AiText.videoNote, style = Type.Small.copy(lineHeight = 17.sp))
    }
}

/** What the helper does, said in full before it is turned on. */
@Composable
private fun HandAsk(no: () -> Unit, yes: () -> Unit) {
    Dialog(onDismissRequest = no) {
        Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xFF242424)).padding(18.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(AiText.handTitle, style = Type.Body.copy(fontSize = 17.sp))
            Text(AiText.handAsk, style = Type.Small.copy(fontSize = 13.sp, lineHeight = 19.sp, color = Palette.DockText))
            Pill(AiText.handAgree, strong = true, onClick = yes)
            Pill(AiText.handNo, onClick = no)
        }
    }
}

/** The photos an animation waits for: made in another app, brought in as they are saved. */
@Composable
private fun Shots(ai: AiAssistant, g: AiGathering) {
    val context = LocalContext.current
    var going by remember { mutableStateOf<AiGenerator?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        going?.let(ai::openIn)
        going = null
    }
    var asking by remember { mutableStateOf(false) }
    if (asking) HandAsk(
        no = { asking = false },
        yes = { asking = false; Hand.want(context, true); Hand.openSettings(context) },
    )
    val hand = Hand.wanted(context)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Raised).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${AiText.shots}  ${g.there}/${g.wanted.shots.size}", style = Type.Body, modifier = Modifier.weight(1f))
            Text(AiText.shotsDrop, style = Type.Small, modifier = Modifier.clickable(enabled = !ai.working) { ai.dropPhotos() }.padding(8.dp))
        }
        g.wanted.shots.forEachIndexed { i, shot ->
            val there = g.got[i] != null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (there) LucideIcons.Check else LucideIcons.ImagePlus, if (there || i == g.now) Palette.Accent else Palette.TextSecondary, size = 15.dp)
                Text(
                    "${i + 1}. ${shot.name}",
                    style = Type.Small.copy(fontSize = 13.sp, color = if (i == g.now) Palette.Text else Palette.TextSecondary),
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 5.dp),
                )
                if (there) Text(AiText.shotAgain, style = Type.Small.copy(color = Palette.Accent), modifier = Modifier.clickable(enabled = !ai.working) { ai.photoAgain(i) }.padding(horizontal = 8.dp, vertical = 5.dp))
            }
        }
        // off until asked for: it taps in another app
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !ai.working) {
                when {
                    hand && !Hand.connected -> Hand.openSettings(context)
                    hand -> { Hand.want(context, false); Hand.over() }
                    else -> asking = true
                }
            }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).background(if (hand) Palette.Accent else Color.Transparent)
                    .border(1.dp, if (hand) Palette.Accent else Palette.TextSecondary, RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) { if (hand) Glyph(LucideIcons.Check, Palette.OnAccent, size = 13.dp) }
            Text(AiText.handTitle, style = Type.Small.copy(fontSize = 13.sp, color = Palette.Text), modifier = Modifier.weight(1f).padding(start = 8.dp))
            if (hand && Hand.taught(context)) {
                Text(AiText.handForget, style = Type.Small.copy(color = Palette.Accent), modifier = Modifier.clickable { Hand.forget(context) }.padding(4.dp))
            }
        }
        if (hand) Text(
            if (!Hand.connected) AiText.handOff else Hand.said.ifEmpty { AiText.handReady },
            style = Type.Small.copy(lineHeight = 17.sp, color = if (Hand.connected) Palette.TextSecondary else Color(0xFFFF8A8B)),
        )
        Text(ai.hint.ifEmpty { AiText.shotsIntro }, style = Type.Small.copy(lineHeight = 17.sp, color = if (ai.hint.isEmpty()) Palette.TextSecondary else Palette.Accent))
        if (g.now != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiGenerator.entries.forEach { generator ->
                    Pill(generator.label, strong = generator == AiGenerator.GEMINI) {
                        if (seesPictures(context)) ai.openIn(generator) else { going = generator; ask.launch(picturesPermission()) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(AiText.shotCopy) { ai.copyPrompt() }
                Pill(AiText.shotsPick) { MediaPick.open(MediaKinds.IMAGE, multiple = true) { uris -> ai.choosePhotos(uris) } }
            }
        }
        if (g.there > 0) Pill(AiText.shotsMake, strong = g.now == null) { ai.makeOfPhotos() }
    }
}

@Composable
private fun Pill(text: String, strong: Boolean = false, onClick: () -> Unit) {
    Text(
        text,
        style = Type.Body.copy(fontSize = 13.sp, color = if (strong) Palette.OnAccent else Palette.DockText),
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (strong) Palette.Accent else Raised).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

private val VOICES = listOf("" to "", "fr-FR" to "Français", "en-US" to "English", "mg-MG" to "Malagasy")

/** The assistant's settings, a page of their own: the service, its key, the model and the voice's language. */
@Composable
fun AssistantSettings(settings: AiSettings, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var c by remember { mutableStateOf(settings.config()) }
    var address by remember { mutableStateOf(c.base) }
    var voice by remember { mutableStateOf(settings.voice) }
    var sees by remember { mutableStateOf(settings.sees) }
    var shown by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var models by remember { mutableStateOf<List<AiModel>?>(null) }

    fun switch(p: AiProvider, key: String? = null) {
        c = settings.config(p).let { if (key == null) it else it.copy(key = key) }
        address = c.base
        said = null
        models = null
    }

    /** What is on the page, or null, saying so, when it cannot be used. */
    fun current(): AiConfig? {
        val base = if (c.provider.ownAddress) baseAddress(address) else c.provider.base
        if (base == null) said = false to AiText.problem(AiException(AiException.Reason.ADDRESS))
        return base?.let { c.copy(base = it, key = c.key.trim(), model = c.model.trim()) }
    }

    fun work(then: suspend (AiConfig) -> Unit) {
        val now = current() ?: return
        busy = true
        said = null
        scope.launch {
            try {
                then(now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                said = false to AiText.problem(e)
            } finally {
                busy = false
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Palette.Panel).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.Text, size = 24.dp, description = "Close")
                }
                Text(AiText.settings, style = Type.Title, modifier = Modifier.weight(1f).padding(start = 4.dp), maxLines = 1)
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Label(AiText.service)
                Choices(AiProvider.entries.map { it to it.label }, c.provider) { switch(it) }

                Label(if (c.provider.keyOptional) AiText.keyOptional else AiText.key)
                Field(
                    c.key,
                    // a key pasted under the wrong service goes to its own
                    { typed ->
                        val own = AiProvider.ofKey(typed.trim())
                        said = null
                        if (own != null && own != c.provider && !c.provider.ownAddress) switch(own, typed.trim()) else c = c.copy(key = typed)
                    },
                    KeyboardType.Password,
                    hidden = !shown,
                ) {
                    Box(Modifier.size(40.dp).clickable { shown = !shown }, contentAlignment = Alignment.Center) {
                        Glyph(if (shown) LucideIcons.EyeOff else LucideIcons.Eye, Palette.TextSecondary, size = 19.dp, description = "Show")
                    }
                }
                if (c.provider.keys.isNotEmpty()) {
                    Link(AiText.getKey) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(c.provider.keys))) } }
                }

                if (c.provider.ownAddress) {
                    Label(AiText.address)
                    Field(address, { address = it; said = null }, KeyboardType.Uri)
                    Text(AiText.addressHint, style = Type.Small.copy(lineHeight = 17.sp), modifier = Modifier.padding(top = 6.dp))
                }

                Label(AiText.model)
                Field(c.model, { c = c.copy(model = it); said = null }, KeyboardType.Uri, hint = AiText.automatic)
                Link(AiText.chooseModel) { if (!busy) work { now -> models = AiClient(now).models().sortedBy { it.id } } }

                Label(AiText.sees)
                Row(Modifier.fillMaxWidth().clickable { sees = !sees }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(if (sees) Palette.Accent else Color.Transparent)
                            .border(1.dp, if (sees) Palette.Accent else Palette.TextSecondary, RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center,
                    ) { if (sees) Glyph(LucideIcons.Check, Palette.OnAccent, size = 14.dp) }
                    Text(AiText.seesHint, style = Type.Small.copy(lineHeight = 17.sp), modifier = Modifier.weight(1f).padding(start = 10.dp))
                }

                Label(AiText.voice)
                Choices(VOICES.map { (tag, name) -> tag to name.ifEmpty { AiText.phoneLanguage } }, voice) { voice = it }

                Spacer(Modifier.height(18.dp))
                Text(AiText.privacy, style = Type.Small.copy(lineHeight = 17.sp))
                Spacer(Modifier.height(16.dp))
            }
            said?.let { (good, words) ->
                Text(words, style = Type.Body.copy(color = if (good) Palette.Accent else Color(0xFFFF8A8B), lineHeight = 19.sp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(AiText.test, strong = false, enabled = c.ready && !busy, busy = busy, modifier = Modifier.weight(1f)) {
                    work { now ->
                        AiClient(now).ask("Answer with the JSON object {\"reply\":\"ok\"} and nothing else.", listOf(AiTurn(true, "ping, JSON please")))
                        said = true to AiText.works
                    }
                }
                Button(AiText.save, strong = true, enabled = !busy, modifier = Modifier.weight(1f)) {
                    current()?.let { now ->
                        scope.launch {
                            withContext(Threads.thumbnails) { runCatching { settings.save(now); settings.voice = voice; settings.sees = sees } }
                                .onSuccess { onClose() }.onFailure { said = false to AiText.problem(it) }
                        }
                    }
                }
            }
        }
        models?.let { all -> ModelList(all, onClose = { models = null }) { c = c.copy(model = it); models = null } }
    }
}

/** Every model the key can use, found by typing part of its name. */
@Composable
private fun ModelList(all: List<AiModel>, onClose: () -> Unit, onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val found = remember(query, all) { all.filter { it.id.contains(query.trim(), ignoreCase = true) } }
    androidx.activity.compose.BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(Palette.Panel).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SearchField(query, { query = it }, AiText.model) }
            Box(Modifier.size(48.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) { Glyph(LucideIcons.X, Palette.Text, size = 22.dp, description = "Close") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item { ModelRow(AiText.automatic) { onPick("") } }
            items(found) { m -> ModelRow(m.id) { onPick(m.id) } }
        }
    }
}

@Composable
private fun ModelRow(text: String, onClick: () -> Unit) {
    Text(text, style = Type.Body, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp))
}

@Composable
private fun ColumnScope.Label(text: String) {
    Spacer(Modifier.height(18.dp))
    Text(text, style = Type.BodyStrong)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Link(text: String, onClick: () -> Unit) {
    Text(text, style = Type.Body.copy(color = Palette.Accent), modifier = Modifier.clickable(onClick = onClick).padding(vertical = 10.dp))
}

@Composable
private fun <T> Choices(all: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { (value, name) ->
            val on = value == chosen
            Text(
                name,
                style = Type.Body.copy(color = if (on) Palette.Black else Palette.Text),
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) Palette.Text else Raised).clickable { onChoose(value) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType,
    hint: String = "",
    hidden: Boolean = false,
    end: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(8.dp)).background(Palette.CardPressed).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, style = Type.Body.copy(color = Palette.TextSecondary))
            BasicTextField(
                value = value,
                onValueChange = { onChange(it.replace("\n", "")) },
                singleLine = true,
                textStyle = Type.Body,
                cursorBrush = SolidColor(Palette.Accent),
                visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = type, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        end?.invoke()
    }
}

@Composable
private fun Button(text: String, strong: Boolean, enabled: Boolean, modifier: Modifier, busy: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.height(46.dp).clip(RoundedCornerShape(8.dp)).background(if (strong) Palette.Accent else Raised).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Palette.Text, strokeWidth = 2.dp)
        else Text(text, style = Type.BodyStrong.copy(fontSize = 15.sp, color = if (!enabled) Palette.TextSecondary else if (strong) Palette.OnAccent else Palette.Text))
    }
}
