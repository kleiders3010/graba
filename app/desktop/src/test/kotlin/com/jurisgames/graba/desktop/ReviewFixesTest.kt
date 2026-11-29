package com.jurisgames.graba.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.jurisgames.graba.core.Recordings
import com.jurisgames.graba.ui.AppTheme
import com.jurisgames.graba.ui.BackHook
import com.jurisgames.graba.ui.DarkMode
import com.jurisgames.graba.ui.GrabaApp
import com.jurisgames.graba.ui.Got
import com.jurisgames.graba.ui.Host
import com.jurisgames.graba.ui.Jobs
import com.jurisgames.graba.ui.Picked
import com.jurisgames.graba.ui.importTitle
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Guards for the 2026-11-29 cold review (research/ux-review-2026-11-29/graba.md, U-G1..U-G28). */
@OptIn(ExperimentalTestApi::class)
class ReviewFixesTest {
    private fun jobs(host: FakeHost) = Jobs(host, Recordings.open(File(host.appFiles, "graba").path)).also { host.jobs = it }
    private fun jfk() = File(System.getProperty("gr.jfk"))
    private fun picked(f: File) = Picked(f.name) { to -> f.copyTo(to, overwrite = true) }

    /** U-G2: new recordings find their language from the sound unless one is chosen in Settings. */
    @Test
    fun language_is_found_out_by_default() {
        val host = FakeHost(withModel = false)
        assertEquals("", jobs(host).settings.lang)
    }

    /** U-G5: the recording being made is not a row of the list, and Delete refuses it. */
    @Test
    fun the_recording_being_made_cannot_be_opened_or_deleted() = runComposeUiTest {
        val host = FakeHost(withModel = false)
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        onNodeWithTag("record").performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.recMs >= 1_000 }
        onNodeWithTag("back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("recBanner")).fetchSemanticsNodes().isNotEmpty() }
        val id = jobs.recId!!
        assertTrue(onAllNodes(hasTestTag("rec-$id")).fetchSemanticsNodes().isEmpty(), "the recording being made is in the list")
        assertFalse(jobs.delete(id))
        jobs.stopRecording()
        assertEquals(1, jobs.recs.list().size)
    }

    /** U-G7: marks are kept as they are made, and a recording cut short is told about at the next start. */
    @Test
    fun a_recording_cut_short_keeps_its_marks_and_is_told() = runComposeUiTest {
        val host = FakeHost(withModel = false)
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        onNodeWithTag("record").performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.recMs >= 2_000 }
        onNodeWithTag("mark").performClick()
        val id = jobs.recId!!
        waitUntil(timeoutMillis = 5_000) { runCatching { jobs.recs.get(id).marks.isNotEmpty() }.getOrDefault(false) }
        // the app "dies" here: no Stop. A new start of the app on the same files:
        val again = Jobs(host, Recordings.open(File(host.appFiles, "graba").path))
        waitUntil(timeoutMillis = 5_000) { again.notice != null }
        assertTrue(again.notice!!.text.contains("cut short"), again.notice!!.text)
        assertEquals(1, again.recs.get(id).marks.size)
        jobs.stopRecording()
    }

    /** U-G14: "Save all recordings" makes a backup that brings every recording back on another device. */
    @Test
    fun a_backup_brings_the_recordings_back() = runComposeUiTest {
        val host = FakeHost(withModel = false)
        val jobs = jobs(host)
        var done = false
        jobs.importFiles(listOf(picked(jfk()))) { _, _ -> done = true }
        waitUntil(timeoutMillis = 15_000) { done }
        jobs.recs.rename(jobs.recs.list()[0].id, "Physics class")
        val zip = File(host.appFiles, "backup.zip")
        zip.outputStream().use { jobs.produce("all", it) }
        val other = FakeHost(withModel = false)
        val jobs2 = jobs(other)
        var result: Pair<Int, Int>? = null
        jobs2.restoreBackup(picked(zip)) { a, b -> result = a to b }
        waitUntil(timeoutMillis = 15_000) { result != null }
        assertEquals(1 to 0, result)
        assertEquals(listOf("Physics class"), jobs2.recs.list().map { it.title }) // pinned: the name given above
        // bringing the same backup back again adds nothing twice
        result = null
        jobs2.restoreBackup(picked(zip)) { a, b -> result = a to b }
        waitUntil(timeoutMillis = 15_000) { result != null }
        assertEquals(0 to 0, result)
        // something that isn't a backup says so
        val junk = File(host.appFiles, "notes.zip").apply { writeText("not a zip") }
        result = null
        jobs2.restoreBackup(picked(junk)) { a, b -> result = a to b }
        waitUntil(timeoutMillis = 15_000) { result != null }
        assertEquals(-1, result!!.second)
    }

    /** U-G6: what waited for words when the app closed goes on at the next start, and runs to the end. */
    @Test
    fun the_words_go_on_after_a_restart() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val host = FakeHost()
        val jobs = jobs(host)
        var id: String? = null
        jobs.importFiles(listOf(picked(jfk()))) { i, _ -> id = i }
        waitUntil(timeoutMillis = 15_000) { id != null }
        jobs.stopText(id!!)
        File(host.appFiles, "queue.txt").writeText(id!!)
        val again = Jobs(host, Recordings.open(File(host.appFiles, "graba").path))
        waitUntil(timeoutMillis = 120_000) { runCatching { again.recs.get(id!!).let { it.textDoneMs >= it.durationMs && it.durationMs > 0uL } }.getOrDefault(false) }
        assertTrue(again.recs.text(id!!, false).contains("country", ignoreCase = true))
        waitUntil(timeoutMillis = 10_000) { again.queue.isEmpty() }
        assertFalse(File(host.appFiles, "queue.txt").exists())
    }

    /** U-G3: a download that was cut off goes on from where it stopped (a Range request), not from zero. */
    @Test
    fun a_cut_download_goes_on() {
        val data = ByteArray(300_000) { (it * 7 % 251).toByte() }
        var ranges = 0
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/m.bin") { ex ->
            val r = ex.requestHeaders.getFirst("Range")
            val from = r?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
            if (r != null) ranges++
            ex.sendResponseHeaders(if (r != null) 206 else 200, (data.size - from).toLong())
            ex.responseBody.use { it.write(data, from, data.size - from) }
        }
        server.start()
        try {
            val host = object : Host by FakeHost(withModel = false) {
                override fun download(url: String, to: File, progress: (Long) -> Boolean): Got = super<Host>.download(url, to, progress)
            }
            val url = "http://127.0.0.1:${server.address.port}/m.bin"
            val to = File(host.appFiles, "m.part")
            assertEquals(Got.Stopped, host.download(url, to) { n -> n < 100_000 }) // pinned: a stop asked for is "Stopped", not a failure
            val half = to.length()
            assertTrue(half in 100_000L until data.size.toLong(), "$half")
            assertEquals(Got.Done, host.download(url, to) { true })
            assertEquals(1, ranges)
            assertTrue(to.readBytes().contentEquals(data))
        } finally {
            server.stop(0)
        }
    }

    /** U-G20: Back from a search hit goes back to the hits, with the same words in the box. */
    @Test
    fun back_from_a_hit_goes_back_to_the_search() = runComposeUiTest(testTimeout = kotlin.time.Duration.parse("3m")) {
        val host = FakeHost()
        val jobs = jobs(host)
        setContent { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
        var id: String? = null
        jobs.importFiles(listOf(picked(jfk()))) { i, _ -> id = i }
        waitUntil(timeoutMillis = 120_000) { id != null && jobs.queue.isEmpty() && runCatching { jobs.recs.get(id!!).words > 0u }.getOrDefault(false) }
        onNodeWithTag("search").performClick()
        onNodeWithTag("searchField").performTextInput("country")
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("hit")).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(hasTestTag("hit"))[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("wave")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("searchField")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("searchField").assert(hasText("country"))
    }

    /** U-G24: WhatsApp voice notes get a readable name; other files keep theirs. */
    @Test
    fun voice_notes_get_a_name() {
        com.jurisgames.graba.ui.Lang.spanish = false
        assertEquals("Voice note 26 Nov", importTitle("PTT-20261126-WA0007.opus", 0)) // pinned: the date in the file name
        assertEquals("Physics class", importTitle("Physics class.mp3", 0)) // pinned: other files keep their own name
    }

    /** U-G17: the desktop plays faster without changing the pitch: 1.5x gives two thirds of the samples. */
    @Test
    fun faster_playing_keeps_the_length_right() {
        val n = 160_000 // 10 s
        val input = ShortArray(n) { (Math.sin(2 * Math.PI * 200 * it / 16_000.0) * 8000).toInt().toShort() }
        val s = Stretcher({ start, into -> for (i in into.indices) into[i] = input.getOrElse((start + i).toInt()) { 0 } }, 0, 1.5)
        var out = 0
        val buf = ShortArray(320)
        var zeroCross = 0
        var last = 0
        while (s.inputAt < n) { s.next(buf); out += 320; for (v in buf) { if ((v >= 0) != (last >= 0)) zeroCross++; last = v.toInt() } }
        assertTrue(out in 100_000..113_000, "$out samples for 10 s at 1.5x")
        // the pitch stays: 200 Hz crosses zero 400 times a second of output
        val perSecond = zeroCross * 16_000.0 / out
        assertTrue(perSecond in 360.0..440.0, "$perSecond zero crossings a second")
    }

    /** U-G28 / U-G1: Save writes through the export path (no copy on the screen's thread), the name is the title. */
    @Test
    fun saving_the_text_uses_the_title() = runComposeUiTest {
        val host = FakeHost(withModel = false)
        val jobs = jobs(host)
        var done = false
        jobs.importFiles(listOf(picked(jfk()))) { _, _ -> done = true }
        waitUntil(timeoutMillis = 15_000) { done }
        val id = jobs.recs.list()[0].id
        jobs.recs.rename(id, "Bio: cells?")
        assertEquals("Bio  cells.wav" to "audio/wav", jobs.exportName("wav:$id")) // pinned: characters a file name can't hold become spaces
        val b = java.io.ByteArrayOutputStream()
        jobs.produce("wav:$id", b)
        assertEquals(File(jobs.recs.audioPath(id)).length(), b.size().toLong())
    }
}
