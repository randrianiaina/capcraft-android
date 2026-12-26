package io.github.artcraftandroid.capcraft.ai

import io.github.artcraftandroid.capcraft.core.ClipView
import io.github.artcraftandroid.capcraft.core.MobileSessionInterface
import io.github.artcraftandroid.capcraft.core.PackageInfo
import io.github.artcraftandroid.capcraft.core.ParamInfo
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.core.RowView
import io.github.artcraftandroid.capcraft.core.TimelineView
import java.lang.reflect.Proxy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the assistant's words become, on an engine that only writes down what it is told. */
class AiActionsTest {
    private val calls = mutableListOf<String>()
    private var created = ""

    private fun clip(id: String, start: Double, length: Double, kind: String = "video", json: String = "{}") = ClipView(
        id = id, trackId = "t1", kind = kind, mediaId = "m1", name = "$id.mp4", path = "/secret/$id.mp4", startUs = (start * 1e6).toLong(),
        durationUs = (length * 1e6).toLong(), sourceStartUs = 0, mediaDurationUs = 0, mediaWidth = 1u, mediaHeight = 1u, speed = 1.0, curved = false,
        volume = 1.0, fadeInUs = 0, fadeOutUs = 0, audible = true, muted = false, text = if (kind == "text") "Salut" else "", effectId = "",
        transitionId = "", transitionUs = 0, keysUs = emptyList(), json = json,
    )

    private fun view(vararg rows: Pair<RowKind, List<ClipView>>) = TimelineView(
        revision = 1u, name = "p", width = 1080u, height = 1920u, fpsNum = 30, fpsDen = 1, durationUs = 12_000_000, canUndo = true, canRedo = false,
        rows = rows.map { (k, c) -> RowView("t-$k", k, muted = false, visible = true, allVideos = false, clips = c) }, createdId = created,
    )

    private val old = """{"videoEffects":[{"id":"f.cold","params":{}},{"id":"concat.adjust","params":{"contrast":5}}]}"""
    private fun timeline() = view(
        RowKind.MAIN to listOf(clip("c1", 0.0, 4.0, json = old), clip("c2", 4.0, 8.0)),
        RowKind.TEXT to listOf(clip("c9", 1.0, 2.0, "text", """{"text":{"content":"Salut","color":"#ffffff","runs":[{}]}}""")),
    )

    private fun pack(id: String, name: String, kind: String, vararg p: ParamInfo) = PackageInfo(id, name, kind, "X", emptyList(), p.firstOrNull()?.key.orEmpty(), p.toList())
    private val catalog = AiCatalog(
        filters = listOf(pack("f.cold", "Cold", "filter", ParamInfo("amount", "", 0.0, 2.0, 1.0, 0.1, "")), pack("f.warm", "Warm", "filter", ParamInfo("amount", "", 0.0, 2.0, 1.0, 0.1, ""))),
        effects = listOf(pack("e.shake", "Shake", "effect")),
        transitions = listOf(pack("concat.dissolve", "Dissolve", "transition")),
        voices = listOf(pack("a.robot", "Robot", "audio")),
        adjust = pack("concat.adjust", "Adjust", "filter", ParamInfo("contrast", "", -100.0, 100.0, 0.0, 1.0, ""), ParamInfo("fade", "", 0.0, 100.0, 0.0, 1.0, "")),
        sounds = listOf("Pop"),
    )

    private val session = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MobileSessionInterface::class.java)) { _, m, args ->
        // unsigned numbers give the methods that take them a suffix
        val name = m.name.substringBefore('-')
        calls += name + "(" + args.orEmpty().joinToString(", ") + ")"
        created = if (name in setOf("split", "addText", "addLayer", "duplicate")) "c50" else ""
        val v = timeline()
        if (name == "split") v.copy(rows = v.rows.map { r -> if (r.kind == RowKind.MAIN) r.copy(clips = r.clips + clip("c50", 12.0, 1.0)) else r }) else v
    } as MobileSessionInterface

    private fun runner(selected: String? = null, playhead: Double = 5.0) =
        AiRunner(session, catalog, timeline(), (playhead * 1e6).toLong(), selected, { null }, { w, h -> w * 100 to h * 100 })

    private fun run(json: String, r: AiRunner = runner()): List<AiStep> = r.run(JSONArray("[$json]").let { a -> (0 until a.length()).map { a.getJSONObject(it) } })

    private fun command() = calls.last().substringAfter('(').substringBeforeLast(')').removeSuffix(", null")

    @Test fun plansAreFoundInWhateverHoldsThem() {
        assertEquals(1, readPlan("""{"reply":"ok","actions":[{"op":"play"}]}""").actions.size)
        assertEquals("ok", readPlan("<think>{no}</think>Voici :\n```json\n{\"reply\":\"ok\",\"actions\":[]}\n```").reply)
        assertEquals("Bonjour !", readPlan("Bonjour !").reply)
        assertNotNull(runCatching { readPlan("""{"reply":"ok","actions":[{"op":""") }.exceptionOrNull())
    }

    @Test fun aSplitsSecondHalfCanBeNamed() {
        val steps = run("""{"op":"split","at":5,"as":"fin"},{"op":"delete","clip":"${'$'}fin"}""")
        assertTrue(steps.all { it.error == null })
        assertEquals(listOf("split([c2], 5000000)", "delete([c50])"), calls)
    }

    @Test fun whatCannotBeDoneIsRefusedAndTheRestGoesOn() {
        val steps = run(
            """{"op":"delete"},{"op":"delete","clip":"c77"},{"op":"split","at":99},{"op":"format"},{"op":"speed","speed":"vite"},""" +
                """{"op":"filter","id":"inconnu"},{"op":"text","content":"a","start":0,"color":"red"},{"op":"volume","volume":0.5}""",
        )
        assertEquals(7, steps.count { it.error != null })
        assertNull(steps.last().error)
        assertEquals(1, calls.size)
    }

    @Test fun aFilterTakesTheOthersPlaceAndKeepsTheRest() {
        run("""{"op":"filter","clip":"c1","id":"Warm","intensity":50}""")
        val chain = JSONArray(command()).getJSONObject(0).getJSONObject("patch").getJSONArray("videoEffects")
        assertEquals(listOf("concat.adjust", "f.warm"), (0 until chain.length()).map { chain.getJSONObject(it).getString("id") })
        assertEquals(1.0, chain.getJSONObject(1).getJSONObject("params").getDouble("amount"), 1e-9)
    }

    @Test fun adjustmentsAddToThoseMadeAndStayInRange() {
        run("""{"op":"adjust","clip":"c1","fade":900}""")
        val p = JSONObject(command()).getJSONObject("patch").getJSONArray("videoEffects").getJSONObject(1).getJSONObject("params")
        assertEquals(5, p.getInt("contrast"))
        assertEquals(100, p.getInt("fade"))
    }

    @Test fun transitionsGoOnEveryCutButTheFirst() {
        run("""{"op":"transition","clip":"all","id":"concat.dissolve","duration":0.4}""")
        val all = JSONArray(command())
        assertEquals(1, all.length())
        assertEquals("c2", all.getJSONObject(0).getString("clipId"))
        assertNotNull(run("""{"op":"transition","clip":"c1","id":"concat.dissolve"}""").single().error)
    }

    /** A photo three by two in a frame of nine by sixteen, covered at 1.5 x 16/9. */
    private val cover = 1.5 * 16 / 9
    private fun photo(json: String) = view(RowKind.MAIN to listOf(clip("p1", 0.0, 5.0, "image", json).copy(mediaWidth = 1500u, mediaHeight = 1000u)))
    private fun on(json: String, op: String): JSONArray {
        val step = run(op, AiRunner(session, catalog, photo(json), 0, null, { null }, { w, h -> w * 100 to h * 100 })).single()
        assertNull(step.error)
        return JSONArray(calls.first { it.startsWith("applyBatch") }.substringAfter('(').substringBeforeLast(')')).also { calls.clear() }
    }

    @Test fun aZoomKeepsTheFrameCovered() {
        val zoom = """{"op":"animate","clip":"all","property":"scale","from":1,"to":1.2}"""
        var made = on("""{"scale":$cover}""", zoom)
        assertEquals(cover, made.getJSONObject(1).getDouble("value"), 1e-6)
        assertEquals(cover * 1.2, made.getJSONObject(2).getDouble("value"), 1e-6)
        // a picture shown whole is zoomed from the whole
        made = on("""{"scale":1}""", zoom)
        assertEquals(1.0, made.getJSONObject(1).getDouble("value"), 1e-6)
        // covering the frame after the zoom takes the zoom along
        made = on("""{"scale":1,"keys":[{"property":"scale","at":0,"value":1},{"property":"scale","at":1,"value":1.2}]}""", """{"op":"frame","clip":"all","fit":"fill"}""")
        assertEquals(listOf("clearClipKeys", "frameClip", "setClipKey", "setClipKey"), (0 until made.length()).map { made.getJSONObject(it).getString("op") })
        assertEquals(cover * 1.2, made.getJSONObject(3).getDouble("value"), 1e-6)
    }

    @Test fun clipsAreFoundByPlaceSelectionAndPlayhead() {
        run("""{"op":"reverse","clip":"main:1"},{"op":"reverse"}""")
        run("""{"op":"reverse"}""", runner(selected = "c1"))
        assertEquals(listOf("reverse(c1)", "reverse(c2)", "reverse(c1)"), calls)
    }

    @Test fun textsAreStyledPlacedAndEdited() {
        assertNull(run("""{"op":"text","content":"Vacances","start":0,"duration":3,"color":"#FFD60A","y":-0.35}""").single().error)
        assertTrue(calls[0].startsWith("addText(0, 3000000, "))
        assertEquals(-0.35, JSONObject(command()).getDouble("offsetY"), 1e-9)
        run("""{"op":"editText","clip":"c9","content":"Fin"}""")
        val text = JSONObject(command()).getJSONObject("patch").getJSONObject("text")
        assertEquals("Fin", text.getString("content"))
        assertEquals("#ffffff", text.getString("color"))
        assertTrue(!text.has("runs"))
    }

    @Test fun theEditorsPartIsLeftToIt() {
        val r = runner()
        run("""{"op":"ratio","ratio":"9:16"},{"op":"seek","at":2},{"op":"openTool","tool":"captions"},{"op":"openTool","tool":"rm"},{"op":"export","resolution":1000,"fps":120}""", r)
        assertEquals(listOf(AiUi.Seek(2_000_000), AiUi.Tool("captions"), AiUi.Export(1080, 60)), r.ui)
        assertEquals(1, calls.size)
        assertTrue(calls[0].startsWith("setCanvas(900, 1600"))
    }

    @Test fun theDescriptionSaysWhatIsWhereAndNoPaths() {
        val d = describe(timeline(), 5_000_000, "c2").toString()
        assertTrue("\"start\":4" in d && "Salut" in d && "\"position\":2" in d)
        assertTrue("secret" !in d)
        assertTrue("f.warm (Warm)" in systemPrompt(catalog) && "\$end" in systemPrompt(catalog))
    }
}
