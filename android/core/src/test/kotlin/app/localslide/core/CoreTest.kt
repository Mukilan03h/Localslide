package app.localslide.core

import java.io.File
import kotlin.math.abs
import kotlin.test.*

class CoreTest {
    private val fx = Json.parse(CoreTest::class.java.getResource("/fixtures.json")!!.readText()).obj()
    init { testHome() }

    @Test fun numbersMatchNum2words() {
        for ((n, w) in fx["nums"].obj()) assertEquals(w, Numbers.words(n.toLong()), "number $n")
        for ((n, w) in fx["floats"].obj()) assertEquals(w, Numbers.decimal(n), "decimal $n")
    }

    @Test fun speakableAndChunksMatchPython() {
        for ((t, w) in fx["speak"].obj()) assertEquals(w, Speech.speakable(t), "speakable: $t")
        for ((t, w) in fx["chunks"].obj()) assertEquals(w, Speech.chunks(Speech.speakable(t)), "chunks: $t")
        for ((t, w) in fx["words"].obj()) assertEquals(w, Audio.words(t), "words: $t")
        for (r in fx["wer"].list()) { val l = r.list(); assertEquals(l[2].num(), Audio.wordErrors(l[0].str(), l[1].str()), 1e-9) }
    }

    @Test fun tokenizerMatchesReference() {
        val f = File("/tmp/claude-0/s/821558085605/scratchpad/onnx/tokenizer.json")
        if (!f.exists()) { println("tokenizer.json not present, skipped"); return }
        val t = Gpt2Tokenizer(f)
        for ((s, ids) in fx["tokens"].obj()) assertEquals(ids.list().map { it.num().toLong() }, t.encode(s).toList(), "tokens: $s")
    }

    @Test fun audioMathsMatchPython() {
        val a = Audio.load(File(CoreTest::class.java.getResource("/sig.wav")!!.toURI()))
        val x = fx["audio"].obj()
        assertEquals(x["n"].int(), a.size)
        assertEquals(x["levels_n"].int(), Audio.levels(a).size)
        assertEquals(x["levels_mean"].num(), Audio.levels(a).average(), 1e-3)
        assertEquals(x["trim"].int(), Audio.trim(a).size)
        assertEquals(x["tighten"].int(), Audio.tighten(a, .22).size)
        assertEquals(x["tighten35"].int(), Audio.tighten(a, .35).size)
        val l = Audio.loudness(a)
        assertEquals(x["loud_max"].num(), l.maxOf { abs(it) }.toDouble(), 1e-4)
        assertEquals(x["snr"].num(), Denoise.snr(a), 1e-3)
        assertEquals(x["quality"].list().map { it.list() }, Audio.quality(a).let { listOf(it.first, it.second) })
        val r = Audio.resample(a, 24000, 16000)
        assertEquals(x["rs16"].int(), r.size)
        assertEquals(x["rs16_rms"].num(), Math.sqrt(r.map { it.toDouble() * it }.average()), 2e-3)
        // a tone keeps its level through resampling
        val tone = FloatArray(48000) { kotlin.math.sin(2 * Math.PI * 440 * it / 48000).toFloat() * .5f }
        val down = Audio.resample(tone, 48000, 24000)
        assertEquals(.5 / Math.sqrt(2.0), Math.sqrt(down.drop(500).dropLast(500).map { it.toDouble() * it }.average()), 5e-3)
        val hp = Denoise.highpass(tone, 48000)
        assertEquals(.5 / Math.sqrt(2.0), Math.sqrt(hp.drop(2000).dropLast(2000).map { it.toDouble() * it }.average()), 5e-3)
    }

    @Test fun jsonRoundTrip() {
        val s = """{"a":[1,2.5,"x\n\"y\"",true,null,{"b":-3e2}],"ü":"€"}"""
        assertEquals(Json.parse(s), Json.parse(Json.write(Json.parse(s))))
        assertEquals(mapOf("ok" to "ready"), Llm.extractJson("<think>hm</think>```json\n{\"ok\": \"ready\"}\n```"))
        assertEquals(mapOf("x" to 1L), Llm.extractJson("Sure! {\"x\": 1} hope it helps {"))
    }

    @Test fun topicDeckNarratesAndChecksClean() {
        val pid = Project.fromTopic(FakeWriter(), "How loops work in C++", "first-year students", 4)
        Project.writeScripts(pid, FakeWriter(), say = { _, _ -> })
        val v = Project.view(pid)
        val sl = v["slides"].list().map { it.obj() }
        assertEquals(5, sl.size)
        assertEquals("Loops in C++", sl[0]["title"])
        assertTrue(sl[2]["text"].str().contains("#include <iostream>"), "code is read back from the created deck")
        assertTrue(sl.all { it["script"].str().isNotEmpty() })
        assertTrue(sl[2]["review"].list().contains("check the stated output, the code was not run"))
        // a voice, then narration and build
        val vdir = File(Home.voices, "Tester"); vdir.mkdirs()
        Audio.save(File(vdir, "sample.wav"), FloatArray(24000 * 12) { kotlin.math.sin(it / 20.0).toFloat() * .3f })
        Voices.savePrint(File(vdir, "print.bin"), FloatArray(192).also { it[0] = 1f })
        File(vdir, "voice.json").writeText(Json.write(mapOf("name" to "Tester", "consent" to mapOf("at" to "2026-01-01 10:00:00"), "previews" to emptyList<Any>())))
        val failed = Project.narrateSlides(pid, "Tester", "turbo", 1, null, .22, emptySet(), null) { _, _ -> }
        assertEquals(emptyList(), failed)
        val out = Project.build(pid, true, 5.0) { _, _ -> }
        assertEquals(emptyList<Any?>(), out["problems"].list(), "the narrated deck passes its own checks")
        assertEquals(true, out["ok"])
        assertEquals(5, out["slides"].int())
        // edit a script: that clip becomes outdated; narrating again only redoes that slide
        val uid = sl[3]["uid"].str()
        Project.updateScripts(pid, mapOf(uid to "A changed script for this slide."))
        assertEquals("outdated", Project.view(pid)["slides"].list()[3].obj()["status"])
        val before = File(Project.folder(pid), "audio").listFiles()!!.associate { it.name to it.lastModified() }
        Thread.sleep(20)
        Project.narrateSlides(pid, "Tester", "turbo", 1, null, .22, emptySet(), null) { _, _ -> }
        val after = File(Project.folder(pid), "audio").listFiles()!!
        assertEquals(before.size, after.size)
        assertEquals(1, after.count { it.name !in before })
        // outline edit keeps scripts by uid and narrating again keeps working
        val outline = Project.load(Project.folder(pid))["outline"].obj()
        val s2 = outline["slides"].list().map { it.obj() }.toMutableList(); s2.removeAt(0); s2.reverse()
        val v2 = Project.updateOutline(pid, "Loops, reordered", s2)
        assertEquals(4, v2["slides"].list().size)
        assertEquals("A changed script for this slide.", v2["slides"].list().map { it.obj() }.first { it["uid"] == uid }["script"])
        Project.build(pid, true, 5.0) { _, _ -> }.let { assertEquals(true, it["ok"], it["problems"].toString()) }
        File(Project.folder(pid), "Loops reordered narrated.pptx").copyTo(File("/tmp/claude-0/s/821558085605/scratchpad/ref/kotlin_narrated.pptx"), true)
        File(Project.folder(pid), "source.pptx").copyTo(File("/tmp/claude-0/s/821558085605/scratchpad/ref/kotlin_source.pptx"), true)
    }

    @Test fun uploadedDeckIsReadLikePython() {
        val f = File("/tmp/claude-0/s/821558085605/scratchpad/ref/t.pptx")
        if (!f.exists()) return
        val r = Deck.read(f)
        assertEquals(3, r.size)
        assertEquals("Intro to Loops", r[0]["title"])
        assertEquals("Repeat work\nLess code", r[1]["text"])
        val n = Deck.read(File("/tmp/claude-0/s/821558085605/scratchpad/ref/n.pptx"))
        assertEquals("Hello all!\nSecond line", n[0]["notes"])
        // narrating a deck that already has narration replaces it
        val clip = File.createTempFile("clip", ".m4a"); Audio.writeWav(clip, FloatArray(48000) { .1f * kotlin.math.sin(it / 9.0).toFloat() }, 24000)
        val out = File.createTempFile("out", ".pptx")
        Deck.narrate(File("/tmp/claude-0/s/821558085605/scratchpad/ref/n.pptx"), out, mapOf(1 to Deck.ClipIn(clip, 2.0, "New script"), 3 to Deck.ClipIn(clip, 2.0, "Third")))
        val bad = Deck.check(out, mapOf(1 to "New script", 3 to "Third"), File("/tmp/claude-0/s/821558085605/scratchpad/ref/n.pptx")) { 2.0 }
        assertEquals(emptyList(), bad)
        out.copyTo(File("/tmp/claude-0/s/821558085605/scratchpad/ref/kotlin_renarrated.pptx"), true)
    }

    @Test fun refusesBadFiles() {
        val f = File.createTempFile("bad", ".pptx"); f.writeText("not a zip")
        assertFailsWith<UserError> { Deck.openDeck(f) }
        assertFailsWith<UserError> { Deck.openDeck(f, "a.ppt") }
        assertFailsWith<UserError> { Project.folder("../etc") }
    }
}
