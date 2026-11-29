package com.jurisgames.graba.desktop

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

    override val canSpeed: Boolean get() = false

    private fun choose(title: String, multiple: Boolean, ext: List<String>): List<File> {
        val d = FileDialog(owner(), title, FileDialog.LOAD)
        d.isMultipleMode = multiple
        d.setFilenameFilter { _, name -> ext.any { name.lowercase().endsWith(it) } }
        if (System.getProperty("os.name").lowercase().contains("win")) d.file = ext.joinToString(";") { "*$it" }
        d.isVisible = true
        return d.files.toList()
    }

    override fun pickAudio(done: (List<Picked>) -> Unit) = done(choose(tr("Bring in a sound file"), true, AUDIO_EXT).map(::picked))

    override fun save(suggested: String, mime: String, from: File, done: (String?) -> Unit) {
        val d = FileDialog(owner(), tr("Save"), FileDialog.SAVE)
        d.file = suggested
        d.isVisible = true
        val name = d.file ?: return done(null)
        val ext = suggested.substringAfterLast('.', "")
        val f = File(d.directory, if (ext.isEmpty() || name.lowercase().endsWith(".$ext")) name else "$name.$ext")
        // written next to the target first, then moved over it: a failed write never leaves half a file
        val ok = runCatching {
            val tmp = File(f.parentFile, f.name + ".part")
            from.copyTo(tmp, overwrite = true)
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }.isSuccess
        done(if (ok) f.path else null)
    }

    // Windows has no share sheet a plain desktop app can call simply: the file goes on the clipboard (pastes as a file
    // into mail, chat or Explorer) and its folder opens with it selected (APP-RULE 227)
    override fun share(name: String, mime: String, from: File) {
        runCatching {
            val dir = File(appFiles, "out").apply { mkdirs() }
            val f = File(dir, name).also { if (it.canonicalPath != from.canonicalPath) from.copyTo(it, overwrite = true) }
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(FileOnClipboard(f), null)
            if (System.getProperty("os.name").startsWith("Windows")) ProcessBuilder("explorer.exe", "/select,", f.absolutePath).start()
            else java.awt.Desktop.getDesktop().open(f.parentFile)
        }
    }

    override val shareNote: String get() = tr("Copied. Paste it with Ctrl+V into an email, a chat or a folder.")

    override fun copyText(text: String) {
        runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null) }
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

/** Streams a 16 kHz mono WAV to the sound card on a thread; position counts what was written. */
class WavPlayer(private val f: File) : Player {
    @Volatile private var at = 0L // ms
    @Volatile private var on = false
    @Volatile private var gone = false
    private var t: Thread? = null
    private val total = ((f.length() - 44).coerceAtLeast(0) / 2 * 1000 / 16_000)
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
                val buf = ByteArray(3200) // 100 ms
                var pos = at
                raf.seek(44 + pos * 32)
                while (on) {
                    val n = raf.read(buf)
                    if (n <= 0) break
                    line.write(buf, 0, n)
                    pos += n / 32
                    at = (pos - line.bufferSize / 32 + line.available() / 32).coerceIn(0, total)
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
    override fun speed(x: Float) {}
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
    val recs = Recordings.open(File(host.appFiles, "graba").path)
    runCatching { recs.emptyTrash() }
    File(host.appFiles, "incoming").listFiles()?.forEach { it.delete() }
    File(host.appFiles, "out").listFiles()?.forEach { it.delete() }
    File(host.appFiles, "models").listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
    val given = args.filter { !it.startsWith("--") }.map(::File).filter { f -> f.isFile && AUDIO_EXT.any { f.name.lowercase().endsWith(it) } }
    application {
        val jobs = remember { Jobs(host, recs) }
        val back = remember { BackHook() }
        var mode by remember { mutableStateOf(darkMode(host.appFiles)) }
        // "Open with" / double-click hands the file on the command line; dropped files come the same way
        var incoming by remember { mutableStateOf(given.map(::picked)) }
        Window(onCloseRequest = { jobs.stopRecording(); exitApplication() }, title = tr("Graba"), state = rememberWindowState(width = 760.dp, height = 900.dp)) {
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
            }
            AppTheme(mode) {
                GrabaApp(host, jobs, back, onDark = { mode = it }, incoming = incoming, onIncomingTaken = { incoming = emptyList() })
            }
        }
    }
}
