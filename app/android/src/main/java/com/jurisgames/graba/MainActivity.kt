package com.jurisgames.graba

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.jurisgames.graba.ui.AppTheme
import com.jurisgames.graba.ui.BackHook
import com.jurisgames.graba.ui.GrabaApp
import com.jurisgames.graba.ui.Picked
import com.jurisgames.graba.ui.darkMode
import com.jurisgames.graba.ui.tr
import java.io.File

/** The screen. Files come and go through the system's pickers (no storage permission). */
class MainActivity : ComponentActivity() {
    private val app get() = application as GrabaApplication
    private val back = BackHook()

    private var onMic: ((Boolean) -> Unit)? = null
    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        onMic?.invoke(got[Manifest.permission.RECORD_AUDIO] == true || has(Manifest.permission.RECORD_AUDIO))
        onMic = null
    }

    private var onAudio: ((List<Picked>) -> Unit)? = null
    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val done = onAudio
        onAudio = null
        // APP-RULES 285: nobody waiting = Android recreated Graba while the picker was open: brought in like shared sound
        if (done != null) done(uris.map(::picked)) else if (uris.isNotEmpty()) incoming = uris.take(20).map(::picked)
    }

    /** "Save as" for any type: the name and the type go in together. */
    private class Create : ActivityResultContract<Pair<String, String>, Uri?>() {
        override fun createIntent(context: Context, input: Pair<String, String>) =
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(input.second).putExtra(Intent.EXTRA_TITLE, input.first)
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? = if (resultCode == RESULT_OK) intent?.data else null
    }
    private var onSaved: ((String?) -> Unit)? = null
    /** What "Save as" writes, kept on disk while the picker is open: Android may close Graba meanwhile (APP-RULE 226, U-G15). */
    private val pendingSave get() = File(filesDir, "pending_save.txt")
    private val create = registerForActivityResult(Create()) { uri ->
        val pending = runCatching { pendingSave.readLines() }.getOrNull()
        pendingSave.delete()
        val done = onSaved
        onSaved = null
        if (uri == null || pending == null || pending.isEmpty()) {
            // never leave an empty file behind (APP-RULE 226); a file picked to be replaced is left as it was (S4-3)
            if (uri != null && sizeOf(uri) == 0L) runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
            done?.invoke(null)
            return@registerForActivityResult
        }
        val kind = pending[0]
        // written off the screen's thread: an hour of sound is over 100 MB (U-G1)
        Thread({
            var began = false
            val ok = runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { out -> began = true; app.jobs.produce(kind, out) } }.isSuccess
            // S4-3: removed only when it was opened for writing (so emptied) or is empty: a failure before that leaves a replaced file as it was
            if (!ok && (began || sizeOf(uri) == 0L)) runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
            val place = if (ok) placeOf(uri) else null
            val name = if (ok) nameOf(uri) else ""
            runOnUiThread {
                when {
                    !ok -> { done?.invoke(null); app.jobs.say(tr("The file couldn't be written: the device may be full.")) }
                    done != null -> done(place)
                    // the answer came to a fresh start: still said (APP-RULE 226)
                    else -> app.jobs.say(com.jurisgames.graba.ui.savedText(place ?: "", name))
                }
            }
        }, "graba-save").start()
    }

    private fun sizeOf(uri: Uri): Long? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }.getOrNull()

    /** Where a saved file went, in the person's words: "Downloads", "Documents", "Drive" (APP-RULE 206, U-G23). */
    private fun placeOf(uri: Uri): String = runCatching {
        when (uri.authority) {
            "com.android.providers.downloads.documents" -> tr("Downloads")
            "com.android.externalstorage.documents" -> {
                val folder = android.provider.DocumentsContract.getDocumentId(uri).substringAfter(':').substringBeforeLast('/', "")
                when (folder) { "" -> tr("Internal storage"); "Download" -> tr("Downloads"); else -> folder }
            }
            else -> packageManager.resolveContentProvider(uri.authority ?: "", 0)?.loadLabel(packageManager)?.toString() ?: ""
        }
    }.getOrDefault("")

    private var onBackup: ((Picked?) -> Unit)? = null
    private val pickZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = onBackup
        onBackup = null
        val p = uri?.let(::picked)
        // APP-RULES 285: the answer came to a fresh start: the restore still runs and says what it brought back
        if (done != null) done(p) else if (p != null) app.jobs.restoreBackup(p) { added, bad -> app.jobs.say(com.jurisgames.graba.ui.backupBroughtBack(p.name, added, bad)) }
    }

    /** Sound handed in by another app ("Share" from WhatsApp, "Open with"), brought in once the screen is up. */
    private var incoming by mutableStateOf<List<Picked>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        app.screen = this
        // an intent with side effects is handled once (APP-RULE 81), not again after rotation
        if (savedInstanceState == null) take(intent)
        // a step back of the app's own first (APP-RULE 170); else the app goes to the background, never finished, so a
        // recording or transcription in progress stays (APP-RULES 284, Cambia U-C3 sweep)
        val cb = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { back.handler?.invoke() ?: moveTaskToBack(true) }
        }
        backCallback = cb
        onBackPressedDispatcher.addCallback(this, cb)
        setContent {
            var dark by androidx.compose.runtime.remember { mutableStateOf(darkMode(filesDir)) }
            AppTheme(dark) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    GrabaApp(app, app.jobs, back, onDark = { dark = it }, incoming = incoming, onIncomingTaken = { incoming = emptyList() })
                }
            }
        }
    }
    private var backCallback: OnBackPressedCallback? = null

    // the system bars follow a switch of dark mode while the app is open
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onDestroy() {
        if (app.screen === this) app.screen = null
        super.onDestroy()
    }

    private fun take(i: Intent?) {
        i ?: return
        // a tapped "transcript ready" notification opens that recording
        i.getStringExtra("open")?.let { app.jobs.openRequest = it; i.removeExtra("open") }
        val uris = when (i.action) {
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        // 218: a lasting read permission where the sending app allows it; the import copies the sound into Graba's own
        // folder (filesDir/graba/rec) at once, so the recording never depends on the other app afterwards
        for (u in uris) runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if (uris.isNotEmpty()) incoming = uris.take(20).map(::picked)
        i.action = null
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /** Asked at "Record" (APP-RULES 154/162): the microphone, and on Android 13+ the notification that says it records. */
    fun askMic(done: (Boolean) -> Unit) {
        val want = buildList {
            if (!has(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (want.isEmpty() || (want == listOf(Manifest.permission.POST_NOTIFICATIONS) && has(Manifest.permission.RECORD_AUDIO))) {
            if (want.isNotEmpty()) runCatching { askPerms.launch(want.toTypedArray()) }
            return done(has(Manifest.permission.RECORD_AUDIO))
        }
        onMic = done
        askPerms.launch(want.toTypedArray())
    }

    fun pickAudio(done: (List<Picked>) -> Unit) {
        onAudio = done
        pick.launch(arrayOf("audio/*", "video/*", "application/ogg"))
    }

    fun pickBackup(done: (Picked?) -> Unit) {
        onBackup = done
        pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
    }

    fun save(suggested: String, mime: String, kind: String, done: (String?) -> Unit) {
        pendingSave.writeText(kind + "\n" + suggested)
        onSaved = done
        create.launch(suggested to mime)
    }

    /** Hands a file to another app through the FileProvider; [from] is already under "out/" with its own name. */
    fun share(name: String, mime: String, from: File) {
        val out = if (from.canonicalPath.startsWith(File(filesDir, "out").canonicalPath)) from
            else File(File(filesDir, "out/" + System.nanoTime()).also { it.mkdirs() }, name).also { o -> runCatching { from.copyTo(o, overwrite = true) }.onFailure { return } }
        val uri = runCatching { FileProvider.getUriForFile(this, "$packageName.files", out) }.getOrNull() ?: return
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(send, tr("Share"))) }
    }

    /** The text itself to a chat or mail (U-G10); a very long one goes as a .txt file (an intent holds about 1 MB). */
    fun shareText(text: String) {
        if (text.length > 200_000) {
            val f = File(File(filesDir, "out/" + System.nanoTime()).also { it.mkdirs() }, "text.txt").apply { writeText(text) }
            return share(f.name, "text/plain", f)
        }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        runCatching { startActivity(Intent.createChooser(send, tr("Share"))) }
    }

    override fun onStart() {
        super.onStart()
        app.visible = true
    }

    override fun onStop() {
        app.visible = false
        super.onStop()
    }

    private fun nameOf(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "audio"

    private fun picked(uri: Uri) = Picked(nameOf(uri)) { to ->
        contentResolver.openInputStream(uri)?.use { input -> to.outputStream().use { input.copyTo(it) } } ?: error("cannot read")
    }
}
