package io.github.artcraftandroid.capcraft.ai

import io.github.artcraftandroid.capcraft.core.ClipView
import io.github.artcraftandroid.capcraft.core.MediaInfo
import io.github.artcraftandroid.capcraft.core.MobileSessionInterface
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.core.RowView
import io.github.artcraftandroid.capcraft.core.TimelineView
import java.io.File
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Animations: what is asked, what is read back, where they go and the colours they are encoded in. */
class AiMotionTest {
    private val calls = mutableListOf<String>()
    private var created = ""

    private fun clip(id: String, start: Int, kind: String = "image", path: String = "/p/media/$id.jpg") = ClipView(
        id = id, trackId = "t1", kind = kind, mediaId = "m$id", name = "$id.jpg", path = path, startUs = start * 1_000_000L,
        durationUs = 3_000_000, sourceStartUs = 0, mediaDurationUs = 0, mediaWidth = 800u, mediaHeight = 600u, speed = 1.0, curved = false,
        volume = 1.0, fadeInUs = 0, fadeOutUs = 0, audible = false, muted = false, text = "", effectId = "",
        transitionId = "", transitionUs = 0, keysUs = emptyList(), json = "{}",
    )

    private fun view(clips: List<ClipView>) = TimelineView(
        revision = 1u, name = "p", width = 2160u, height = 3840u, fpsNum = 30, fpsDen = 1, durationUs = clips.size * 3_000_000L, canUndo = true, canRedo = false,
        rows = listOf(RowView("t", RowKind.MAIN, muted = false, visible = true, allVideos = false, clips = clips)), createdId = created,
    )

    private fun runner(clips: List<ClipView>): AiRunner {
        val session = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MobileSessionInterface::class.java)) { _, m, args ->
            val name = m.name.substringBefore('-')
            calls += name + "(" + args.orEmpty().joinToString(", ") + ")"
            if (name == "import" || name == "importSound") {
                MediaInfo(id = "m9", kind = "video", durationUs = 10_000_000, width = 1080u, height = 1920u, hasAudio = false)
            } else {
                created = if (name == "addToMain") "c9" else ""
                view(clips + if (name == "addToMain" || name == "delete" || name == "apply") listOf(clip("c9", 6, "video")) else emptyList())
            }
        } as MobileSessionInterface
        return AiRunner(session, AiCatalog.EMPTY, view(clips), 0, null, { null }, { w, h -> w to h })
    }

    private fun AiRunner.motion(json: String) = run(listOf(JSONObject(json).put("op", "motion"))).single()

    @Test fun anAnimationIsMadeOfThePhotosAndTakesTheirPlace() {
        val r = runner(listOf(clip("c1", 0), clip("c2", 3), clip("c3", 6, "video")))
        assertNull(r.motion("""{"brief":"une promo","duration":10,"media":"all","replace":["c1","c2"]}""").error)
        val made = r.motions.single()
        assertEquals(listOf(1080, 1920), listOf(made.brief.width, made.brief.height))
        assertEquals(listOf("/p/media/c1.jpg", "/p/media/c2.jpg"), made.brief.pictures.map { it.path })
        assertTrue(calls.isEmpty())
        r.land(File("/p/media/animation-1.mp4"), "Promo", made)
        assertEquals(listOf("import(/p/media/animation-1.mp4)", "addToMain([m9], 0)", "delete([c1, c2])"), calls.take(3))
        assertEquals("Promo", JSONObject(calls[3].substringAfter('(').substringBeforeLast(", null")).getJSONObject("patch").getString("name"))
        assertEquals("c9", r.selected)
        // with nothing to replace it goes at the end
        calls.clear()
        r.land(File("/p/media/animation-2.mp4"), "", made.copy(replaces = emptyList()))
        assertEquals("addToMain([m9], ${r.view.durationUs})", calls[1])
    }

    @Test fun oneMadeBeforeIsChangedFromItsScript() {
        val dir = Files.createTempDirectory("motion").toFile()
        val video = motionFile(dir)
        keepMotion(video, AiBrief("a", 1080, 1920, 6.0, listOf(AiPicture("x", "/gone/x.jpg", 8, 6))), AiScript("Promo", "function draw(){}"))
        val r = runner(listOf(clip("c1", 0, "video", video.path), clip("c2", 3)))
        assertNull(r.motion("""{"clip":"c1","brief":"en bleu"}""").error)
        val made = r.motions.single()
        assertEquals("function draw(){}", made.brief.script)
        assertEquals(6.0, made.brief.seconds, 0.0)
        // its photos are looked for beside it once the project has moved
        assertEquals(File(dir, "x.jpg").path, made.brief.pictures.single().path)
        assertEquals(listOf("c1"), made.replaces)
        assertNotNull(r.motion("""{"clip":"c2","brief":"en bleu"}""").error)
        assertNotNull(r.motion("""{}""").error)
        assertNotNull(r.motion("""{"brief":"x","media":["c1"]}""").error)
        assertTrue(describe(r.view, 0, null).toString().contains("\"animation\":true"))
        assertFalse(isMotion("/p/media/film.mp4"))
        dir.deleteRecursively()
    }

    @Test fun aScriptThatDoesNotRunGoesBackToTheService() = runBlocking {
        val asked = mutableListOf<List<AiTurn>>()
        var films = 0
        val answer = """{"name":"Promo","script":"function draw(ctx,t,k){}"}"""
        val script = makeMotion(AiBrief("promo", 1080, 1920, 5.0), { asked += it; answer }) {
            if (films++ == 0) throw AiHalt(AiHalt.Reason.SCRIPT, "x is not defined (line 3)")
        }
        assertEquals("Promo", script.name)
        assertEquals(listOf(1, 3), asked.map { it.size })
        assertTrue("x is not defined (line 3)" in asked[1].last().text)
        // not for ever, and not for what it cannot help
        films = 0
        assertTrue(runCatching { makeMotion(AiBrief("p", 2, 2, 1.0), { answer }) { films++; throw AiHalt(AiHalt.Reason.SCRIPT) } }.exceptionOrNull() is AiHalt)
        assertEquals(3, films)
        films = 0
        runCatching { makeMotion(AiBrief("p", 2, 2, 1.0), { answer }) { films++; throw AiHalt(AiHalt.Reason.PHONE) } }
        assertEquals(1, films)
    }

    @Test fun aScriptIsReadFromWhateverHoldsIt() {
        assertEquals("function draw() { return 1 }", readScript("Voici :\n```js\nfunction draw() { return 1 }\n```\nVoilà").code.trim())
        assertTrue(runCatching { readScript("désolé") }.exceptionOrNull() is AiException)
        assertTrue(runCatching { readScript("""{"name":"x"}""") }.exceptionOrNull() is AiException)
    }

    @Test fun photosAreWaitedForThenMadeIntoTheAnimation() {
        val r = runner(listOf(clip("c1", 0)))
        val shots = """[{"name":"fermée","prompt":"la bouteille fermée"},{"name":"ouverte","prompt":"la même, ouverte"},{"name":"vide"},{"name":"versée","prompt":"l'eau coule"}]"""
        assertNull(r.run(listOf(JSONObject("""{"op":"photos","photos":$shots,"brief":"elle s'ouvre","duration":6}"""))).single().error)
        val wanted = r.wanted!!
        assertEquals(listOf("fermée", "ouverte", "versée"), wanted.shots.map { it.name })
        assertEquals("/p/media/c1.jpg", wanted.reference)
        assertEquals(listOf("c1"), wanted.motion.replaces)
        assertTrue(r.motions.isEmpty() && calls.isEmpty())

        var g = AiGathering(wanted, since = 5)
        assertEquals("/p/media/c1.jpg", g.joined)
        g = g.with("/p/media/a.png", 9, 16)
        assertEquals(1, g.now)
        // the next one starts from the picture just made
        assertEquals("/p/media/a.png", g.joined)
        g = g.with("/p/media/b.png", 9, 16).with("/p/media/c.png", 9, 16).copy(taken = setOf(4, 8))
        assertNull(g.now)
        assertEquals(1, g.without(1).now)
        val brief = g.motion().brief
        assertEquals(listOf("/p/media/a.png", "/p/media/b.png", "/p/media/c.png"), brief.pictures.map { it.path })
        assertTrue("- photo 1: ouverte" in brief.words)
        // it is the same once the phone has closed the app and opened it again
        assertEquals(g, AiGathering.of(g.toJson()))
        assertEquals(g.without(0), AiGathering.of(g.without(0).toJson()))
        assertNull(AiGathering.of("{"))
        assertNotNull(r.run(listOf(JSONObject("""{"op":"photos","brief":"x"}"""))).single().error)
        assertTrue(mayBeMade("Download/") && mayBeMade("Pictures/Gemini/"))
        assertFalse(mayBeMade("DCIM/Camera/") || mayBeMade("Pictures/Screenshots/"))
    }

    @Test fun photosAreAskedForWhenNoneShowsWhatIsWanted() {
        val said = systemPrompt(AiCatalog.EMPTY)
        assertTrue("Photos to ask for" in said && "motion: brief" in said)
        val list = "1. Bouteille ouverte\n".repeat(200)
        assertEquals(list.length, readPlan(JSONObject().put("reply", list).put("actions", JSONArray()).toString()).reply.length)
    }

    @Test fun aVideoWaitsForItsPrice() {
        val r = runner(listOf(clip("c1", 0)))
        assertNull(r.run(listOf(JSONObject("""{"op":"video","prompt":"the bottle opens","duration":5}"""))).single().error)
        val ask = r.priced!!
        assertEquals(listOf(6, "/p/media/c1.jpg", listOf("c1")), listOf(ask.seconds, ask.first, ask.motion.replaces))
        assertTrue(r.motions.isEmpty() && calls.isEmpty())
        val offers = offersOf(JSONObject("""{"data":[{"id":"google/veo-3.1-fast","pricing_skus":{"duration_seconds_without_audio":"0.10","duration_seconds_without_audio_720p":"0.08"}},{"id":"google/veo-3.1-lite","pricing_skus":{"duration_seconds_without_audio_720p":"0.03"}},{"id":"x","pricing_skus":{}}]}"""))
        assertEquals(listOf(0.03, 0.08), offers.map { it.rate })
        assertTrue(offersOf(JSONObject("""{"data":[{"id":"google/veo-3.1-lite","pricing_skus":{"video_tokens":"1"}}]}""")).isEmpty())
        assertEquals(listOf(4, 4, 6, 8, 8), listOf(1.0, 4.4, 5.0, 7.0, 30.0).map(::filmLength))
    }

    @Test fun theSoundsGoWithTheirAnimation() {
        val film = "/p/media/animation-12.mp4"
        assertTrue(soundsWith("/p/media/animation-12.wav", film) && soundsWith("/p/media/animation-12-voice-2.wav", film))
        assertFalse(soundsWith("/p/media/animation-123.wav", film) || soundsWith("/p/media/song.wav", film))
        assertEquals(listOf(1.5 to "Bonjour"), readLines("""[{"at":1.5,"text":" Bonjour "},{"at":2,"text":" "}]"""))
        assertTrue(readLines("{").isEmpty())
        val r = runner(listOf(clip("c1", 0)))
        r.land(File(film), "", AiMotion(AiBrief("", 1080, 1920, 6.0), listOf("c1")), listOf(AiSound(File("/p/media/animation-12.wav"), 0.0), AiSound(File("/p/media/animation-12-voice-1.wav"), 1.5)))
        assertEquals(listOf("addAudio(m9, 6000000)", "addAudio(m9, 7500000)"), calls.filter { it.startsWith("addAudio") })
    }

    @Test fun aTemplateIsFilmedAsItIs() = runBlocking {
        val code = templateScript("function draw(){}", AiTemplateWords(name = " Eau \"Pure\" ", price = "2 500 Ar"), true)
        val data = JSONObject(code.substringAfter("const DATA = ").substringBefore(";\n"))
        assertEquals("Eau \"Pure\"", data.getString("name"))
        var films = 0
        makeMotion(AiBrief("", 1080, 1920, 10.0, script = code), { error("no service") }) { films++ }
        assertEquals(1, films)
    }

    @Test fun whatIsWrongIsReadAndNothingElseIs() {
        assertEquals("Le bouchon est rouge.", readLook("""Voici : {"ok":false,"why":"Le bouchon est rouge."}"""))
        assertNull(readLook("""{"ok":true,"why":"x"}"""))
        assertNull(readLook("je ne sais pas"))
    }

    @Test fun framesStayWithinFullHd() {
        assertEquals(1080 to 1920, motionSize(2160, 3840))
        assertEquals(720 to 1280, motionSize(1080, 1920, 720))
        assertEquals(640 to 480, motionSize(640, 480))
        val (w, h) = motionSize(1081, 777)
        assertTrue(w % 2 == 0 && h % 2 == 0)
    }

    /** White, black and the primaries come out at the values BT.709 gives them, in either layout encoders use. */
    @Test fun coloursAreThoseOfTheStandard() {
        val expected = listOf(0xFFFFFF to listOf(235, 128, 128), 0x000000 to listOf(16, 128, 128), 0xFF0000 to listOf(63, 102, 240), 0x00FF00 to listOf(173, 42, 26), 0x0000FF to listOf(32, 240, 118))
        for ((colour, yuv) in expected) for (step in 1..2) {
            val y = ByteBuffer.allocate(6 * 4)
            val chroma = ByteBuffer.allocate(8 * 4)
            val v = if (step == 2) ByteBuffer.wrap(chroma.array(), 1, 31).slice() else ByteBuffer.allocate(32)
            toYuv(IntArray(16) { 0xFF shl 24 or colour }, 4, 4, Plane(y, 6, 1), Plane(chroma, 8, step), Plane(v, 8, step))
            val got = intArrayOf(y.get(3 * 6 + 3).toInt() and 255, chroma.get(8 + step).toInt() and 255, v.get(8 + step).toInt() and 255)
            yuv.zip(got.toList()).forEach { (want, is_) -> assertTrue("$colour $want ${got.toList()}", kotlin.math.abs(want - is_) <= 1) }
            assertArrayEquals(byteArrayOf(0, 0), byteArrayOf(y.get(4), y.get(5)))
        }
    }

    @Test fun thePageIsToldTheFilm() {
        val said = startScript(AiBrief("", 1080, 1920, 5.0, listOf(AiPicture("a \"b\"", "/secret/a.jpg", 1, 1))))
        val job = JSONObject(said.substringAfter("job: ").substringBefore(",\n  async"))
        assertEquals(30, job.getInt("fps"))
        assertEquals("photo/0", JSONArray(job.getJSONArray("pictures").toString()).getJSONObject(0).getString("src"))
        assertFalse("/secret/" in said)
    }
}
