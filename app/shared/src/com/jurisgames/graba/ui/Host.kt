package com.jurisgames.graba.ui

/** A file the person chose: its name to show and a way to copy it to a path the core can read. */
class Picked(val name: String, val copyTo: (java.io.File) -> Unit)

/** The microphone: blocks of 16-bit mono samples at [rate], on a thread of its own, until [stop]. */
interface Mic {
    val rate: Int
    fun stop()
}

/** Why the microphone didn't open (APP-RULE 172: say which device and why, by kind). */
enum class MicTrouble { Refused, Busy, Missing }

/** Plays one recording. Times in ms. */
interface Player {
    val position: Long
    val playing: Boolean
    fun play()
    fun pause()
    fun seek(ms: Long)
    /** 1.0 = normal. */
    fun speed(x: Float)
    fun release()
}

/** How a download ended: the reason decides what the person is told (U-G3: a full disk is not "check the connection"). */
enum class Got { Done, Network, Disk, Stopped }

/**
 * What differs between Android and the desktop: the microphone and keeping it on with the screen off, playing
 * sound, choosing and saving files, sharing, and keeping a long transcription going. Callbacks run on the main
 * thread unless said otherwise.
 */
interface Host {
    /** Folder for the app's own files (recordings, the speech model, settings). */
    val appFiles: java.io.File

    /**
     * Opens the microphone. Blocks go to [onBlock] on the mic's own thread. Calls [done] with the open mic, or null
     * and the reason. Android asks for the permission here, at the action that needs it (APP-RULE 162).
     */
    fun openMic(onBlock: (ShortArray, Int) -> Unit, done: (Mic?, MicTrouble?) -> Unit)

    /**
     * The app has long work going (recording, transcribing): Android keeps it running with a notification that
     * says [what]; null ends it. Desktop: nothing to do.
     */
    fun keepRunning(kind: String, what: String?) {}

    fun player(path: String): Player

    /** Sound files to bring in (Android: any audio; desktop: WAV, MP3, M4A, FLAC, OGG). */
    fun pickAudio(done: (List<Picked>) -> Unit)

    /** A Graba backup (.zip) to bring back; null when the person cancelled. */
    fun pickBackup(done: (Picked?) -> Unit) = done(null)

    /**
     * Turns a picked file the core can't read (Android: Opus voice notes, AMR, 3GP, video sound) into a 16 kHz mono
     * WAV at [out] with the platform's own decoder; false when it can't either. Runs off the main thread.
     */
    fun decode(file: java.io.File, out: java.io.File, progress: (Float) -> Boolean): Boolean = false

    /**
     * Makes a small copy of a recording for sending (Android: AAC in .m4a, about a quarter of the WAV); false when
     * the platform has no encoder, and the WAV goes as it is. Runs off the main thread.
     */
    fun compress(wav: java.io.File, out: java.io.File, progress: (Float) -> Boolean): Boolean = false

    /** The file type [compress] makes: its extension and mime type. */
    val compressed: Pair<String, String> get() = "m4a" to "audio/mp4"

    /**
     * "Save as": the person picks where, then [Jobs.produce] writes [kind] there off the main thread (so a 100 MB
     * sound never freezes the screen). [kind] is kept on disk while the picker is open (APP-RULE 226). Calls back with
     * where it went, in the person's words ("Downloads: Biology.txt"), or null.
     */
    fun save(suggested: String, mime: String, kind: String, done: (String?) -> Unit)

    /** Hands a file to another app (Android: the share sheet; desktop: the clipboard and its folder). */
    fun share(name: String, mime: String, from: java.io.File)

    /** Hands text to another app (Android: the share sheet, so a chat gets the text itself; desktop: the clipboard). */
    fun shareText(text: String) = copyText(text)

    /** What to tell the person after a share when the system shows nothing of its own (desktop); else null. */
    val shareNote: String? get() = null

    fun copyText(text: String)

    /** Opens the system settings page for this app (to allow the microphone), when there is one. */
    val canOpenSettings: Boolean get() = false
    fun openAppSettings() {}

    /** Opens a web page in the browser. */
    fun openUrl(url: String) {}

    /** The connection costs money (mobile data): a big download says so first (APP-RULE 254). */
    val metered: Boolean get() = false

    /** Keeps the screen on while a long download runs (APP-RULE 205/253). */
    fun screenOn(on: Boolean) {}

    /** No Graba window is in front (Android: the app is in the background); a finished long job then notifies. */
    val inBackground: Boolean get() = false

    /** Tells the person a long job ended while they were away: tapping it opens recording [id]. */
    fun notifyDone(text: String, id: String) {}

    /**
     * Downloads [url] to [to] with progress (bytes so far); false to stop. Runs off the main thread. A [to] left by
     * an earlier try is continued from where it stopped (a Range request), not started again.
     */
    fun download(url: String, to: java.io.File, progress: (Long) -> Boolean): Got {
        val have = if (to.isFile) to.length() else 0L
        val c = try {
            (java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
        } catch (e: Exception) { return Got.Network }
        return try {
            val code = c.responseCode
            if (code !in 200..299) return Got.Network
            val append = code == 206 && have > 0
            val input = c.inputStream
            val out = try { java.io.FileOutputStream(to, append) } catch (e: Exception) { return Got.Disk }
            var got = if (append) have else 0L
            input.use {
                out.use {
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = try { input.read(buf) } catch (e: Exception) { return Got.Network }
                        if (n < 0) break
                        try { out.write(buf, 0, n) } catch (e: Exception) { return Got.Disk }
                        got += n
                        if (!progress(got)) return Got.Stopped
                    }
                }
            }
            Got.Done
        } catch (e: Exception) {
            Got.Network
        } finally {
            c.disconnect()
        }
    }

    /** Free room on the disk that holds [appFiles], in bytes. */
    fun freeBytes(): Long = appFiles.usableSpace

    /** Cores to use for speech (leaves one for the screen). */
    val threads: Int get() = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 8)
}
