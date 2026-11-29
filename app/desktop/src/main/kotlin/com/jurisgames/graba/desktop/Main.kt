package com.jurisgames.graba.desktop

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.jurisgames.graba.core.Recordings
import com.jurisgames.graba.ui.AppInfo
import com.jurisgames.graba.ui.AppTheme
import com.jurisgames.graba.ui.BackHook
import com.jurisgames.graba.ui.GrabaApp
import com.jurisgames.graba.ui.Host
import com.jurisgames.graba.ui.Jobs
import com.jurisgames.graba.ui.Mic
import com.jurisgames.graba.ui.MicTrouble
import com.jurisgames.graba.ui.Picked
import com.jurisgames.graba.ui.Player
import com.jurisgames.graba.ui.darkMode
import com.jurisgames.graba.ui.tr
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.RandomAccessFile
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine

/** This build's version code: the same number as the Android build's versionCode. */
const val VERSION_CODE = 1uL

val AUDIO_EXT = listOf(".wav", ".mp3", ".m4a", ".aac", ".mp4", ".flac", ".ogg", ".oga")

fun picked(f: File) = Picked(f.name) { to -> f.copyTo(to, overwrite = true) }

/**
 * Windows (and other desktops): javax.sound for the microphone and playing, the system's file dialogs. Data lives in
 * the platform's app-data folder; `-Dgr.home=DIR` moves it (tests).
 */
class DesktopHost(private val owner: () -> Frame?) : Host {
    override val appFiles: File = System.getProperty("gr.home")?.let { File(it) } ?: run {
        val appData = System.getenv("APPDATA") ?: (System.getProperty("user.home") + "/.local/share")
        File(appData, "Graba")
    }.apply { mkdirs() }

    /** Writes the exports (set once the jobs exist). */
    lateinit var jobs: Jobs

    override fun openMic(onBlock: (ShortArray, Int) -> Unit, done: (Mic?, MicTrouble?) -> Unit) {
        // 16 kHz if the device gives it, else its usual rates (the core makes them 16 kHz)
        var line: TargetDataLine? = null
        var rate = 0
        var busy = false
        for (r in listOf(16_000, 48_000, 44_100)) {
            val fmt = AudioFormat(r.toFloat(), 16, 1, true, false)
            val info = DataLine.Info(TargetDataLine::class.java, fmt)
            if (!AudioSystem.isLineSupported(info)) continue
            try {
                val l = AudioSystem.getLine(info) as TargetDataLine
                l.open(fmt, r / 5 * 2)
                line = l; rate = r
                break
            } catch (e: LineUnavailableException) { busy = true } catch (e: Exception) { busy = true }
        }
        val l = line ?: return done(null, if (busy) MicTrouble.Busy else MicTrouble.Missing)
        l.start()
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        val t = Thread({
            val bytes = ByteArray(rate / 10 * 2)
            val shorts = ShortArray(rate / 10)
            while (on.get()) {
                val n = l.read(bytes, 0, bytes.size)
                if (n <= 0) continue
                for (i in 0 until n / 2) shorts[i] = ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort()
                onBlock(shorts, n / 2)
            }
            l.stop(); l.close()
        }, "graba-mic").apply { isDaemon = true; start() }
        done(object : Mic {
            override val rate = rate
            override fun stop() { on.set(false); t.join(1000) }
        }, null)
    }

    /** Plays a 16 kHz WAV by streaming it to the sound card from a position of our own. */
    override fun player(path: String): Player = WavPlayer(File(path))

    private fun choose(title: String, multiple: Boolean, ext: List<String>): List<File> {
        val d = FileDialog(owner(), title, FileDialog.LOAD)
        d.isMultipleMode = multiple
        d.setFilenameFilter { _, name -> ext.any { name.lowercase().endsWith(it) } }
        if (System.getProperty("os.name").lowercase().contains("win")) d.file = ext.joinToString(";") { "*$it" }
        d.isVisible = true
        return d.files.toList()
    }

    override fun pickAudio(done: (List<Picked>) -> Unit) = done(choose(tr("Open an audio file"), true, AUDIO_EXT).map(::picked))

    override fun pickBackup(done: (Picked?) -> Unit) = done(choose(tr("Bring back saved recordings"), false, listOf(".zip")).firstOrNull()?.let(::picked))

    override fun save(suggested: String, mime: String, kind: String, done: (String?) -> Unit) {
        val d = FileDialog(owner(), tr("Save"), FileDialog.SAVE)
        d.file = suggested
        d.isVisible = true
        val name = d.file ?: return done(null)
        val ext = suggested.substringAfterLast('.', "")
        val f = File(d.directory, if (ext.isEmpty() || name.lowercase().endsWith(".$ext")) name else "$name.$ext")
        // written next to the target first, then moved over it, off the window's thread (a long sound never freezes
        // it, U-G1/U-G17): a failed write never leaves half a file
        Thread({
            val tmp = File(f.parentFile, f.name + ".part")
            val ok = runCatching {
                tmp.outputStream().use { jobs.produce(kind, it) }
                java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }.isSuccess
            if (!ok) tmp.delete()
            javax.swing.SwingUtilities.invokeLater {
                if (ok) done(f.parentFile.path) else { done(null); jobs.say(tr("The file couldn't be written: the device may be full.")) }
            }
        }, "graba-save").apply { isDaemon = true; start() }
    }

    // Windows has no share sheet a plain desktop app can call simply: the file goes on the clipboard (pastes as a file
    // into mail, chat or Explorer) and its folder opens with it selected (APP-RULE 227)
    override fun share(name: String, mime: String, from: File) {
        runCatching {
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(FileOnClipboard(from), null)
            if (System.getProperty("os.name").startsWith("Windows")) ProcessBuilder("explorer.exe", "/select,", from.absolutePath).start()
            else java.awt.Desktop.getDesktop().open(from.parentFile)
        }
    }

    override val shareNote: String get() = tr("Copied. Paste it with Ctrl+V into an email, a chat or a folder.")

    override fun copyText(text: String) {
        runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null) }
    }

    override fun openUrl(url: String) {
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
    }
}

/** A file on the clipboard, as Explorer puts one there (pastes as the file, or as its path in a text box). */
class FileOnClipboard(private val f: File) : java.awt.datatransfer.Transferable {
    private val flavors = arrayOf(java.awt.datatransfer.DataFlavor.javaFileListFlavor, java.awt.datatransfer.DataFlavor.stringFlavor)
    override fun getTransferDataFlavors() = flavors.clone()
    override fun isDataFlavorSupported(flavor: java.awt.datatransfer.DataFlavor) = flavor in flavors
    override fun getTransferData(flavor: java.awt.datatransfer.DataFlavor): Any = when (flavor) {
        java.awt.datatransfer.DataFlavor.javaFileListFlavor -> listOf(f)
        java.awt.datatransfer.DataFlavor.stringFlavor -> f.absolutePath
        else -> throw java.awt.datatransfer.UnsupportedFlavorException(flavor)
    }
}

/**
 * Time-stretches 16 kHz mono speech without changing its pitch (WSOLA): each 20 ms of output is the input piece near
 * where it should be that best continues the last one, cross-faded in. [speed] 1.5 = an hour in 40 minutes (U-G17).
 */
class Stretcher(private val read: (Long, ShortArray) -> Unit, startSample: Long, private val speed: Double) {
    private val hs = 320
    private val delta = 120
    private var ip = startSample.toDouble()
    private var tail = ShortArray(hs).also { read(startSample, it) }
    private val win = ShortArray(2 * hs + 2 * delta)
    /** The input sample the output has reached. */
    val inputAt: Long get() = ip.toLong()

    init { ip += hs * speed }

    /** The next 20 ms of output (320 samples) into [out]. */
    fun next(out: ShortArray) {
        val nominal = ip.toLong()
        read(nominal - delta, win)
        var best = 0
        var bestC = -Double.MAX_VALUE
        for (k in 0..2 * delta step 2) {
            var c = 0.0
            var e = 1.0
            for (j in 0 until hs step 2) { val w = win[k + j].toDouble(); c += tail[j] * w; e += w * w }
            val score = c / Math.sqrt(e)
            if (score > bestC) { bestC = score; best = k }
        }
        for (j in 0 until hs) {
            val f = j.toFloat() / hs
            out[j] = (tail[j] * (1 - f) + win[best + j] * f).toInt().coerceIn(-32768, 32767).toShort()
        }
        System.arraycopy(win, best + hs, tail, 0, hs)
        ip += hs * speed
    }
}

/** Streams a 16 kHz mono WAV to the sound card on a thread; position counts what was heard. */
class WavPlayer(private val f: File) : Player {
    @Volatile private var at = 0L // ms
    @Volatile private var on = false
    @Volatile private var gone = false
    @Volatile private var rate = 1f
    private var t: Thread? = null
    private val samples = (f.length() - 44).coerceAtLeast(0) / 2
    private val total = samples * 1000 / 16_000
    override val position: Long get() = at
    override val playing: Boolean get() = on

    override fun play() {
        if (on || gone) return
        on = true
        t = Thread({
            val fmt = AudioFormat(16_000f, 16, 1, true, false)
            val line = runCatching { (AudioSystem.getLine(DataLine.Info(SourceDataLine::class.java, fmt)) as SourceDataLine).also { it.open(fmt, 6400); it.start() } }.getOrNull()
            if (line == null) { on = false; return@Thread }
            RandomAccessFile(f, "r").use { raf ->
                val speed = rate.toDouble()
                fun heardMs(inputSample: Long) = ((inputSample - (line.bufferSize - line.available()) / 2 * speed) * 1000 / 16_000).toLong().coerceIn(0, total)
                if (speed == 1.0) {
                    val buf = ByteArray(3200) // 100 ms
                    var pos = at * 16
                    raf.seek(44 + pos * 2)
                    while (on) {
                        val n = raf.read(buf)
                        if (n <= 0) break
                        line.write(buf, 0, n)
                        pos += n / 2
                        at = heardMs(pos)
                    }
                } else {
                    val bytes = ByteArray(4096)
                    val read: (Long, ShortArray) -> Unit = { start, into ->
                        into.fill(0)
                        val from = start.coerceAtLeast(0)
                        val skip = (from - start).toInt()
                        if (from < samples && skip < into.size) {
                            raf.seek(44 + from * 2)
                            var i = skip
                            while (i < into.size) {
                                val want = minOf((into.size - i) * 2, bytes.size)
                                val n = raf.read(bytes, 0, want)
                                if (n <= 0) break
                                for (k in 0 until n / 2) into[i + k] = ((bytes[2 * k].toInt() and 0xff) or (bytes[2 * k + 1].toInt() shl 8)).toShort()
                                i += n / 2
                            }
                        }
                    }
                    val s = Stretcher(read, at * 16, speed)
                    val out = ShortArray(320)
                    val outB = ByteArray(640)
                    while (on && s.inputAt < samples) {
                        s.next(out)
                        for (k in out.indices) { outB[2 * k] = out[k].toInt().toByte(); outB[2 * k + 1] = (out[k].toInt() shr 8).toByte() }
                        line.write(outB, 0, outB.size)
                        at = heardMs(s.inputAt)
                    }
                }
                if (on) at = total
            }
            line.drain(); line.stop(); line.close()
            on = false
        }, "graba-play").apply { isDaemon = true; start() }
    }

    override fun pause() { on = false; t?.join(500) }
    override fun seek(ms: Long) {
        val was = on
        pause()
        at = ms.coerceIn(0, total)
        if (was) play()
    }
    override fun speed(x: Float) {
        rate = x
        if (on) seek(at)
    }
    override fun release() { gone = true; pause() }
}

fun main(args: Array<String>) {
    System.getProperty("compose.application.resources.dir")?.let { res ->
        if (System.getProperty("jna.library.path") == null) System.setProperty("jna.library.path", res)
    }
    AppInfo.version = "1.0.0 desktop"
    // `Graba --check`: the packaged app's launch test: the bridge loads and answers, then exit 0, or 1; no window
    if ("--check" in args) {
        val ok = runCatching { com.jurisgames.graba.core.models().isNotEmpty() }.getOrDefault(false)
        System.err.println("graba check: bridge ${if (ok) "ok" else "failed"}")
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    var frame: Frame? = null
    val host = DesktopHost { frame }
    val given = args.filter { !it.startsWith("--") }.map(::File).filter { f -> f.isFile && AUDIO_EXT.any { f.name.lowercase().endsWith(it) } }
    // one Graba at a time: a second start (a double-clicked sound file) hands its files to the open one and ends,
    // instead of cleaning folders the first one is using (U-G27)
    val handoff = File(host.appFiles, "handoff").apply { mkdirs() }
    val lock = runCatching {
        java.nio.channels.FileChannel.open(File(host.appFiles, "running.lock").toPath(), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE).tryLock()
    }.getOrNull()
    if (lock == null) {
        runCatching { File(handoff, "${System.nanoTime()}.txt").writeText(given.joinToString("\n") { it.absolutePath } + "\n") }
        kotlin.system.exitProcess(0)
    }
    handoff.listFiles()?.forEach { it.delete() }
    val recs = Recordings.open(File(host.appFiles, "graba").path)
    runCatching { recs.emptyTrash() }
    File(host.appFiles, "incoming").listFiles()?.forEach { it.deleteRecursively() }
    File(host.appFiles, "out").listFiles()?.forEach { it.deleteRecursively() }
    // a cut model download (.part) stays: it goes on from there
    val screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    application {
        val jobs = remember { Jobs(host, recs).also { host.jobs = it } }
        val back = remember { BackHook() }
        var mode by remember { mutableStateOf(darkMode(host.appFiles)) }
        // "Open with" / double-click hands the file on the command line; dropped files come the same way
        var incoming by remember { mutableStateOf(given.map(::picked)) }
        var askClose by remember { mutableStateOf(false) }
        fun close() { jobs.stopRecording(); lock.release(); exitApplication() }
        // the window fits the screen it opens on (a 1080p laptop at 125% has about 830 points of height)
        val state = rememberWindowState(width = minOf(760, screen.width - 40).dp, height = minOf(900, screen.height - 40).dp)
        Window(onCloseRequest = {
            // closing while the words or the model are on their way asks first; both go on from there next time
            if (jobs.queue.isNotEmpty() || jobs.downloading != null) askClose = true else close()
        }, title = tr("Graba"), state = state) {
            frame = window
            androidx.compose.runtime.LaunchedEffect(Unit) {
                window.dropTarget = object : java.awt.dnd.DropTarget() {
                    @Synchronized
                    override fun drop(evt: java.awt.dnd.DropTargetDropEvent) {
                        evt.acceptDrop(java.awt.dnd.DnDConstants.ACTION_COPY)
                        val files = runCatching { evt.transferable.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as List<*> }
                            .getOrDefault(emptyList<Any>()).filterIsInstance<File>().filter { f -> f.isFile }
                        incoming = files.map(::picked)
                        evt.dropComplete(files.isNotEmpty())
                    }
                }
                // files a second start handed over
                while (true) {
                    val notes = handoff.listFiles()?.filter { it.name.endsWith(".txt") }.orEmpty()
                    if (notes.isNotEmpty()) {
                        val files = notes.flatMap { n -> runCatching { n.readLines() }.getOrDefault(emptyList()).also { n.delete() } }
                            .filter { it.isNotBlank() }.map(::File).filter { it.isFile }
                        if (files.isNotEmpty()) incoming = files.map(::picked)
                        window.toFront()
                    }
                    kotlinx.coroutines.delay(1000)
                }
            }
            AppTheme(mode) {
                GrabaApp(host, jobs, back, onDark = { mode = it }, incoming = incoming, onIncomingTaken = { incoming = emptyList() })
                if (askClose) {
                    val what = if (jobs.downloading != null) tr("Getting the speech model")
                        else tr("Transcribing: {title}", "title" to (jobs.queue.firstOrNull()?.let { runCatching { jobs.recs.get(it).title }.getOrNull() } ?: ""))
                    AlertDialog(onDismissRequest = { askClose = false }, title = { Text(tr("Graba is still working")) },
                        text = { Text(tr("{what}. Close anyway? It goes on from here the next time.", "what" to what)) },
                        confirmButton = { TextButton(onClick = { askClose = false; close() }) { Text(tr("Close")) } },
                        dismissButton = { TextButton(onClick = { askClose = false }) { Text(tr("Keep open")) } })
                }
            }
        }
    }
}
