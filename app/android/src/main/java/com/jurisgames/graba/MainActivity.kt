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
import androidx.compose.runtime.snapshotFlow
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
        onAudio?.invoke(uris.map(::picked)); onAudio = null
    }

    /** "Save as" for any type: the name and the type go in together. */
    private class Create : ActivityResultContract<Pair<String, String>, Uri?>() {
        override fun createIntent(context: Context, input: Pair<String, String>) =
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(input.second).putExtra(Intent.EXTRA_TITLE, input.first)
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? = if (resultCode == RESULT_OK) intent?.data else null
    }
    private var onSaved: ((String?) -> Unit)? = null
    private var saving: File? = null
    private val create = registerForActivityResult(Create()) { uri ->
        val from = saving
        val done = onSaved
        saving = null
        onSaved = null
        if (uri == null || from == null) { done?.invoke(null); return@registerForActivityResult }
        val ok = runCatching { contentResolver.openOutputStream(uri, "wt")!!.use { out -> from.inputStream().use { it.copyTo(out) } } }.isSuccess
        // never leave an empty file behind (APP-RULE 226)
        if (!ok) runCatching { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) }
        done?.invoke(if (ok) nameOf(uri) else null)
    }

    /** Sound handed in by another app ("Share" from WhatsApp, "Open with"), brought in once the screen is up. */
    private var incoming by mutableStateOf<List<Picked>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        app.screen = this
        // an intent with side effects is handled once (APP-RULE 81), not again after rotation
        if (savedInstanceState == null) take(intent)
        // enabled only while the app has a step back of its own (APP-RULE 170); else Back closes it as usual
        val cb = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { back.handler?.invoke() }
        }
        backCallback = cb
        onBackPressedDispatcher.addCallback(this, cb)
        setContent {
            var dark by androidx.compose.runtime.remember { mutableStateOf(darkMode(filesDir)) }
            LaunchedEffect(Unit) { snapshotFlow { back.handler != null }.collect { backCallback?.isEnabled = it } }
            AppTheme(dark) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    GrabaApp(app, app.jobs, back, onDark = { dark = it }, incoming = incoming, onIncomingTaken = { incoming = emptyList() })
                }
            }
        }
    }
    private var backCallback: OnBackPressedCallback? = null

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
        val uris = when (i.action) {
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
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

    fun save(suggested: String, mime: String, from: File, done: (String?) -> Unit) {
        saving = from
        onSaved = done
        create.launch(suggested to mime)
    }

    /** Hands a file to another app: a copy under its own name goes out through the FileProvider. */
    fun share(name: String, mime: String, from: File) {
        val out = File(File(filesDir, "out").also { it.mkdirs() }, name)
        if (out.canonicalPath != from.canonicalPath) runCatching { from.copyTo(out, overwrite = true) }.onFailure { return }
        val uri = runCatching { FileProvider.getUriForFile(this, "$packageName.files", out) }.getOrNull() ?: return
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(send, tr("Share"))) }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "audio"

    private fun picked(uri: Uri) = Picked(nameOf(uri)) { to ->
        contentResolver.openInputStream(uri)?.use { input -> to.outputStream().use { input.copyTo(it) } } ?: error("cannot read")
    }
}
