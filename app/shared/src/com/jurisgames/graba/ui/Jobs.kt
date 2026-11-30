package com.jurisgames.graba.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jurisgames.graba.core.GrException
import com.jurisgames.graba.core.Progress
import com.jurisgames.graba.core.Recorder
import com.jurisgames.graba.core.Recordings
import com.jurisgames.graba.core.Stopper
import com.jurisgames.graba.core.Transcriber
import com.jurisgames.graba.core.models
import com.jurisgames.graba.core.modelOk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A new recording id: the clock and a random part (the core refuses anything else as a folder name). */
fun newId(): String {
    val t = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    val r = (1..4).map { "abcdefghijkmnpqrstuvwxyz23456789".random() }.joinToString("")
    return "$t-$r"
}

private fun dateLoc() = if (Lang.spanish) Locale.forLanguageTag("es-419") else Locale.ENGLISH

/** "Recording 29 Nov 14:05", in the person's language (APP-RULE 220: nouns and the date). */
fun defaultTitle(at: Long): String = tr("Recording {date}", "date" to SimpleDateFormat("d MMM HH:mm", dateLoc()).format(Date(at)))

/**
 * The name a brought-in file gets: its own name, except WhatsApp's "PTT-20261129-WA0003" voice notes and
 * "AUD-..." audios, which become "Voice note 29 Nov" (U-G24).
 */
fun importTitle(fileName: String, now: Long): String {
    val base = fileName.substringBeforeLast('.').trim()
    Regex("""^(PTT|AUD)-(\d{8})-WA\d+""").find(base)?.let { m ->
        val day = runCatching { SimpleDateFormat("yyyyMMdd", Locale.ROOT).parse(m.groupValues[2]) }.getOrNull() ?: Date(now)
        return tr("Voice note {date}", "date" to SimpleDateFormat("d MMM", dateLoc()).format(day))
    }
    return base.ifBlank { defaultTitle(now) }
}

/** The app's settings, on this device only. */
class Settings(private val dir: File) {
    private fun read(k: String) = runCatching { File(dir, "setting_$k").readText().trim() }.getOrNull()
    private fun write(k: String, v: String) = runCatching { File(dir, "setting_$k").writeText(v) }
    /** "base" (quick) or "small" (more exact). */
    var model: String
        get() = read("model")?.takeIf { it == "base" || it == "small" } ?: "base"
        set(v) { write("model", v) }
    /**
     * The language recordings are in: "" = found out from the sound (U-G2: a Spanish voice note on an English phone
     * must not be written as English), or one chosen in Settings.
     */
    var lang: String
        get() = read("lang") ?: ""
        set(v) { write("lang", v) }
}

/** Something to tell the person, with an optional action (the screen shows it as a toast). */
class Notice(val text: String, val action: String? = null, val onAction: () -> Unit = {})

/** About 1.92 MB a minute: 16 kHz, 16-bit mono WAV. */
const val BYTES_A_MINUTE = 1_920_000L

/** Everything that runs longer than a tap: recording, getting the model, transcribing, exports. One per app. */
class Jobs(val host: Host, val recs: Recordings, private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)) {
    val settings = Settings(host.appFiles)
    private val root = File(host.appFiles, "graba")
    /** Bumped whenever the list of recordings or their words change, so screens read again. */
    var version by mutableStateOf(0)
        private set
    fun changed() { version++ }

    var notice by mutableStateOf<Notice?>(null)
    fun say(text: String, action: String? = null, onAction: () -> Unit = {}) { notice = Notice(text, action, onAction) }
    /** A recording to open (a tapped "words ready" notification). */
    var openRequest by mutableStateOf<String?>(null)
    /** What was last searched for, so Back from a hit comes back to the same list (U-G20). */
    var lastSearch by mutableStateOf("")

    private fun folder(id: String) = File(recs.audioPath(id)).parentFile

    init {
        scope.launch {
            // a recording that was cut short (the app was closed while it recorded): the sound and marks are kept
            val cut = withContext(Dispatchers.IO) {
                runCatching { recs.list() }.getOrDefault(emptyList()).filter { r -> File(folder(r.id), "recording").let { f -> f.exists().also { if (it) f.delete() } } }
            }
            for (r in cut) say(tr("A recording was cut short at {time}. What was recorded is kept: {title}", "time" to durationText(r.durationMs.toLong()), "title" to r.title))
            // the models are checked once, off the screen's thread (U-G19)
            withContext(Dispatchers.IO) {
                for (m in models()) {
                    val f = modelFile(m.key)
                    val ok = f.isFile && f.length() == m.bytes.toLong() && runCatching { modelOk(f.path, m.key) }.getOrDefault(false)
                    if (f.isFile && !ok && f.length() == m.bytes.toLong()) f.delete()
                    withContext(Dispatchers.Main) { modelState[m.key] = ok }
                }
            }
            modelsChecked = true
            resumeQueue()
        }
    }

    // ---------- recording ----------
    var recId by mutableStateOf<String?>(null)
        private set
    var recMs by mutableStateOf(0L)
        private set
    var level by mutableStateOf(0f)
        private set
    var paused by mutableStateOf(false)
        private set
    var marks by mutableStateOf(listOf<Long>())
        private set
    /** Nothing heard for 10 s while recording (a muted headset, Windows' microphone switch off). */
    var recQuiet by mutableStateOf(false)
        private set
    /** Minutes of room left on the device, when under half an hour. */
    var recRoomMin by mutableStateOf<Int?>(null)
        private set
    private var lastHeardMs = 0L
    private var lastRoomCheck = 0L
    private var mic: Mic? = null
    private var writer: Recorder? = null
    @Volatile private var takeBlocks = false
    /** The last thing that went wrong while recording (disk full), shown by the screen. */
    var recProblem by mutableStateOf<String?>(null)

    fun startRecording(done: (String?, MicTrouble?) -> Unit) {
        if (recId != null) return done(recId, null)
        // 30 minutes of room at least, or say so before starting
        if (host.freeBytes() < 30 * BYTES_A_MINUTE) {
            recProblem = tr("This device is almost full: free some space to record.")
            return done(null, null)
        }
        val id = newId()
        val now = System.currentTimeMillis()
        host.openMic({ block, n -> onBlock(block, n) }) { m, why ->
            if (m == null) return@openMic done(null, why)
            try {
                val path = recs.create(id, defaultTitle(now), now, settings.lang)
                // says "being recorded" until Stop: a recording cut short is told about at the next start (U-G7)
                File(File(path).parentFile, "recording").writeText(now.toString())
                writer = Recorder.open(path, m.rate.toUInt())
            } catch (e: Exception) {
                m.stop()
                recProblem = userError(e)
                return@openMic done(null, null)
            }
            mic = m
            recId = id
            recMs = 0
            lastHeardMs = 0
            lastRoomCheck = 0
            recQuiet = false
            recRoomMin = null
            marks = emptyList()
            paused = false
            recProblem = null
            takeBlocks = true
            host.keepRunning("mic", tr("Recording"))
            changed()
            done(id, null)
        }
    }

    // the mic's own thread
    private fun onBlock(block: ShortArray, n: Int) {
        if (!takeBlocks) return
        val w = writer ?: return
        var peak = 0
        for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(block[i].toInt()))
        val ms = try {
            w.append(block.copyOf(n).toList()).toLong()
        } catch (e: Exception) {
            takeBlocks = false
            scope.launch { recProblem = userError(e); stopAndKeep() }
            return
        }
        if (peak > 150) lastHeardMs = ms
        val room = if (ms - lastRoomCheck >= 10_000) { lastRoomCheck = ms; (host.freeBytes() / BYTES_A_MINUTE).toInt() } else null
        scope.launch {
            recMs = ms
            level = peak / 32768f
            recQuiet = ms - lastHeardMs > 10_000
            if (room != null) recRoomMin = room.takeIf { it < 30 }
        }
    }

    fun pause() {
        if (recId == null || paused) return
        takeBlocks = false
        paused = true
        level = 0f
        recQuiet = false
        runCatching { writer?.flush() }
        host.keepRunning("mic", tr("Recording paused"))
    }

    fun resume() {
        if (recId == null || !paused) return
        paused = false
        lastHeardMs = recMs
        takeBlocks = true
        host.keepRunning("mic", tr("Recording"))
    }

    /** A mark at the time now; kept in the recording at once, so a recording cut short keeps its marks (U-G7). */
    fun mark() {
        val id = recId ?: return
        marks = marks + recMs
        val m = marks
        scope.launch(Dispatchers.IO) { runCatching { writer?.flush(); recs.setMarks(id, m.map { it.toULong() }) } }
    }

    /** Stops and keeps the recording; returns its id. */
    fun stopRecording(): String? {
        val id = recId ?: return null
        takeBlocks = false
        mic?.stop()
        mic = null
        runCatching { writer?.finish() }
        writer = null
        runCatching { if (marks.isNotEmpty()) recs.setMarks(id, marks.map { it.toULong() }) }
        runCatching { File(folder(id), "recording").delete() }
        recId = null
        paused = false
        level = 0f
        recQuiet = false
        recRoomMin = null
        host.keepRunning("mic", null)
        changed()
        return id
    }

    /** "Stop and keep" (the screen's button and the notification's): the words start when the model is here. */
    fun stopAndKeep(): String? {
        val id = stopRecording() ?: return null
        if (haveModel() || !modelsChecked) transcribe(id)
        return id
    }

    /** Deletes a recording (to the trash, for Undo); refuses the one being recorded (U-G5). True when it went. */
    fun delete(id: String): Boolean {
        if (id == recId) return false
        stopText(id)
        val ok = runCatching { recs.delete(id) }.isSuccess
        changed()
        return ok
    }

    // ---------- bringing in sound files ----------
    /** The file being brought in, and how far (0..1). */
    var importing by mutableStateOf<String?>(null)
        private set
    var importShare by mutableStateOf(0f)
        private set
    private val importsWaiting = ArrayDeque<Pair<List<Picked>, (String?, List<String>) -> Unit>>()
    /** Which file of how many is coming in now (APP-RULES 286: "2 of 6"). */
    var importAt by mutableStateOf(0)
        private set
    var importOf by mutableStateOf(0)
        private set
    @Volatile private var stopImports = false

    /** Stop bringing files in: the one coming in now is let go, it and the rest are offered again (APP-RULES 286). */
    fun stopImporting() { if (importing != null) stopImports = true }

    /**
     * Brings in sound files one by one; [done] gets the new id when there was exactly one that worked, and the names
     * of files that couldn't be used (APP-RULE 207: named, never dropped silently). Words start when the model is here.
     * Files that arrive while others come in wait their turn (U-G25).
     */
    fun importFiles(list: List<Picked>, done: (String?, List<String>) -> Unit) {
        if (list.isEmpty()) return
        if (importing != null) { importsWaiting.addLast(list to done); return }
        importing = list.first().name
        stopImports = false
        scope.launch {
            val ok = mutableListOf<String>()
            val bad = mutableListOf<String>()
            val rest = mutableListOf<Picked>()
            for ((i, p) in list.withIndex()) {
                // checked before each file, and inside one through its progress (APP-RULES 286)
                if (stopImports) { rest += list.drop(i); break }
                importing = p.name
                importAt = i + 1
                importOf = list.size
                importShare = 0f
                val id = withContext(Dispatchers.IO) { importOne(host, this@Jobs, p) { s -> scope.launch { importShare = s }; !stopImports } }
                if (id != null) ok += id else if (stopImports) { rest += list.drop(i); break } else bad += p.name
                changed()
            }
            importing = null
            if (rest.isNotEmpty()) {
                // what waited behind the stopped batch is offered with it, not brought in behind the person's back
                while (importsWaiting.isNotEmpty()) rest += importsWaiting.removeFirst().first
                stopImports = false
                val all = rest.toList()
                say(tr("Stopped: {n} of {m} brought in.", "n" to ok.size, "m" to ok.size + bad.size + all.size), tr("Bring in the rest")) { importFiles(all, done) }
            }
            if (haveModel() || !modelsChecked) ok.forEach { transcribe(it) }
            done(ok.singleOrNull(), bad)
            importsWaiting.removeFirstOrNull()?.let { (l, d) -> importFiles(l, d) }
        }
    }

    // ---------- the speech model ----------
    /** Bytes so far while the model downloads; null when no download runs. */
    var downloading by mutableStateOf<Long?>(null)
        private set
    /** The model being downloaded. */
    var downloadKey by mutableStateOf<String?>(null)
        private set
    private var download: Job? = null
    @Volatile private var stopDownload = false
    var downloadProblem by mutableStateOf<String?>(null)
    /** Which models are on this device and whole (checked once at start, off the screen's thread). */
    private val modelState = mutableStateMapOf<String, Boolean>()
    var modelsChecked by mutableStateOf(false)
        private set

    fun modelInfo(key: String = settings.model) = models().first { it.key == key }
    fun modelFile(key: String = settings.model) = File(File(host.appFiles, "models"), modelInfo(key).file)
    fun haveModel(key: String = settings.model): Boolean = modelState[key] == true

    fun removeModel(key: String) {
        modelFile(key).delete()
        modelState[key] = false
        changed()
    }

    /** Recordings with no words, or words only part of the way (the ones a new model can do). */
    fun withoutWords(): List<String> = runCatching { recs.list() }.getOrDefault(emptyList())
        .filter { it.id != recId && it.id !in queue && (it.durationMs == 0uL || it.textDoneMs < it.durationMs) }.map { it.id }

    /**
     * Downloads the model (APP-RULES 253/254: its size was said first; Cancel; the screen stays on). A cut download
     * goes on from where it stopped next time. When it ends, [then] runs, and the other recordings without words
     * are offered (U-G3).
     */
    fun getModel(key: String = settings.model, then: () -> Unit) {
        if (download != null) return
        val info = modelInfo(key)
        val part = File(modelFile(key).path + ".part")
        val need = info.bytes.toLong() - (if (part.isFile) part.length() else 0L)
        if (host.freeBytes() < need + 20_000_000L) {
            downloadProblem = tr("There isn't room for the speech model: it needs {size} free. Free some space and try again.", "size" to sizeLabel(info.bytes.toLong()))
            return
        }
        stopDownload = false
        downloadProblem = null
        downloading = if (part.isFile) part.length() else 0
        downloadKey = key
        host.screenOn(true)
        download = scope.launch {
            val got = withContext(Dispatchers.IO) {
                val f = modelFile(key)
                f.parentFile.mkdirs()
                if (part.isFile && part.length() > info.bytes.toLong()) part.delete()
                val r = host.download(info.url, part) { n -> scope.launch { downloading = n }; !stopDownload }
                when {
                    r != Got.Done -> r
                    modelOk(part.path, key) -> { f.delete(); if (part.renameTo(f)) Got.Done else Got.Disk }
                    else -> { part.delete(); Got.Network }
                }
            }
            downloading = null
            downloadKey = null
            download = null
            host.screenOn(false)
            when (got) {
                Got.Done -> {
                    modelState[key] = true
                    changed()
                    then()
                    val others = withoutWords()
                    if (others.isNotEmpty()) say(plural(others.size, "The speech model is ready. 1 more recording isn't transcribed yet.", "The speech model is ready. {n} more recordings aren't transcribed yet."),
                        tr("Transcribe")) { others.forEach { transcribe(it) } }
                }
                Got.Network -> downloadProblem = tr("The download stopped: the connection was lost. Try again: it goes on from where it stopped.")
                Got.Disk -> downloadProblem = tr("The speech model couldn't be saved: the device may be full. Free some space and try again.")
                Got.Stopped -> {}
            }
        }
    }

    fun cancelDownload() { stopDownload = true }

    // ---------- transcribing ----------
    /** Ids waiting for words, in order; the first one is being worked on. Kept on disk: it goes on after a restart. */
    var queue by mutableStateOf(listOf<String>())
        private set
    /** Share of the current recording done (0..1). */
    var share by mutableStateOf(0f)
        private set
    /** Estimated time left for the current one, ms (after the first chunk). */
    var leftMs by mutableStateOf<Long?>(null)
        private set
    /** The language found out from the sound, for recordings set to "find out" (shown with "Change", U-G2). */
    val heard = mutableStateMapOf<String, String>()
    var textProblem by mutableStateOf<Pair<String, String>?>(null)
    private var worker: Job? = null
    @Volatile private var workingOn: String? = null
    private var stopper: Stopper? = null
    private var engine: Transcriber? = null
    private val queueFile = File(host.appFiles, "queue.txt")
    private val stepFile = File(host.appFiles, "step.txt")

    private fun putQueue(q: List<String>) {
        queue = q
        runCatching { if (q.isEmpty()) queueFile.delete() else queueFile.writeText(q.joinToString("\n")) }
    }

    /** At start: what was waiting for words goes on (U-G6), unless the same piece stopped the app twice. */
    private fun resumeQueue() {
        val ids = runCatching { queueFile.readLines().map { it.trim() }.filter { it.isNotEmpty() } }.getOrDefault(emptyList())
        if (ids.isEmpty()) return
        val known = runCatching { recs.list().map { it.id }.toSet() }.getOrDefault(emptySet())
        val bad = runCatching { stepFile.readText().split(" ") }.getOrNull()?.takeIf { it.size == 3 && (it[2].toIntOrNull() ?: 0) >= 2 }?.get(0)
        val go = ids.filter { it in known && it != bad }
        putQueue(emptyList())
        if (bad != null) {
            runCatching { stepFile.delete() }
            val t = runCatching { recs.get(bad).title }.getOrDefault("")
            say(tr("Transcribing {title} stopped Graba twice at the same place. Open it to try again.", "title" to t))
        }
        if (haveModel()) go.forEach { transcribe(it) }
    }

    fun transcribe(id: String) {
        if (id in queue || id == recId) return
        putQueue(queue + id)
        run()
    }

    /** Stops the words for [id] (what was done stays; it goes on later from there). */
    fun stopText(id: String) {
        if (queue.firstOrNull() == id) stopper?.stop()
        if (id in queue) putQueue(queue - id)
        if (queue.isEmpty()) host.keepRunning("text", null)
    }

    /** Starts the words of [id] again in another language (the "Not Spanish? Change" of U-G2). */
    fun redoIn(id: String, lang: String) {
        stopText(id)
        scope.launch {
            // the running step ends at its next progress call; then the words are dropped and started again
            while (workingOn == id) kotlinx.coroutines.delay(50)
            runCatching { recs.setLang(id, lang); recs.clearText(id) }
            heard.remove(id)
            changed()
            if (haveModel()) transcribe(id)
        }
    }

    private fun run() {
        if (worker != null) return
        worker = scope.launch {
            // right after start the model is still being checked: what comes in meanwhile waits for it, and without a
            // model the cards offer the download instead
            while (!modelsChecked) delay(100)
            if (!haveModel()) putQueue(emptyList())
            while (queue.isNotEmpty()) {
                val id = queue.first()
                share = 0f
                leftMs = null
                val title = runCatching { recs.get(id).title }.getOrDefault("")
                workingOn = id
                val r = withContext(Dispatchers.Default) { runCatching { work(id, title) } }
                workingOn = null
                val e = r.exceptionOrNull()
                // a damaged model: the card offers the download again
                if (e is GrException.NoModel) { modelFile().delete(); modelState[settings.model] = false }
                if (e != null && e !is GrException.Stopped) { System.err.println("graba: words stopped: " + e); textProblem = id to userError(e) }
                if (r.getOrNull() == true && host.inBackground) host.notifyDone(tr("Transcribed: {title}", "title" to title), id)
                if (queue.firstOrNull() == id) putQueue(queue - id)
                changed()
            }
            host.keepRunning("text", null)
            worker = null
        }
    }

    /** Works on [id] until it is done (true) or stopped (false). */
    private fun work(id: String, title: String): Boolean {
        val key = settings.model
        val e = engine?.takeIf { it.model() == key } ?: Transcriber.load(modelFile(key).path, key).also { engine = it; AppInfo.engine = "whisper $key" }
        val auto = runCatching { recs.get(id).lang }.getOrDefault("").isEmpty()
        val st = Stopper()
        stopper = st
        val started = System.currentTimeMillis()
        var firstDone = -1L
        scope.launch { host.keepRunning("text", tr("Transcribing: {title}", "title" to title)) }
        while (true) {
            val p = object : Progress {
                override fun on(share: Float): Boolean {
                    scope.launch { this@Jobs.share = share }
                    return !st.stopped()
                }
            }
            val lang = runCatching { recs.get(id).lang }.getOrDefault("")
            // the piece about to be done is written down first: a piece that stops the app twice isn't tried a third time
            val before = runCatching { recs.get(id).textDoneMs.toLong() }.getOrDefault(0L)
            val prev = runCatching { stepFile.readText().split(" ") }.getOrNull()
            val tries = if (prev != null && prev.size == 3 && prev[0] == id && prev[1] == before.toString()) (prev[2].toIntOrNull() ?: 0) + 1 else 1
            runCatching { stepFile.writeText("$id $before $tries") }
            val s = e.step(recs, id, lang, 120_000uL, host.threads, p, st)
            runCatching { stepFile.delete() }
            if (auto && s.lang.isNotEmpty()) scope.launch { heard[id] = s.lang }
            if (firstDone < 0) firstDone = s.doneMs.toLong()
            val spent = System.currentTimeMillis() - started
            val done = s.doneMs.toLong() - firstDone
            val left = s.totalMs.toLong() - s.doneMs.toLong()
            scope.launch {
                share = if (s.totalMs > 0uL) s.doneMs.toFloat() / s.totalMs.toFloat() else 1f
                leftMs = if (done > 0) spent * left / done else null
                changed()
            }
            if (s.finished) return true
            if (st.stopped()) return false
        }
    }

    // ---------- exports ----------
    /** An export being written ("Saving the sound…") and how far (0..1). */
    var exporting by mutableStateOf<String?>(null)
    var exportShare by mutableStateOf(0f)

    /** The file name and type an export of [kind] gets ("txt:<id>", "srt:<id>", "wav:<id>", "all"). */
    fun exportName(kind: String): Pair<String, String> {
        val k = kind.substringBefore(':')
        if (k == "all") return tr("Graba recordings {date}", "date" to SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())) + ".zip" to "application/zip"
        val id = kind.substringAfter(':')
        val name = runCatching { recs.get(id).title }.getOrDefault("").replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { tr("Recording") }
        return when (k) {
            "txt" -> "$name.txt" to "text/plain"
            "srt" -> "$name.srt" to "application/x-subrip"
            else -> "$name.wav" to "audio/wav"
        }
    }

    /**
     * Writes an export of [kind] into [out] (off the main thread; the screen shows how far). "all" is a backup: every
     * recording's sound, words and details in a .zip that "Bring back a backup" reads (U-G14).
     */
    fun produce(kind: String, out: OutputStream) {
        val k = kind.substringBefore(':')
        val id = kind.substringAfter(':')
        val label = when (k) { "wav" -> tr("Saving the sound…"); "all" -> tr("Saving all recordings…"); else -> tr("Saving…") }
        scope.launch { exporting = label; exportShare = 0f }
        try {
            when (k) {
                "txt" -> out.write(recs.text(id, true).toByteArray())
                "srt" -> out.write(recs.srt(id).toByteArray())
                "wav" -> copyWithProgress(File(recs.audioPath(id)), out)
                "all" -> backup(out)
                else -> error("unknown export $kind")
            }
            out.flush()
        } finally {
            scope.launch { exporting = null }
        }
    }

    private fun copyWithProgress(f: File, out: OutputStream, base: Long = 0, total: Long = f.length()) {
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            var done = 0L
            var last = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                if (done - last > 2_000_000) { last = done; val s = (base + done).toFloat() / total.coerceAtLeast(1); scope.launch { exportShare = s } }
            }
        }
    }

    private fun backup(out: OutputStream) {
        val list = recs.list().filter { it.id != recId }
        val dirs = list.map { folder(it.id) }
        val total = dirs.sumOf { d -> d.listFiles()?.sumOf { it.length() } ?: 0L }
        var base = 0L
        val z = java.util.zip.ZipOutputStream(out)
        z.setLevel(1)
        for ((r, d) in list.zip(dirs)) {
            for (name in listOf("meta.json", "text.json", "audio.wav")) {
                val f = File(d, name)
                if (!f.isFile) continue
                z.putNextEntry(java.util.zip.ZipEntry("Graba/${r.id}/$name"))
                copyWithProgress(f, z, base, total)
                base += f.length()
                z.closeEntry()
            }
            // the words as plain text too, for reading the backup without Graba
            if (r.words > 0u) {
                z.putNextEntry(java.util.zip.ZipEntry("Graba/${r.id}/words.txt"))
                z.write(recs.text(r.id, true).toByteArray())
                z.closeEntry()
            }
        }
        z.finish()
    }

    /** Brings recordings back from a backup .zip: new ones are added, ones already here are left as they are. */
    fun restoreBackup(p: Picked, done: (Int, Int) -> Unit) {
        scope.launch {
            importing = p.name
            importShare = 0f
            val (added, bad) = withContext(Dispatchers.IO) {
                val tmp = File(File(host.appFiles, "incoming").also { it.mkdirs() }, "backup-" + System.nanoTime() + ".zip")
                try {
                    p.copyTo(tmp)
                    readBackup(tmp)
                } catch (e: Exception) {
                    0 to -1
                } finally { tmp.delete() }
            }
            importing = null
            changed()
            done(added, bad)
        }
    }

    private fun readBackup(zip: File): Pair<Int, Int> {
        val want = Regex("""^Graba/([A-Za-z0-9-]{8,40})/(audio\.wav|meta\.json|text\.json)$""")
        val known = recs.list().map { it.id }.toSet()
        var added = 0
        var bad = 0
        java.util.zip.ZipFile(zip).use { z ->
            val byId = z.entries().toList().mapNotNull { e -> want.find(e.name)?.let { m -> Triple(m.groupValues[1], m.groupValues[2], e) } }.groupBy { it.first }
            if (byId.isEmpty()) return 0 to -1
            var i = 0
            for ((id, files) in byId) {
                i++
                val s = i.toFloat() / byId.size
                scope.launch { importShare = s }
                if (id in known || files.none { it.second == "audio.wav" } || files.none { it.second == "meta.json" }) continue
                val dir = File(root, "rec/$id")
                if (dir.exists()) continue
                dir.mkdirs()
                try {
                    for ((_, name, e) in files) z.getInputStream(e).use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
                    recs.get(id) // reads back, or it isn't one of ours
                    added++
                } catch (e: Exception) {
                    dir.deleteRecursively()
                    bad++
                }
            }
        }
        return added to bad
    }
}

/** What an error says to the person: the reason in plain words and what to do next; raw engine text never shows. */
fun userError(e: Throwable?): String = when (e) {
    is GrException.NotAudio -> tr("This file has no sound Graba can read.")
    is GrException.Disk -> tr("The file couldn't be written: the device may be full.")
    is GrException.TooLong -> tr("This recording is too long. Stop and start a new one.")
    is GrException.NoModel -> tr("The speech model is damaged. Open the recording and tap Download to get it again.")
    is GrException.Engine -> tr("The speech engine stopped. Try again.")
    is GrException.Damaged -> tr("This recording's saved words can't be read.")
    is OutOfMemoryError -> tr("This device ran out of memory for that. Close other apps and try again.")
    else -> tr("Something went wrong. Try again.")
}
