package com.jurisgames.graba.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import com.jurisgames.graba.core.Recordings
import com.jurisgames.graba.ui.AppTheme
import com.jurisgames.graba.ui.BackHook
import com.jurisgames.graba.ui.DarkMode
import com.jurisgames.graba.ui.GrabaApp
import com.jurisgames.graba.ui.Host
import com.jurisgames.graba.ui.Jobs
import com.jurisgames.graba.ui.Mic
import com.jurisgames.graba.ui.MicTrouble
import com.jurisgames.graba.ui.Picked
import com.jurisgames.graba.ui.Player
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The JFK sample's samples (16 kHz mono after its 44-byte header). */
fun jfkSamples(): ShortArray {
    val b = File(System.getProperty("gr.jfk")).readBytes()
    return ShortArray((b.size - 44) / 2) { i -> ((b[44 + 2 * i].toInt() and 0xff) or (b[45 + 2 * i].toInt() shl 8)).toShort() }
}

/** A host with a pretend microphone (it "hears" the JFK sample once, then silence) and files kept in lists. */
class FakeHost(withModel: Boolean = true) : Host {
    override val appFiles: File = kotlin.io.path.createTempDirectory("graba-ui").toFile()
    var micAnswer: MicTrouble? = null
    val saved = mutableListOf<Pair<String, String>>()
    val shared = mutableListOf<String>()
    var copied = ""
    val picks = ArrayDeque<List<Picked>>()
    var rate = 16_000

    init {
        if (withModel) {
            val m = File(appFiles, "models/ggml-base-q5_1.bin").apply { parentFile.mkdirs() }
            val src = File(System.getProperty("gr.model")).toPath()
            runCatching { java.nio.file.Files.createLink(m.toPath(), src) }.onFailure { src.toFile().copyTo(m) }
        }
    }

    override fun openMic(onBlock: (ShortArray, Int) -> Unit, done: (Mic?, MicTrouble?) -> Unit) {
        micAnswer?.let { return done(null, it) }
        val all = jfkSamples()
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        val t = Thread {
            var i = 0
            val block = rate / 10
            while (on.get()) {
                val b = ShortArray(block) { k -> if (rate == 16_000 && i + k < all.size) all[i + k] else 0 }
                onBlock(b, block)
                i += block
                Thread.sleep(5) // faster than real time
            }
        }.apply { isDaemon = true; start() }
        done(object : Mic {
            override val rate = this@FakeHost.rate
            override fun stop() { on.set(false); t.join(1000) }
        }, null)
    }

    val played = mutableListOf<Long>()
    override fun player(path: String): Player = object : Player {
        var at = 0L
        var on = false
        override val position get() = at
        override val playing get() = on
        override fun play() { on = true; played += at }
        override fun pause() { on = false }
        override fun seek(ms: Long) { at = ms }
        override fun speed(x: Float) {}
        override fun release() {}
    }

    override fun pickAudio(done: (List<Picked>) -> Unit) = done(picks.removeFirstOrNull() ?: emptyList())
    /** The jobs that write exports (set by the test that makes them). */
    var jobs: Jobs? = null
    override fun save(suggested: String, mime: String, kind: String, done: (String?) -> Unit) {
        val b = java.io.ByteArrayOutputStream()
        jobs!!.produce(kind, b)
        saved += suggested to b.toString(Charsets.UTF_8)
        done("")
    }
    override fun share(name: String, mime: String, from: File) { shared += name }
    override fun copyText(text: String) { copied = text }
    override fun download(url: String, to: File, progress: (Long) -> Boolean) = com.jurisgames.graba.ui.Got.Network
}

@OptIn(ExperimentalTestApi::class)
class AppFlowTest {
    private fun jobs(host: FakeHost) = Jobs(host, Recordings.open(File(host.appFiles, "graba").path)).also { host.jobs = it }

    /** Record (the mic hears JFK), stop: the words come on this device, a line plays from its time, search finds it. */
    @Test
    fun record_stop_and_the_words_come() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val host = FakeHost()
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        onNodeWithTag("record").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("recTime")).fetchSemanticsNodes().isNotEmpty() }
        // until the whole sample went in (11 s of sound)
        waitUntil(timeoutMillis = 20_000) { jobs.recMs >= 12_000 }
        onNodeWithTag("mark").performClick()
        waitUntil(timeoutMillis = 3_000) { onAllNodes(hasTestTag("markCount")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("stop").performClick()
        var last = 0L
        waitUntil(timeoutMillis = 120_000) {
            if (System.currentTimeMillis() - last > 5000) {
                last = System.currentTimeMillis()
                val r = jobs.recs.list().firstOrNull()
                System.err.println("wait: queue=${jobs.queue} share=${jobs.share} done=${r?.textDoneMs}/${r?.durationMs} words=${r?.words}")
            }
            onAllNodes(hasTestTag("seg-0")).fetchSemanticsNodes().isNotEmpty() && jobs.queue.isEmpty()
        }
        assertTrue(onAllNodes(hasText("your country", substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty())
        onNodeWithTag("seg-0").performClick()
        assertTrue(host.played.isNotEmpty())
        // the words go out as text and as subtitles
        onNodeWithTag("more").performClick()
        onNodeWithTag("saveText").performClick()
        waitUntil(timeoutMillis = 5_000) { host.saved.isNotEmpty() }
        assertTrue(host.saved[0].first.endsWith(".txt") && host.saved[0].second.contains("country", ignoreCase = true), "${host.saved}")
        onNodeWithTag("back").performClick()
        onNodeWithTag("search").performClick()
        onNodeWithTag("searchField").performTextInput("COUNTRY")
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("hit")).fetchSemanticsNodes().isNotEmpty() }
        // as many found as lines that say it (whisper may split the sentence in one or two lines)
        val lines = jobs.recs.list().sumOf { r -> jobs.recs.segments(r.id).count { it.text.contains("country", ignoreCase = true) } }
        onNodeWithTag("hitCount").assert(hasText(if (lines == 1) "1 found" else "$lines found"))
    }

    /** Delete has Undo in its toast; the recording comes back with its name. */
    @Test
    fun delete_then_undo() = runComposeUiTest {
        val host = FakeHost(withModel = false)
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        onNodeWithTag("record").performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.recMs >= 1_000 }
        onNodeWithTag("stop").performClick()
        // without the model, the screen says what it needs and its size before anything downloads (APP-RULE 253)
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("getModel")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("getModel").assert(hasText(com.jurisgames.graba.ui.sizeLabel(jobs.modelInfo().bytes.toLong()), substring = true))
        onNodeWithTag("title").performClick()
        onNodeWithTag("renameField").performTextReplacement("Physics class")
        onNodeWithTag("renameOk").performClick()
        onNodeWithTag("more").performClick()
        onNodeWithTag("delete").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Undo")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, jobs.recs.list().size)
        onNode(hasText("Undo")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Physics class")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("Physics class"), jobs.recs.list().map { it.title }) // pinned: the name typed above comes back with it
    }

    /** A refused microphone says which device and why (APP-RULE 172); nothing is made. */
    @Test
    fun refused_microphone_says_why() = runComposeUiTest {
        val host = FakeHost(withModel = false).apply { micAnswer = MicTrouble.Refused }
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        onNodeWithTag("record").performClick()
        onNodeWithTag("micTrouble").assertExists()
        onNode(hasText("isn't allowed to use the microphone", substring = true)).assertExists()
        assertEquals(0, jobs.recs.list().size)
    }

    /** A sound file comes in; one that isn't sound is named, not dropped silently (APP-RULE 207). */
    @Test
    fun bring_in_files() = runComposeUiTest {
        val host = FakeHost(withModel = false)
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        val jfk = File(System.getProperty("gr.jfk"))
        val junk = File(host.appFiles, "notes.mp3").apply { writeText("not sound at all") }
        host.picks += listOf(picked(jfk), picked(junk))
        onNodeWithTag("import").performClick()
        waitUntil(timeoutMillis = 15_000) { onAllNodes(hasText("notes.mp3 has no sound Graba can read.")).fetchSemanticsNodes().isNotEmpty() }
        val list = jobs.recs.list()
        assertEquals(listOf("jfk"), list.map { it.title })
        assertTrue(list[0].durationMs.toLong() in 10_900L..11_100L, "${list[0].durationMs}") // pinned: the sample is 11 s
    }

    /** APP-RULES 286: bringing files in stops before the next file; the notice says how many came in and brings in the rest. */
    @Test
    fun stopping_an_import_offers_the_rest() = runComposeUiTest {
        val host = FakeHost(withModel = false)
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        val jfk = File(System.getProperty("gr.jfk"))
        runOnIdle {
            jobs.importFiles(listOf(picked(jfk), picked(jfk))) { _, _ -> }
            jobs.stopImporting() // before the first file starts
        }
        // the screen shows the notice (it moves into the toast line)
        waitUntil(timeoutMillis = 15_000) { onAllNodes(hasText("Stopped: 0 of 2 brought in.")).fetchSemanticsNodes().isNotEmpty() } // pinned: the rule's words
        assertTrue(jobs.recs.list().isEmpty())
        onNode(hasText("Bring in the rest")).performClick()
        waitUntil(timeoutMillis = 30_000) { jobs.importing == null && jobs.recs.list().size == 2 }
    }

    /** A 48 kHz microphone (many PC sound cards) still gives a recording of the right length. */
    @Test
    fun a_48k_microphone() = runComposeUiTest {
        val host = FakeHost(withModel = false).apply { rate = 48_000 }
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        onNodeWithTag("record").performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.recMs >= 2_000 }
        onNodeWithTag("stop").performClick()
        val r = jobs.recs.list().single()
        assertTrue(r.durationMs.toLong() >= 2_000, "${r.durationMs}")
    }
}
