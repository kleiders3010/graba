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
    /** 1.0 = normal; where [Host.canSpeed] is false only 1.0 works. */
    fun speed(x: Float)
    fun release()
}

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

    val canSpeed: Boolean get() = true

    /** Sound files to bring in (Android: any audio; desktop: WAV, MP3, M4A, FLAC, OGG). */
    fun pickAudio(done: (List<Picked>) -> Unit)

    /**
     * Turns a picked file the core can't read (Android: Opus voice notes, AMR, 3GP, video sound) into a 16 kHz mono
     * WAV at [out] with the platform's own decoder; false when it can't either. Runs off the main thread.
     */
    fun decode(file: java.io.File, out: java.io.File, progress: (Float) -> Boolean): Boolean = false

    /** Saves [bytes] (or the file at [from]) where the person chooses, [suggested] as the name; calls back with where, or null. */
    fun save(suggested: String, mime: String, from: java.io.File, done: (String?) -> Unit)

    /** Hands a file to another app (Android: the share sheet; desktop: the clipboard and its folder). */
    fun share(name: String, mime: String, from: java.io.File)

    /** What to tell the person after share when the system shows nothing of its own (desktop); else null. */
    val shareNote: String? get() = null

    fun copyText(text: String)

    /** Downloads [url] to [to] with progress (bytes so far); false to stop. Runs off the main thread. */
    fun download(url: String, to: java.io.File, progress: (Long) -> Boolean): Boolean {
        val c = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        return try {
            if (c.responseCode !in 200..299) return false
            c.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var got = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (!progress(got)) return false
                    }
                }
            }
            true
        } finally {
            c.disconnect()
        }
    }

    /** Free room on the disk that holds [appFiles], in bytes. */
    fun freeBytes(): Long = appFiles.usableSpace

    /** Cores to use for speech (leaves one for the screen). */
    val threads: Int get() = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 8)
}
