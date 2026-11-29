package com.jurisgames.graba.ui

import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A new recording id: the clock and a random part (the core refuses anything else as a folder name). */
fun newId(): String {
    val t = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
    val r = (1..4).map { "abcdefghijkmnpqrstuvwxyz23456789".random() }.joinToString("")
    return "$t-$r"
}

/** "Recording 29 Nov 14:05", in the person's language (APP-RULE 220: nouns and the date). */
fun defaultTitle(at: Long): String {
    val loc = if (Lang.spanish) Locale.forLanguageTag("es-419") else Locale.ENGLISH
    return tr("Recording {date}", "date" to SimpleDateFormat("d MMM HH:mm", loc).format(Date(at)))
}

/** The app's settings, on this device only. */
class Settings(private val dir: File) {
    private fun read(k: String) = runCatching { File(dir, "setting_$k").readText().trim() }.getOrNull()
    private fun write(k: String, v: String) = runCatching { File(dir, "setting_$k").writeText(v) }
    /** "base" (quick) or "small" (more exact). */
    var model: String
        get() = read("model")?.takeIf { it == "base" || it == "small" } ?: "base"
        set(v) { write("model", v) }
    /** The language recordings are in by default: the app's own language unless changed ("" = find it out). */
    var lang: String
        get() = read("lang") ?: if (Lang.spanish) "es" else "en"
        set(v) { write("lang", v) }
}

/** Everything that runs longer than a tap: recording, getting the model, transcribing. One per app. */
class Jobs(val host: Host, val recs: Recordings, private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)) {
    val settings = Settings(host.appFiles)
    /** Bumped whenever the list of recordings or their words change, so screens read again. */
    var version by mutableStateOf(0)
        private set
    fun changed() { version++ }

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
    private var mic: Mic? = null
    private var writer: Recorder? = null
    @Volatile private var takeBlocks = false
    /** The last thing that went wrong while recording (disk full), shown by the screen. */
    var recProblem by mutableStateOf<String?>(null)

    fun startRecording(done: (String?, MicTrouble?) -> Unit) {
        if (recId != null) return done(recId, null)
        // 30 minutes of room at least (1.9 MB a minute), or say so before starting
        if (host.freeBytes() < 60L * 1024 * 1024) {
            recProblem = tr("This device is almost full: free some space to record.")
            return done(null, null)
        }
        val id = newId()
        val now = System.currentTimeMillis()
        host.openMic({ block, n -> onBlock(block, n) }) { m, why ->
            if (m == null) return@openMic done(null, why)
            try {
                val path = recs.create(id, defaultTitle(now), now, settings.lang)
                writer = Recorder.open(path, m.rate.toUInt())
            } catch (e: Exception) {
                m.stop()
                recProblem = userError(e)
                return@openMic done(null, null)
            }
            mic = m
            recId = id
            recMs = 0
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
            w.append(block.copyOf(n).toList())
        } catch (e: Exception) {
            takeBlocks = false
            scope.launch { recProblem = userError(e); stopRecording() }
            return
        }
        scope.launch { recMs = ms.toLong(); level = peak / 32768f }
    }

    fun pause() {
        takeBlocks = false
        paused = true
        level = 0f
        runCatching { writer?.flush() }
        host.keepRunning("mic", tr("Recording paused"))
    }

    fun resume() {
        paused = false
        takeBlocks = true
        host.keepRunning("mic", tr("Recording"))
    }

    fun mark() {
        if (recId == null) return
        marks = marks + recMs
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
        recId = null
        paused = false
        level = 0f
        host.keepRunning("mic", null)
        changed()
        return id
    }

    // ---------- bringing in sound files ----------
    /** The file being brought in, and how far (0..1). */
    var importing by mutableStateOf<String?>(null)
        private set
    var importShare by mutableStateOf(0f)
        private set

    /**
     * Brings in sound files one by one; [done] gets the new id when there was exactly one that worked, and the names
     * of files that couldn't be used (APP-RULE 207: named, never dropped silently). Words start when the model is here.
     */
    fun importFiles(list: List<Picked>, done: (String?, List<String>) -> Unit) {
        if (list.isEmpty() || importing != null) return
        scope.launch {
            val ok = mutableListOf<String>()
            val bad = mutableListOf<String>()
            for (p in list) {
                importing = p.name
                importShare = 0f
                val id = withContext(Dispatchers.IO) { importOne(host, this@Jobs, p) { s -> scope.launch { importShare = s }; true } }
                if (id != null) ok += id else bad += p.name
                changed()
            }
            importing = null
            if (haveModel()) ok.forEach { transcribe(it) }
            done(ok.singleOrNull(), bad)
        }
    }

    // ---------- the speech model ----------
    /** Bytes so far while the model downloads; null when no download runs. */
    var downloading by mutableStateOf<Long?>(null)
        private set
    private var download: Job? = null
    @Volatile private var stopDownload = false
    var downloadProblem by mutableStateOf<String?>(null)

    fun modelInfo(key: String = settings.model) = models().first { it.key == key }
    fun modelFile(key: String = settings.model) = File(File(host.appFiles, "models"), modelInfo(key).file)
    /** The model is on this device (checked once per start, then trusted). */
    fun haveModel(key: String = settings.model): Boolean = checked.contains(key) || modelFile(key).let { f ->
        f.isFile && f.length() == modelInfo(key).bytes.toLong() && modelOk(f.path, key).also { if (it) checked += key }
    }
    private val checked = mutableSetOf<String>()

    fun getModel(key: String = settings.model, then: () -> Unit) {
        if (download != null) return
        stopDownload = false
        downloadProblem = null
        downloading = 0
        val info = modelInfo(key)
        download = scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val f = modelFile(key)
                f.parentFile.mkdirs()
                val part = File(f.path + ".part")
                val got = runCatching { host.download(info.url, part) { n -> scope.launch { downloading = n }; !stopDownload } }.getOrDefault(false)
                if (got && modelOk(part.path, key)) { f.delete(); part.renameTo(f) } else { part.delete(); false }
            }
            downloading = null
            download = null
            if (ok) { checked += key; then() } else if (!stopDownload) downloadProblem = tr("The download didn't finish. Check the connection and try again.")
        }
    }

    fun cancelDownload() { stopDownload = true }

    // ---------- transcribing ----------
    /** Ids waiting for words, in order; the first one is being worked on. */
    var queue by mutableStateOf(listOf<String>())
        private set
    /** Share of the current recording done (0..1). */
    var share by mutableStateOf(0f)
        private set
    /** Estimated time left for the current one, ms (after the first chunk). */
    var leftMs by mutableStateOf<Long?>(null)
        private set
    var textProblem by mutableStateOf<Pair<String, String>?>(null)
    private var worker: Job? = null
    private var stopper: Stopper? = null
    private var engine: Transcriber? = null

    fun transcribe(id: String) {
        if (id in queue) return
        queue = queue + id
        run()
    }

    /** Stops the words for [id] (what was done stays; it goes on later from there). */
    fun stopText(id: String) {
        if (queue.firstOrNull() == id) stopper?.stop()
        queue = queue - id
        if (queue.isEmpty()) host.keepRunning("text", null)
    }

    private fun run() {
        if (worker != null) return
        worker = scope.launch {
            while (queue.isNotEmpty()) {
                val id = queue.first()
                share = 0f
                leftMs = null
                val r = withContext(Dispatchers.Default) { runCatching { work(id) } }
                r.exceptionOrNull()?.let { e -> if (e !is GrException.Stopped) { System.err.println("graba: words stopped: " + e); textProblem = id to userError(e) } }
                queue = queue - id
                changed()
            }
            host.keepRunning("text", null)
            worker = null
        }
    }

    private fun work(id: String) {
        val key = settings.model
        val e = engine?.takeIf { it.model() == key } ?: Transcriber.load(modelFile(key).path, key).also { engine = it; AppInfo.engine = "whisper $key" }
        val title = runCatching { recs.get(id).title }.getOrDefault("")
        val lang = runCatching { recs.get(id).lang }.getOrDefault("")
        val st = Stopper()
        stopper = st
        val started = System.currentTimeMillis()
        var firstDone = -1L
        while (true) {
            val p = object : Progress {
                override fun on(share: Float): Boolean {
                    scope.launch { this@Jobs.share = share }
                    return !st.stopped()
                }
            }
            scope.launch { host.keepRunning("text", tr("Getting the words: {title}", "title" to title)) }
            val s = e.step(recs, id, lang, 120_000uL, host.threads, p, st)
            if (firstDone < 0) firstDone = s.doneMs.toLong()
            val spent = System.currentTimeMillis() - started
            val done = s.doneMs.toLong() - firstDone
            val left = s.totalMs.toLong() - s.doneMs.toLong()
            scope.launch {
                share = if (s.totalMs > 0uL) s.doneMs.toFloat() / s.totalMs.toFloat() else 1f
                leftMs = if (done > 0) spent * left / done else null
                changed()
            }
            if (s.finished || st.stopped()) break
        }
    }
}

/** What an error says to the person: the reason in plain words and what to do next; raw engine text never shows. */
fun userError(e: Throwable?): String = when (e) {
    is GrException.NotAudio -> tr("This file has no sound Graba can read.")
    is GrException.Disk -> tr("The file couldn't be written: the device may be full.")
    is GrException.TooLong -> tr("This recording is too long. Stop and start a new one.")
    is GrException.NoModel -> tr("The speech model is damaged. Get it again in Settings.")
    is GrException.Engine -> tr("The speech engine stopped. Try again.")
    is GrException.Damaged -> tr("This recording's saved words can't be read.")
    is OutOfMemoryError -> tr("This device ran out of memory for that. Close other apps and try again.")
    else -> tr("Something went wrong. Try again.")
}
