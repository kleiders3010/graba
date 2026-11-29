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
        File(filesDir, "incoming").listFiles()?.forEach { it.deleteRecursively() }
        File(filesDir, "out").listFiles()?.forEach { it.deleteRecursively() }
        // a model download cut off by Android closing the app stays: it goes on from there (U-G3)
        jobs = Jobs(this, recs)
    }

    override val appFiles: File get() = filesDir

    /** A Graba screen is in front (set by MainActivity's onStart / onStop). */
    @Volatile var visible = false
    override val inBackground: Boolean get() = !visible

    override fun notifyDone(text: String, id: String) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("done") == null) {
            nm.createNotificationChannel(android.app.NotificationChannel("done", com.jurisgames.graba.ui.tr("Transcripts ready"), android.app.NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = android.app.PendingIntent.getActivity(this, id.hashCode(), Intent(this, MainActivity::class.java).putExtra("open", id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val public = androidx.core.app.NotificationCompat.Builder(this, "done").setSmallIcon(R.drawable.ic_notify).setContentTitle(com.jurisgames.graba.ui.tr("Transcripts ready")).build()
        val n = androidx.core.app.NotificationCompat.Builder(this, "done").setSmallIcon(R.drawable.ic_notify).setContentTitle(text).setContentIntent(open).setAutoCancel(true)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public).build()
        runCatching { nm.notify((id.hashCode() and 0x7fffffff) or 0x100, n) }
    }

    override val canOpenSettings: Boolean get() = true
    override fun openAppSettings() {
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override val metered: Boolean get() = runCatching { getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)

    override fun screenOn(on: Boolean) {
        screen?.let { s -> s.runOnUiThread { if (on) s.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else s.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }
    }

    // ---------- microphone ----------
    override fun openMic(onBlock: (ShortArray, Int) -> Unit, done: (Mic?, MicTrouble?) -> Unit) {
        val s = screen ?: return done(null, null)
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
        val attrs = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()
        var ready = runCatching { mp.setAudioAttributes(attrs); mp.setDataSource(path); mp.prepare() }.isSuccess
        val am = getSystemService(android.media.AudioManager::class.java)
        // it gives way to a call or another app's sound, and stops when headphones are pulled out (U-G9)
        val focus = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { if (it < 0) runCatching { if (mp.isPlaying) mp.pause() } }.build()
        val noisy = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { runCatching { if (mp.isPlaying) mp.pause() } }
        }
        var listening = false
        fun listen(on: Boolean) {
            if (on == listening) return
            listening = on
            if (on) {
                runCatching { am.requestAudioFocus(focus) }
                runCatching { ContextCompat.registerReceiver(this, noisy, android.content.IntentFilter(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED) }
            } else {
                runCatching { am.abandonAudioFocusRequest(focus) }
                runCatching { unregisterReceiver(noisy) }
            }
        }
        return object : Player {
            override val position: Long get() = if (ready) runCatching { mp.currentPosition.toLong() }.getOrDefault(0) else 0
            override val playing: Boolean get() = ready && runCatching { mp.isPlaying }.getOrDefault(false)
            override fun play() { if (ready) { listen(true); runCatching { mp.start() } } }
            override fun pause() { if (ready) runCatching { if (mp.isPlaying) mp.pause() }; listen(false) }
            override fun seek(ms: Long) { if (ready) runCatching { mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST) } }
            override fun speed(x: Float) {
                if (!ready) return
                val was = mp.isPlaying
                runCatching { mp.playbackParams = mp.playbackParams.setSpeed(x) }
                if (!was) runCatching { mp.pause() } // setting the speed starts playback on some versions
            }
            override fun release() { listen(false); ready = false; runCatching { mp.release() } }
        }
    }

    // ---------- files ----------
    override fun pickAudio(done: (List<Picked>) -> Unit) {
        val s = screen ?: return done(emptyList())
        s.pickAudio(done)
    }

    override fun pickBackup(done: (Picked?) -> Unit) {
        val s = screen ?: return done(null)
        s.pickBackup(done)
    }

    override fun save(suggested: String, mime: String, kind: String, done: (String?) -> Unit) {
        val s = screen ?: return done(null)
        s.save(suggested, mime, kind, done)
    }

    override fun shareText(text: String) {
        val s = screen ?: return copyText(text)
        s.shareText(text)
    }

    override fun share(name: String, mime: String, from: File) {
        val s = screen ?: return
        s.share(name, mime, from)
    }

    override fun copyText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Graba", text))
    }

    /** The recording as AAC (48 kbit/s mono, about 21 MB an hour instead of 115) in an .m4a, for sending (U-G10). */
    override fun compress(wav: File, out: File, progress: (Float) -> Boolean): Boolean {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 16_000, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 48_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val codec = runCatching { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC) }.getOrNull() ?: return false
        var mux: android.media.MediaMuxer? = null
        var muxing = false
        var ok = false
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val m = android.media.MediaMuxer(out.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            mux = m
            val total = (wav.length() - 44).coerceAtLeast(1)
            wav.inputStream().buffered().use { input ->
                input.skip(44)
                val buf = ByteArray(16_384)
                val info = MediaCodec.BufferInfo()
                var read = 0L
                var inDone = false
                var outDone = false
                var track = -1
                var since = 0
                while (!outDone) {
                    if (!inDone) {
                        val i = codec.dequeueInputBuffer(5_000)
                        if (i >= 0) {
                            val b = codec.getInputBuffer(i)!!
                            b.clear()
                            val n = input.read(buf, 0, minOf(buf.size, b.remaining()) and 1.inv())
                            val pts = read / 2 * 1_000_000L / 16_000
                            if (n <= 0) { codec.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { b.put(buf, 0, n); codec.queueInputBuffer(i, 0, n, pts, 0); read += n }
                            if (++since % 64 == 0 && !progress((read.toFloat() / total).coerceIn(0f, 1f))) return false
                        }
                    }
                    // everything ready is taken at once, without waiting (waiting 10 ms per block made an hour take minutes)
                    while (true) {
                        val o = codec.dequeueOutputBuffer(info, if (inDone) 10_000 else 0)
                        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            track = m.addTrack(codec.outputFormat)
                            m.start()
                            muxing = true
                        } else if (o >= 0) {
                            val b = codec.getOutputBuffer(o)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxing) {
                                b.position(info.offset); b.limit(info.offset + info.size)
                                m.writeSampleData(track, b, info)
                            }
                            codec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { outDone = true; break }
                        } else if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    }
                }
            }
            ok = muxing
            return ok
        } catch (e: Exception) {
            return false
        } finally {
            runCatching { codec.stop() }
            codec.release()
            runCatching { if (muxing) mux?.stop() }
            runCatching { mux?.release() }
            if (!ok) out.delete()
        }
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
