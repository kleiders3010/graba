package com.jurisgames.graba.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jurisgames.graba.core.RecInfo
import com.jurisgames.graba.core.Seg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Toasts that stay long enough to read (APP-RULE 257: 5 s at least, 9 s with an action, ~70 ms a letter, 10 s max). */
class Toasts(private val scope: CoroutineScope, val host: SnackbarHostState) {
    fun say(text: String, action: String? = null, onAction: () -> Unit = {}) {
        scope.launch {
            host.currentSnackbarData?.dismiss()
            val ms = (text.length * 70L).coerceIn(if (action != null) 9000L else 5000L, 10_000L)
            val job = launch {
                val r = host.showSnackbar(text, actionLabel = action, duration = SnackbarDuration.Indefinite)
                if (r == SnackbarResult.ActionPerformed) onAction()
            }
            delay(ms)
            if (job.isActive) host.currentSnackbarData?.dismiss()
        }
    }
}

/** Where the app is. Kept across rotation and Android recreating the app (APP-RULE 171). */
private sealed interface Screen
private data object Home : Screen
private data object RecordScreen : Screen
private data class Detail(val id: String, val at: Long = -1) : Screen
private data object SearchScreen : Screen
private data object SettingsScreen : Screen

private fun Screen.key(): String = when (this) {
    Home -> "home"; RecordScreen -> "rec"; SearchScreen -> "search"; SettingsScreen -> "settings"
    is Detail -> "detail:$id:$at"
}

private fun screenOf(k: String): Screen = when {
    k == "rec" -> RecordScreen
    k == "search" -> SearchScreen
    k == "settings" -> SettingsScreen
    k.startsWith("detail:") -> k.split(":").let { Detail(it[1], it.getOrNull(2)?.toLongOrNull() ?: -1) }
    else -> Home
}

val LANG_NAMES = listOf("" to "Find out from the sound", "en" to "English", "es" to "Spanish", "pt" to "Portuguese", "fr" to "French",
    "de" to "German", "it" to "Italian", "ca" to "Catalan")

fun langName(code: String) = tr(LANG_NAMES.firstOrNull { it.first == code }?.second ?: code)

fun durationText(ms: Long): String = com.jurisgames.graba.core.clock(ms.coerceAtLeast(0).toULong())

fun aboutLeft(ms: Long): String {
    val min = ((ms + 59_999) / 60_000).coerceAtLeast(1).toInt()
    return plural(min, "about a minute left", "about {n} minutes left")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GrabaApp(host: Host, jobs: Jobs, back: BackHook, onDark: (DarkMode) -> Unit, incoming: List<Picked> = emptyList(), onIncomingTaken: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val toasts = remember { Toasts(scope, snack) }
    var screenKey by rememberSaveable { mutableStateOf(if (jobs.recId != null) "rec" else "home") }
    val screen = screenOf(screenKey)
    fun go(s: Screen) { screenKey = s.key() }
    // sound another app handed in (WhatsApp "Share", "Open with"): brought in like the button does (APP-RULE 222)
    LaunchedEffect(incoming) {
        if (incoming.isEmpty()) return@LaunchedEffect
        val list = incoming
        onIncomingTaken()
        go(Home)
        jobs.importFiles(list) { id, bad -> afterImport(id, bad, toasts, ::go) }
    }
    var feedback by remember { mutableStateOf(false) }

    // Android Back steps back inside the app before closing it (APP-RULE 170)
    back.handler = when (screen) {
        Home -> null
        else -> ({ go(Home) })
    }

    jobs.textProblem?.let { (id, why) ->
        LaunchedEffect(id, why) {
            toasts.say(why)
            jobs.textProblem = null
        }
    }
    jobs.recProblem?.let { why ->
        LaunchedEffect(why) { toasts.say(why); jobs.recProblem = null }
    }

    Scaffold(snackbarHost = { SnackbarHost(snack) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            // a readable width on a wide desktop window (APP-RULE 168)
            Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                when (screen) {
                    Home -> HomeScreen(host, jobs, toasts, go = ::go, onFeedback = { feedback = true })
                    RecordScreen -> RecordingScreen(jobs, toasts, onDone = { id -> go(if (id != null) Detail(id) else Home) }, onBack = { go(Home) })
                    is Detail -> DetailScreen(host, jobs, toasts, screen.id, screen.at, onBack = { go(Home) })
                    SearchScreen -> SearchScreenView(jobs, onBack = { go(Home) }, open = { id, at -> go(Detail(id, at)) })
                    SettingsScreen -> SettingsView(host, jobs, toasts, onBack = { go(Home) }, onDark = onDark)
                }
            }
        }
    }
    if (feedback) FeedbackDialog(onClose = { feedback = false }, onSent = { feedback = false; toasts.say(tr("Thanks! Your message was sent.")) })
}

/** The platform's Back button, handed to the app: null lets the system close it. */
class BackHook { var handler: (() -> Unit)? by mutableStateOf(null) }

// ---------------------------------------------------------------- home

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(host: Host, jobs: Jobs, toasts: Toasts, go: (Screen) -> Unit, onFeedback: () -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<RecInfo>?>(null) }
    var micWhy by remember { mutableStateOf<MicTrouble?>(null) }
    LaunchedEffect(jobs.version) { list = withContext(Dispatchers.IO) { runCatching { jobs.recs.list() }.getOrDefault(emptyList()) } }
    var more by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(tr("Graba"), maxLines = 1) }, actions = {
            IconButton(onClick = { go(SearchScreen) }, modifier = Modifier.testTag("search")) { Icon(Ic.Search, tr("Search")) }
            Box {
                IconButton(onClick = { more = true }, modifier = Modifier.testTag("more")) { Icon(Ic.More, tr("More")) }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text(tr("Settings")) }, onClick = { more = false; go(SettingsScreen) }, modifier = Modifier.testTag("settings"))
                    DropdownMenuItem(text = { Text(tr("Send feedback")) }, onClick = { more = false; onFeedback() }, modifier = Modifier.testTag("feedbackMenu"))
                }
            }
        })
        if (jobs.recId != null) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { go(RecordScreen) }.testTag("recBanner")) {
                Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Ic.Mic, null)
                    Text(if (jobs.paused) tr("Paused at {time}: tap to go on", "time" to durationText(jobs.recMs)) else tr("Recording {time}: tap to see it", "time" to durationText(jobs.recMs)))
                }
            }
        }
        val items = list
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (items != null && items.isEmpty()) {
                Column(Modifier.padding(24.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Record a class, a meeting or a voice note. Graba writes down what was said, here on your device."), style = MaterialTheme.typography.bodyLarge)
                    Text(tr("Nothing is sent anywhere: no account, no internet needed after the speech model is on your device."), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (items != null) {
                LazyColumn(Modifier.fillMaxSize().testTag("list"), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(items, key = { "r-" + it.id }) { r -> RecRow(r, jobs) { go(Detail(r.id)) } }
                }
            }
        }
        jobs.importing?.let { name ->
            Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("importing")) {
                Text(tr("Bringing in {name}…", "name" to name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(progress = { jobs.importShare }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        // the two tasks the store names, one labelled tap each from the first screen (APP-RULE 221)
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                jobs.startRecording { id, why -> if (id != null) go(RecordScreen) else if (why != null) micWhy = why }
            }, enabled = jobs.recId == null, modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("record")) {
                Icon(Ic.Mic, null)
                Spacer(Modifier.size(8.dp))
                Text(tr("Record"), maxLines = 1)
            }
            OutlinedButton(onClick = {
                host.pickAudio { picked -> jobs.importFiles(picked) { id, bad -> afterImport(id, bad, toasts, go) } }
            }, enabled = jobs.importing == null, modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("import")) {
                Text(tr("Bring in a sound file"), maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
    micWhy?.let { why ->
        AlertDialog(onDismissRequest = { micWhy = null }, confirmButton = { TextButton(onClick = { micWhy = null }) { Text(tr("OK")) } },
            title = { Text(tr("The microphone didn't open")) },
            text = {
                Text(when (why) {
                    MicTrouble.Refused -> tr("Graba isn't allowed to use the microphone. Allow it in the system settings for Graba, then try again.")
                    MicTrouble.Busy -> tr("Another app is using the microphone (a call or another recorder). Close it and try again.")
                    MicTrouble.Missing -> tr("This device has no microphone Graba can use. Plug one in, or bring in a sound file instead.")
                })
            }, modifier = Modifier.testTag("micTrouble"))
    }
}

/** After bringing files in: one opens; files that couldn't be used are named (APP-RULE 207). */
private fun afterImport(id: String?, bad: List<String>, toasts: Toasts, go: (Screen) -> Unit) {
    if (id != null) go(Detail(id))
    if (bad.size == 1) toasts.say(tr("{name} has no sound Graba can read.", "name" to bad[0]))
    else if (bad.isNotEmpty()) toasts.say(tr("These have no sound Graba can read: {names}", "names" to bad.joinToString(", ")))
}

/** Copies a picked file in and turns it into a recording; returns its id, or null when it has no readable sound. */
fun importOne(host: Host, jobs: Jobs, p: Picked, progress: (Float) -> Boolean): String? {
    val tmp = File(File(host.appFiles, "incoming").also { it.mkdirs() }, "in-" + System.nanoTime() + "." + p.name.substringAfterLast('.', "bin").take(5).filter { it.isLetterOrDigit() })
    try {
        p.copyTo(tmp)
        val id = newId()
        val title = p.name.substringBeforeLast('.').ifBlank { defaultTitle(System.currentTimeMillis()) }
        val now = System.currentTimeMillis()
        val core = runCatching { jobs.recs.importFile(id, tmp.path, title, p.name, now, jobs.settings.lang, object : com.jurisgames.graba.core.Progress { override fun on(share: Float) = progress(share) }) }
        if (core.isSuccess) return id
        // Opus voice notes, AMR and video sound: the platform's own decoder, then the core takes the WAV
        val wav = File(tmp.path + ".wav")
        try {
            if (!host.decode(tmp, wav, progress)) return null
            val id2 = newId()
            return runCatching { jobs.recs.importFile(id2, wav.path, title, p.name, now, jobs.settings.lang, object : com.jurisgames.graba.core.Progress { override fun on(share: Float) = true }); id2 }.getOrNull()
        } finally { wav.delete() }
    } catch (e: Exception) {
        return null
    } finally {
        tmp.delete()
    }
}

@Composable
private fun RecRow(r: RecInfo, jobs: Jobs, open: () -> Unit) {
    val queued = r.id in jobs.queue
    val working = jobs.queue.firstOrNull() == r.id
    val status = when {
        working -> tr("Getting the words… {p}%", "p" to (jobs.share * 100).toInt())
        queued -> tr("Waiting for its turn to get the words")
        r.durationMs > 0uL && r.textDoneMs >= r.durationMs && r.words > 0u -> plural(r.words.toInt(), "1 word", "{n} words")
        r.textDoneMs > 0uL && r.textDoneMs >= r.durationMs -> tr("No speech heard")
        r.textDoneMs > 0uL -> tr("Words up to {time}", "time" to durationText(r.textDoneMs.toLong()))
        else -> tr("No words yet")
    }
    Card(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr("Open")) { open() }.testTag("rec-${r.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale()).format(Date(r.createdMs)) + " · " + durationText(r.durationMs.toLong()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(status, style = MaterialTheme.typography.bodySmall, color = if (working) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (working) LinearProgressIndicator(progress = { jobs.share }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

/** Dates in the app's language: the device's own style when it speaks it, else plain English (APP-RULES 163/185). */
fun locale(): java.util.Locale = when {
    Lang.spanish -> java.util.Locale.forLanguageTag("es-419")
    java.util.Locale.getDefault().language == "en" -> java.util.Locale.getDefault()
    else -> java.util.Locale.ENGLISH
}

// ---------------------------------------------------------------- recording

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingScreen(jobs: Jobs, toasts: Toasts, onDone: (String?) -> Unit, onBack: () -> Unit) {
    LaunchedEffect(jobs.recId) { if (jobs.recId == null) onBack() }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(if (jobs.paused) tr("Paused") else tr("Recording"), maxLines = 1) },
            navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Ic.Back, tr("Back")) } })
        Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(durationText(jobs.recMs), fontSize = 56.sp, fontWeight = FontWeight.Light, modifier = Modifier.testTag("recTime"))
            Spacer(Modifier.height(16.dp))
            // the level, so the person sees the microphone hears them
            val lv = jobs.level
            Box(Modifier.fillMaxWidth(0.7f).height(12.dp).semantics { contentDescription = tr("Sound level") }) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {}
                Surface(Modifier.fillMaxWidth(kotlin.math.sqrt(lv).coerceIn(0.02f, 1f)).height(12.dp), color = MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.small) {}
            }
            Spacer(Modifier.height(16.dp))
            if (jobs.marks.isNotEmpty()) Text(plural(jobs.marks.size, "1 mark", "{n} marks") + " · " + tr("last at {time}", "time" to durationText(jobs.marks.last())),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("markCount"))
            Text(tr("You can lock the screen or use other apps: Graba keeps recording."), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
        FlowRow(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (jobs.paused) jobs.resume() else jobs.pause() }, modifier = Modifier.heightIn(min = 56.dp).testTag("pause")) {
                Icon(if (jobs.paused) Ic.Mic else Ic.Pause, null)
                Spacer(Modifier.size(6.dp))
                Text(if (jobs.paused) tr("Go on") else tr("Pause"))
            }
            // no toast: it would cover Stop for 5 s; the count above says it, and is read out
            OutlinedButton(onClick = { jobs.mark() }, modifier = Modifier.heightIn(min = 56.dp).testTag("mark")) {
                Icon(Ic.Flag, null)
                Spacer(Modifier.size(6.dp))
                Text(tr("Mark"))
            }
            Button(onClick = {
                val id = jobs.stopRecording()
                if (id != null && jobs.haveModel()) jobs.transcribe(id)
                onDone(id)
            }, modifier = Modifier.heightIn(min = 56.dp).testTag("stop")) {
                Icon(Ic.Stop, null)
                Spacer(Modifier.size(6.dp))
                Text(tr("Stop and keep"))
            }
        }
    }
}

// ---------------------------------------------------------------- one recording

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScreen(host: Host, jobs: Jobs, toasts: Toasts, id: String, at: Long, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var info by remember(id) { mutableStateOf<RecInfo?>(null) }
    var segs by remember(id) { mutableStateOf<List<Seg>>(emptyList()) }
    var bars by remember(id) { mutableStateOf<List<Float>>(emptyList()) }
    LaunchedEffect(id, jobs.version) {
        val r = withContext(Dispatchers.IO) { runCatching { jobs.recs.get(id) to jobs.recs.segments(id) }.getOrNull() }
        if (r == null) { onBack(); return@LaunchedEffect }
        info = r.first
        segs = r.second
        if (bars.isEmpty()) bars = withContext(Dispatchers.IO) { runCatching { jobs.recs.bars(id, 200u) }.getOrDefault(emptyList()) }
    }
    val r = info ?: return
    val player = remember(id) { host.player(jobs.recs.audioPath(id)) }
    DisposableEffect(id) { onDispose { player.release() } }
    var pos by remember(id) { mutableStateOf(0L) }
    var playing by remember(id) { mutableStateOf(false) }
    var speed by rememberSaveable(id) { mutableStateOf(1f) }
    LaunchedEffect(id, at) { if (at >= 0) { player.seek(at); pos = at } }
    LaunchedEffect(playing) {
        while (playing) {
            pos = player.position
            if (!player.playing) playing = false
            delay(100)
        }
        pos = player.position
    }
    fun seek(ms: Long, play: Boolean = false) {
        val t = ms.coerceIn(0, r.durationMs.toLong())
        player.seek(t)
        pos = t
        if (play && !playing) { player.play(); playing = true }
    }
    var more by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var pickLang by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Int?>(null) }
    var askRedo by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val current = segs.indexOfLast { it.startMs.toLong() <= pos }
    // the words follow the sound while it plays (APP-RULE 213)
    LaunchedEffect(current, playing) { if (playing && current >= 0) list.animateScrollToItem(current) }
    LaunchedEffect(id, at, segs.size) { if (at >= 0 && segs.isNotEmpty()) segs.indexOfLast { it.startMs.toLong() <= at }.takeIf { it >= 0 }?.let { list.scrollToItem(it) } }

    fun export(kind: String, save: Boolean) {
        scope.launch {
            val name = r.title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { tr("Recording") }
            val (file, mime) = withContext(Dispatchers.IO) {
                val dir = File(host.appFiles, "out").also { it.mkdirs(); it.listFiles()?.forEach { f -> f.delete() } }
                when (kind) {
                    "txt" -> File(dir, "$name.txt").also { it.writeText(jobs.recs.text(id, true)) } to "text/plain"
                    "srt" -> File(dir, "$name.srt").also { it.writeText(jobs.recs.srt(id)) } to "application/x-subrip"
                    else -> File(jobs.recs.audioPath(id)) to "audio/wav"
                }
            }
            val shown = if (kind == "wav") "$name.wav" else file.name
            if (save) host.save(shown, mime, file) { where -> if (where != null) toasts.say(tr("Saved: {name}", "name" to where)) }
            else { host.share(shown, mime, file); host.shareNote?.let { toasts.say(it) } }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = {
            Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable(role = Role.Button, onClickLabel = tr("Rename")) { rename = true }.testTag("title"))
        }, navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Ic.Back, tr("Back")) } }, actions = {
            Box {
                IconButton(onClick = { more = true }, modifier = Modifier.testTag("more")) { Icon(Ic.More, tr("More")) }
                DropdownMenu(more, { more = false }) {
                    val hasWords = segs.isNotEmpty()
                    if (hasWords) {
                        DropdownMenuItem(text = { Text(tr("Share the words")) }, onClick = { more = false; export("txt", false) }, modifier = Modifier.testTag("shareText"))
                        DropdownMenuItem(text = { Text(tr("Copy the words")) }, onClick = {
                            more = false
                            scope.launch { host.copyText(withContext(Dispatchers.IO) { jobs.recs.text(id, false) }); toasts.say(tr("Copied")) }
                        }, modifier = Modifier.testTag("copyText"))
                        DropdownMenuItem(text = { Text(tr("Save the words (.txt)")) }, onClick = { more = false; export("txt", true) }, modifier = Modifier.testTag("saveText"))
                        DropdownMenuItem(text = { Text(tr("Save as subtitles (.srt)")) }, onClick = { more = false; export("srt", true) }, modifier = Modifier.testTag("saveSrt"))
                    }
                    DropdownMenuItem(text = { Text(tr("Share the sound")) }, onClick = { more = false; export("wav", false) }, modifier = Modifier.testTag("shareSound"))
                    DropdownMenuItem(text = { Text(tr("Save the sound (.wav)")) }, onClick = { more = false; export("wav", true) }, modifier = Modifier.testTag("saveSound"))
                    DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { more = false; rename = true }, modifier = Modifier.testTag("rename"))
                    DropdownMenuItem(text = { Text(tr("Language: {lang}", "lang" to langName(r.lang))) }, onClick = { more = false; pickLang = true }, modifier = Modifier.testTag("lang"))
                    if (hasWords && id !in jobs.queue) DropdownMenuItem(text = { Text(tr("Get the words again")) }, onClick = { more = false; askRedo = true }, modifier = Modifier.testTag("redo"))
                    DropdownMenuItem(text = { Text(tr("Delete")) }, onClick = {
                        more = false
                        jobs.stopText(id)
                        player.pause()
                        scope.launch {
                            withContext(Dispatchers.IO) { runCatching { jobs.recs.delete(id) } }
                            jobs.changed()
                            onBack()
                            // Undo in the toast (APP-RULE 240); the trash empties at the next start
                            toasts.say(tr("Deleted: {title}", "title" to r.title), tr("Undo")) {
                                runCatching { jobs.recs.restore(id) }
                                jobs.changed()
                            }
                        }
                    }, modifier = Modifier.testTag("delete"))
                }
            }
        })
        // the sound: a picture of its loudness with the marks; tap to go to a place
        val dur = r.durationMs.toLong().coerceAtLeast(1)
        val barColor = MaterialTheme.colorScheme.outline
        val doneColor = MaterialTheme.colorScheme.primary
        val markColor = MaterialTheme.colorScheme.error
        Canvas(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp)
            .pointerInput(id, dur) { detectTapGestures { o -> seek((o.x / size.width * dur).toLong()) } }
            .semantics { contentDescription = tr("Sound of the recording: tap to go to a place"); stateDescription = durationText(pos) + " / " + durationText(dur) }
            .testTag("wave")) {
            val n = bars.size.coerceAtLeast(1)
            val w = size.width / n
            val head = pos.toFloat() / dur
            bars.forEachIndexed { i, b ->
                val h = (b.coerceIn(0.02f, 1f)) * size.height
                drawRect(if (i.toFloat() / n <= head) doneColor else barColor, Offset(i * w, (size.height - h) / 2), Size((w * 0.7f).coerceAtLeast(1f), h))
            }
            for (m in r.marks) drawRect(markColor, Offset(m.toFloat() / dur * size.width - 1.5f, 0f), Size(3f, size.height))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(durationText(pos), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp).testTag("pos"))
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { seek(pos - 10_000) }, modifier = Modifier.testTag("back10")) { Icon(Ic.TurnLeft, tr("Back 10 seconds")) }
            FilledIconButton(onClick = {
                if (playing) { player.pause(); playing = false } else { if (pos >= dur - 200) seek(0); player.play(); playing = true }
            }, modifier = Modifier.size(56.dp).testTag("play")) { Icon(if (playing) Ic.Pause else Ic.Play, if (playing) tr("Pause") else tr("Play")) }
            IconButton(onClick = { seek(pos + 10_000) }, modifier = Modifier.testTag("fwd10")) { Icon(Ic.TurnLeft, tr("Forward 10 seconds"), Modifier.graphicsLayer { scaleX = -1f }) }
            Spacer(Modifier.weight(1f))
            if (host.canSpeed) TextButton(onClick = {
                speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; 2f -> 0.75f; else -> 1f }
                player.speed(speed)
            }, modifier = Modifier.testTag("speed").semantics { contentDescription = tr("Speed {x}", "x" to speedText(speed)) }) { Text(speedText(speed)) }
            else Text(durationText(dur), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        }
        HorizontalDivider()
        WordsPart(host, jobs, toasts, r, segs, current, playing, list, onSeek = { seek(it, play = true) }, onEdit = { edit = it }, modifier = Modifier.weight(1f))
    }

    if (rename) {
        var t by remember { mutableStateOf(r.title) }
        AlertDialog(onDismissRequest = { rename = false }, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
            title = { Text(tr("Rename")) },
            text = { OutlinedTextField(t, { t = it.take(120) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("renameField")) },
            confirmButton = { TextButton(onClick = {
                if (t.isNotBlank()) { runCatching { jobs.recs.rename(id, t) }; jobs.changed() }
                rename = false
            }, modifier = Modifier.testTag("renameOk")) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { rename = false }) { Text(tr("Cancel")) } })
    }
    if (pickLang) LangDialog(r.lang, onClose = { pickLang = false }) { code ->
        pickLang = false
        runCatching { jobs.recs.setLang(id, code) }
        jobs.changed()
        if (segs.isNotEmpty()) askRedo = true
    }
    if (askRedo) {
        val edited = remember { runCatching { jobs.recs.edited(id) }.getOrDefault(false) }
        AlertDialog(onDismissRequest = { askRedo = false }, title = { Text(tr("Get the words again?")) },
            text = { Text(if (edited) tr("The words you corrected by hand are replaced too.") else tr("The words are written again from the start, in {lang}.", "lang" to langName(r.lang))) },
            confirmButton = { TextButton(onClick = {
                askRedo = false
                runCatching { jobs.recs.clearText(id) }
                jobs.changed()
                if (jobs.haveModel()) jobs.transcribe(id)
            }, modifier = Modifier.testTag("redoOk")) { Text(tr("Write them again")) } },
            dismissButton = { TextButton(onClick = { askRedo = false }) { Text(tr("Cancel")) } })
    }
    edit?.let { i ->
        val s = segs.getOrNull(i) ?: return@let
        var t by remember(i) { mutableStateOf(s.text) }
        AlertDialog(onDismissRequest = { edit = null }, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
            title = { Text(tr("Correct the words at {time}", "time" to durationText(s.startMs.toLong()))) },
            text = { OutlinedTextField(t, { t = it.take(2000) }, modifier = Modifier.fillMaxWidth().testTag("editField")) },
            confirmButton = { TextButton(onClick = {
                runCatching { jobs.recs.editSegment(id, i.toUInt(), t) }
                jobs.changed()
                edit = null
            }, modifier = Modifier.testTag("editOk")) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text(tr("Cancel")) } })
    }
}

fun speedText(x: Float) = when (x) { 0.75f -> "0.75×"; 1.5f -> "1.5×"; 2f -> "2×"; else -> "1×" }

@Composable
private fun WordsPart(host: Host, jobs: Jobs, toasts: Toasts, r: RecInfo, segs: List<Seg>, current: Int, playing: Boolean,
                      list: androidx.compose.foundation.lazy.LazyListState, onSeek: (Long) -> Unit, onEdit: (Int) -> Unit, modifier: Modifier) {
    val id = r.id
    val working = jobs.queue.firstOrNull() == id
    val waiting = id in jobs.queue && !working
    val complete = r.durationMs > 0uL && r.textDoneMs >= r.durationMs
    Column(modifier.fillMaxWidth()) {
        when {
            working -> Column(Modifier.fillMaxWidth().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("working")) {
                Text(tr("Getting the words… {p}%", "p" to (jobs.share * 100).toInt()), style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(progress = { jobs.share }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Text((jobs.leftMs?.let { aboutLeft(it) + ". " } ?: "") + tr("You can leave the app: it goes on, and stops if you close it."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { jobs.stopText(id) }, modifier = Modifier.testTag("stopText")) { Text(tr("Stop for now")) }
            }
            waiting -> Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Waiting for its turn to get the words"), Modifier.weight(1f))
                TextButton(onClick = { jobs.stopText(id) }) { Text(tr("Cancel")) }
            }
            !complete -> GetWords(host, jobs, r, segs.isNotEmpty())
        }
        if (segs.isEmpty() && complete) Text(tr("No speech was heard in this recording."), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxSize().testTag("words"), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(segs, key = { i, _ -> "s-$i" }) { i, s ->
                val here = i == current
                Row(Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = tr("Play from here")) { onSeek(s.startMs.toLong()) }
                    .padding(horizontal = 16.dp, vertical = 8.dp).testTag("seg-$i"), verticalAlignment = Alignment.Top) {
                    Text(durationText(s.startMs.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.widthIn(min = 44.dp).padding(top = 3.dp))
                    Text(s.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (here && playing) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (here) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f))
                    IconButton(onClick = { onEdit(i) }, modifier = Modifier.size(40.dp).testTag("edit-$i")) { Icon(Ic.Fill, tr("Correct these words"), Modifier.size(18.dp)) }
                }
            }
        }
    }
}

/** The "Get the words" part: says what it needs (the model once, its size; APP-RULES 253/254) before it starts. */
@Composable
private fun GetWords(host: Host, jobs: Jobs, r: RecInfo, partly: Boolean) {
    val key = jobs.settings.model
    val have = remember(key, jobs.downloading) { jobs.haveModel(key) }
    val m = jobs.modelInfo(key)
    Card(Modifier.fillMaxWidth().padding(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (partly) tr("The words go up to {time}.", "time" to durationText(r.textDoneMs.toLong())) else tr("Get the words of this recording, written on this device."),
                style = MaterialTheme.typography.bodyMedium)
            Text(tr("Language: {lang}", "lang" to langName(r.lang)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val dl = jobs.downloading
            when {
                dl != null -> {
                    Text(tr("Getting the speech model: {got} of {size}", "got" to sizeLabel(dl), "size" to sizeLabel(m.bytes.toLong())), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    LinearProgressIndicator(progress = { (dl.toFloat() / m.bytes.toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { jobs.cancelDownload() }, modifier = Modifier.testTag("cancelDownload")) { Text(tr("Cancel")) }
                }
                !have -> {
                    Text(tr("Graba needs its speech model once: {size}. It stays on this device, and after that no internet is needed.", "size" to sizeLabel(m.bytes.toLong())),
                        style = MaterialTheme.typography.bodySmall)
                    jobs.downloadProblem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button(onClick = { jobs.getModel(key) { jobs.transcribe(r.id) } }, modifier = Modifier.heightIn(min = 48.dp).testTag("getModel")) {
                        Text(tr("Download {size} and get the words", "size" to sizeLabel(m.bytes.toLong())))
                    }
                }
                else -> Button(onClick = { jobs.transcribe(r.id) }, modifier = Modifier.heightIn(min = 48.dp).testTag("getWords")) {
                    Icon(Ic.Words, null)
                    Spacer(Modifier.size(8.dp))
                    Text(if (partly) tr("Go on getting the words") else tr("Get the words"))
                }
            }
        }
    }
}

@Composable
fun LangDialog(now: String, onClose: () -> Unit, pick: (String) -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(tr("What language is spoken?")) },
        text = {
            Column {
                for ((code, _) in LANG_NAMES) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(code == now, role = Role.RadioButton) { pick(code) }.testTag("lang-${code.ifEmpty { "auto" }}"),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(code == now, null)
                        Spacer(Modifier.size(8.dp))
                        Text(langName(code))
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text(tr("Cancel")) } })
}

// ---------------------------------------------------------------- search

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchScreenView(jobs: Jobs, onBack: () -> Unit, open: (String, Long) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<com.jurisgames.graba.core.Hit>>(emptyList()) }
    var titles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(q, jobs.version) {
        delay(200)
        hits = withContext(Dispatchers.IO) { runCatching { jobs.recs.search(q) }.getOrDefault(emptyList()) }
        titles = withContext(Dispatchers.IO) { runCatching { jobs.recs.list().associate { it.id to it.title } }.getOrDefault(emptyMap()) }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(tr("Search"), maxLines = 1) }, navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Ic.Back, tr("Back")) } })
        OutlinedTextField(q, { q = it.take(200) }, placeholder = { Text(tr("A word said in any recording")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("searchField"))
        if (q.isNotBlank()) Text(if (hits.size >= 500) tr("More than 500 found: add another word.") else plural(hits.size, "1 found", "{n} found"),
            Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("hitCount"),
            style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
            items(hits, key = { "h-" + it.id + ":" + it.seg }) { h ->
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(h.id, h.atMs.toLong()) }.padding(8.dp, 10.dp).testTag("hit")) {
                    Text((titles[h.id] ?: "") + if (h.seg >= 0) " · " + durationText(h.atMs.toLong()) else "", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (h.seg >= 0) Text(h.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsView(host: Host, jobs: Jobs, toasts: Toasts, onBack: () -> Unit, onDark: (DarkMode) -> Unit) {
    var model by remember { mutableStateOf(jobs.settings.model) }
    var lang by remember { mutableStateOf(jobs.settings.lang) }
    var dark by remember { mutableStateOf(darkMode(host.appFiles)) }
    var pickLang by remember { mutableStateOf(false) }
    var used by remember { mutableStateOf(0L) }
    LaunchedEffect(jobs.version) { used = withContext(Dispatchers.IO) { jobs.recs.bytesUsed().toLong() } }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(tr("Settings"), maxLines = 1) }, navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Ic.Back, tr("Back")) } })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text(tr("Speech model"), style = MaterialTheme.typography.titleSmall) }
            for ((key, label, note) in listOf(Triple("base", "Quick", "Good for clear speech. {size}."), Triple("small", "More exact", "Better with noise and accents, about 3 times slower. {size}."))) {
                item {
                    val m = jobs.modelInfo(key)
                    val have = jobs.haveModel(key)
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(model == key, role = Role.RadioButton) { model = key; jobs.settings.model = key }.testTag("model-$key"),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(model == key, null)
                        Spacer(Modifier.size(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tr(label))
                            Text(tr(note, "size" to sizeLabel(m.bytes.toLong())) + if (have) " " + tr("On this device.") else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (have && key != model) TextButton(onClick = { jobs.modelFile(key).delete(); jobs.changed(); toasts.say(tr("Removed: {size} free again", "size" to sizeLabel(m.bytes.toLong()))) },
                            modifier = Modifier.testTag("removeModel-$key")) { Text(tr("Remove")) }
                    }
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { pickLang = true }.padding(vertical = 6.dp).testTag("defaultLang")) {
                    Text(tr("Language of new recordings"))
                    Text(langName(lang), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { Text(tr("Look"), style = MaterialTheme.typography.titleSmall) }
            for (m in DarkMode.entries) item {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(dark == m, role = Role.RadioButton) { dark = m; setDarkMode(host.appFiles, m); onDark(m) }.testTag("dark-${m.key}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(dark == m, null)
                    Spacer(Modifier.size(8.dp))
                    Text(tr(m.label))
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                Text(tr("Recordings take {size} on this device. They are kept only here: save or share the ones you need elsewhere.", "size" to sizeLabel(used)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("used"))
            }
        }
    }
    if (pickLang) LangDialog(lang, onClose = { pickLang = false }) { code -> lang = code; jobs.settings.lang = code; pickLang = false }
}
