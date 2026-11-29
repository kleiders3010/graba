package com.jurisgames.graba

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import com.jurisgames.graba.core.Recorder
import com.jurisgames.graba.core.Recordings
import com.jurisgames.graba.ui.AppInfo
import com.jurisgames.graba.ui.Host
import com.jurisgames.graba.ui.Jobs
import com.jurisgames.graba.ui.Mic
import com.jurisgames.graba.ui.MicTrouble
import com.jurisgames.graba.ui.Picked
import com.jurisgames.graba.ui.Player
import java.io.File

/**
 * The app's process: recording and transcribing live here, not in the screen, so they go on while the screen is
 * off or another app is in front (the foreground service keeps the process alive). The screen (MainActivity)
 * lends its pickers while it is open.
 */
class GrabaApplication : Application(), Host {
    lateinit var jobs: Jobs
        private set
    /** The open screen, for pickers and the permission question. */
    var screen: MainActivity? = null

    override fun onCreate() {
        super.onCreate()
        AppInfo.version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName ?: "" }.getOrDefault("")
        val recs = Recordings.open(File(filesDir, "graba").path)
        runCatching { recs.emptyTrash() } // what was deleted last time (its Undo is long over)
        File(filesDir, "incoming").listFiles()?.forEach { it.delete() }
        File(filesDir, "out").listFiles()?.forEach { it.delete() }
        // a model download cut off by Android closing the app
        File(filesDir, "models").listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        jobs = Jobs(this, recs)
    }

    override val appFiles: File get() = filesDir

    // ---------- microphone ----------
    override fun openMic(onBlock: (ShortArray, Int) -> Unit, done: (Mic?, MicTrouble?) -> Unit) {
        val s = screen ?: return done(null, MicTrouble.Busy)
        s.askMic { granted ->
            if (!granted) return@askMic done(null, MicTrouble.Refused)
            val (m, why) = startMic(onBlock)
            done(m, why)
        }
    }

    @SuppressLint("MissingPermission") // asked just before, in askMic
    private fun startMic(onBlock: (ShortArray, Int) -> Unit): Pair<Mic?, MicTrouble?> {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null to MicTrouble.Refused
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) return null to MicTrouble.Missing
        // the service first: Android lets a microphone keep running in the background only from a foreground service
        GrabaService.update(this, "mic", com.jurisgames.graba.ui.tr("Recording"))
        val rate = 16_000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            GrabaService.update(this, "mic", null)
            return null to MicTrouble.Busy
        }
        runCatching { rec.startRecording() }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            rec.release()
            GrabaService.update(this, "mic", null)
            return null to MicTrouble.Busy
        }
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        val t = Thread({
            val buf = ShortArray(rate / 10) // 100 ms blocks
            while (on.get()) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) onBlock(buf, n) else if (n < 0) break
            }
            runCatching { rec.stop() }
            rec.release()
        }, "graba-mic")
        t.start()
        return object : Mic {
            override val rate = rate
            override fun stop() { on.set(false); t.join(1000) }
        } to null
    }

    override fun keepRunning(kind: String, what: String?) = GrabaService.update(this, kind, what)

    // ---------- playing ----------
    override fun player(path: String): Player {
        val mp = MediaPlayer()
        var ready = runCatching { mp.setDataSource(path); mp.prepare() }.isSuccess
        return object : Player {
            override val position: Long get() = if (ready) runCatching { mp.currentPosition.toLong() }.getOrDefault(0) else 0
            override val playing: Boolean get() = ready && runCatching { mp.isPlaying }.getOrDefault(false)
            override fun play() { if (ready) runCatching { mp.start() } }
            override fun pause() { if (ready) runCatching { if (mp.isPlaying) mp.pause() } }
            override fun seek(ms: Long) { if (ready) runCatching { mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST) } }
            override fun speed(x: Float) {
                if (!ready) return
                val was = mp.isPlaying
                runCatching { mp.playbackParams = mp.playbackParams.setSpeed(x) }
                if (!was) runCatching { mp.pause() } // setting the speed starts playback on some versions
            }
            override fun release() { ready = false; runCatching { mp.release() } }
        }
    }

    // ---------- files ----------
    override fun pickAudio(done: (List<Picked>) -> Unit) {
        val s = screen ?: return done(emptyList())
        s.pickAudio(done)
    }

    override fun save(suggested: String, mime: String, from: File, done: (String?) -> Unit) {
        val s = screen ?: return done(null)
        s.save(suggested, mime, from, done)
    }

    override fun share(name: String, mime: String, from: File) {
        val s = screen ?: return
        s.share(name, mime, from)
    }

    override fun copyText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Graba", text))
    }

    /**
     * Sound Graba's core can't read (WhatsApp's Opus voice notes, AMR, 3GP, the sound of a video): Android's own
     * decoder turns it into 16-bit samples, the core's writer makes them 16 kHz mono.
     */
    override fun decode(file: File, out: File, progress: (Float) -> Boolean): Boolean {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.path)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return false
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return false
            val total = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var w: Recorder? = null
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var since = 0
            try {
                while (!outDone) {
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val b = codec.getInputBuffer(i)!!
                            val n = ex.readSampleData(b, 0)
                            if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = codec.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        codec.outputFormat.let { f -> rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                    } else if (o >= 0) {
                        val b = codec.getOutputBuffer(o)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        val sb = b.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val all = ShortArray(sb.remaining()).also { sb.get(it) }
                        codec.releaseOutputBuffer(o, false)
                        if (w == null) { out.delete(); w = Recorder.open(out.path, rate.toUInt()) }
                        val c = ch.coerceAtLeast(1)
                        val mono = ShortArray(all.size / c) { k -> var s = 0; for (j in 0 until c) s += all[k * c + j]; (s / c).toShort() }
                        w.append(mono.toList())
                        if (++since % 50 == 0 && total > 0 && !progress((info.presentationTimeUs.toFloat() / total).coerceIn(0f, 1f))) return false
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
                runCatching { w?.finish() }
            }
            return w != null && out.length() > 44
        } catch (e: Exception) {
            return false
        } finally {
            ex.release()
        }
    }
}
