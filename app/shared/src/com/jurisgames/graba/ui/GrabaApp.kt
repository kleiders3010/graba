package com.jurisgames.graba.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

const val PRIVACY_URL = "https://apps.jurisgames.com/privacy/#graba"
const val SOURCE_URL = "https://github.com/kleiders3010/graba"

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

/** Keys a screen answers while it is open (desktop and Android keyboards): Space, ←, →, Ctrl+R. */
class Keys {
    var space: (() -> Unit)? = null
    var left: (() -> Unit)? = null
    var right: (() -> Unit)? = null
    var record: (() -> Unit)? = null
}

/** Where the app is. Kept across rotation and Android recreating the app (APP-RULE 171). */
private sealed interface Screen
private data object Home : Screen
private data object RecordScreen : Screen
/** One recording; [from] is where Back goes ("search" or home); [fresh] right after Stop (offers a name). */
private data class Detail(val id: String, val at: Long = -1, val from: String = "home", val fresh: Boolean = false) : Screen
private data object SearchScreen : Screen
private data object SettingsScreen : Screen

private fun Screen.key(): String = when (this) {
    Home -> "home"; RecordScreen -> "rec"; SearchScreen -> "search"; SettingsScreen -> "settings"
    is Detail -> "detail:$id:$at:$from:$fresh"
}

private fun screenOf(k: String): Screen = when {
    k == "rec" -> RecordScreen
    k == "search" -> SearchScreen
    k == "settings" -> SettingsScreen
    k.startsWith("detail:") -> k.split(":").let { Detail(it[1], it.getOrNull(2)?.toLongOrNull() ?: -1, it.getOrNull(3) ?: "home", it.getOrNull(4) == "true") }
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

/** "Saved in Downloads: Biology.txt", or without the place when the system doesn't say it (APP-RULE 206). */
fun savedText(place: String, name: String) = if (place.isBlank()) tr("Saved: {name}", "name" to name) else tr("Saved in {place}: {name}", "place" to place, "name" to name)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GrabaApp(host: Host, jobs: Jobs, back: BackHook, onDark: (DarkMode) -> Unit, incoming: List<Picked> = emptyList(), onIncomingTaken: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val toasts = remember { Toasts(scope, snack) }
    val keys = remember { Keys() }
    var screenKey by rememberSaveable { mutableStateOf(if (jobs.recId != null) "rec" else "home") }
    val screen = screenOf(screenKey)
    fun go(s: Screen) { screenKey = s.key() }
    // sound another app handed in (WhatsApp "Share", "Open with"): brought in like the button does (APP-RULE 222);
    // while another file comes in, these wait their turn (U-G25)
    LaunchedEffect(incoming) {
        if (incoming.isEmpty()) return@LaunchedEffect
        val list = incoming
        onIncomingTaken()
        if (screen !is Detail) go(Home)
        jobs.importFiles(list) { id, bad -> afterImport(id, bad, toasts, ::go) }
    }
    var feedback by remember { mutableStateOf(false) }

    // Android Back steps back inside the app before closing it (APP-RULE 170); from a search hit, back to the hits
    back.handler = when (screen) {
        Home -> null
        is Detail -> ({ go(if (screen.from == "search") SearchScreen else Home) })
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
    jobs.notice?.let { n ->
        LaunchedEffect(n) { toasts.say(n.text, n.action, n.onAction); jobs.notice = null }
    }
    jobs.openRequest?.let { id ->
        LaunchedEffect(id) { jobs.openRequest = null; go(Detail(id)) }
    }

    Scaffold(snackbarHost = {
        // above the screen's own bottom buttons, never over the next one to press (APP-RULE 265, U-G23)
        SnackbarHost(snack, Modifier.padding(bottom = when (screen) { Home -> 84.dp; RecordScreen -> 150.dp; else -> 0.dp }))
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val act: (() -> Unit)? = when {
                e.isCtrlPressed && e.key == Key.F -> ({ go(SearchScreen) })
                e.isCtrlPressed && e.key == Key.R -> keys.record
                e.key == Key.Spacebar -> keys.space
                e.key == Key.DirectionLeft -> keys.left
                e.key == Key.DirectionRight -> keys.right
                else -> null
            }
            act?.invoke()
            act != null
        }, contentAlignment = Alignment.TopCenter) {
            // a readable width on a wide desktop window (APP-RULE 168)
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                jobs.exporting?.let { what ->
                    Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp).testTag("exporting")) {
                        Text(what, style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { jobs.exportShare }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (screen) {
                        Home -> HomeScreen(host, jobs, toasts, keys, go = ::go, onFeedback = { feedback = true })
                        RecordScreen -> RecordingScreen(jobs, keys, onDone = { id -> go(if (id != null) Detail(id, fresh = true) else Home) }, onBack = { go(Home) })
                        is Detail -> DetailScreen(host, jobs, toasts, keys, screen.id, screen.at, screen.fresh,
                            onBack = { go(if (screen.from == "search") SearchScreen else Home) }, onNamed = { go(screen.copy(fresh = false)) })
                        SearchScreen -> SearchScreenView(jobs, keys, onBack = { go(Home) }, open = { id, at -> go(Detail(id, at, from = "search")) })
                        SettingsScreen -> SettingsView(host, jobs, toasts, keys, onBack = { go(Home) }, onDark = onDark)
                    }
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
private fun HomeScreen(host: Host, jobs: Jobs, toasts: Toasts, keys: Keys, go: (Screen) -> Unit, onFeedback: () -> Unit) {
    var list by remember { mutableStateOf<List<RecInfo>?>(null) }
    var micWhy by remember { mutableStateOf<MicTrouble?>(null) }
    LaunchedEffect(jobs.version) { list = withContext(Dispatchers.IO) { runCatching { jobs.recs.list() }.getOrDefault(emptyList()) } }
    var more by remember { mutableStateOf(false) }
    fun record() = jobs.startRecording { id, why -> if (id != null) go(RecordScreen) else if (why != null) micWhy = why }
    DisposableEffect(Unit) {
        keys.record = { if (jobs.recId == null) record() else go(RecordScreen) }
        onDispose { keys.record = null }
    }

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
        // the model download shows here too, not only on the recording that asked for it (U-G3)
        jobs.downloading?.let { dl ->
            val m = jobs.modelInfo(jobs.downloadKey ?: jobs.settings.model)
            Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp).testTag("homeDownload")) {
                Text(tr("Getting the speech model: {got} of {size}", "got" to sizeLabel(dl), "size" to sizeLabel(m.bytes.toLong())), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = coarseDownload(dl, m.bytes.toLong()); liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(progress = { (dl.toFloat() / m.bytes.toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        // the recording being made is the banner above, not a row that could be opened or deleted (U-G5)
        val items = list?.filter { it.id != jobs.recId }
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
            Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp).testTag("importing")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (jobs.importOf > 1) tr("Adding {name} ({n} of {m})…", "name" to name, "n" to jobs.importAt, "m" to jobs.importOf) else tr("Adding {name}…", "name" to name),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                    // APP-RULES 286: a long import can be stopped; what didn't come in is offered again
                    TextButton(onClick = { jobs.stopImporting() }, modifier = Modifier.heightIn(min = 48.dp).testTag("stopImport")) { Text(tr("Stop")) }
                }
                LinearProgressIndicator(progress = { jobs.importShare }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        // the two tasks the store names, one labelled tap each from the first screen (APP-RULE 221)
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { record() }, enabled = jobs.recId == null, modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("record")) {
                Icon(Ic.Mic, null)
                Spacer(Modifier.size(8.dp))
                Text(tr("Record"), maxLines = 1)
            }
            OutlinedButton(onClick = {
                host.pickAudio { picked -> jobs.importFiles(picked) { id, bad -> afterImport(id, bad, toasts, go) } }
            }, modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("import")) {
                Text(tr("Open an audio file"), maxLines = 2, textAlign = TextAlign.Center)
            }
        }
    }
    micWhy?.let { why ->
        // what to do next is a button, not only words (U-G11)
        AlertDialog(onDismissRequest = { micWhy = null },
            confirmButton = {
                when {
                    why == MicTrouble.Refused && host.canOpenSettings -> TextButton(onClick = { micWhy = null; host.openAppSettings() }, modifier = Modifier.testTag("openSettings")) { Text(tr("Open settings")) }
                    why == MicTrouble.Busy -> TextButton(onClick = { micWhy = null; record() }, modifier = Modifier.testTag("tryAgain")) { Text(tr("Try again")) }
                    else -> TextButton(onClick = { micWhy = null }) { Text(tr("OK")) }
                }
            },
            dismissButton = if (why == MicTrouble.Missing || (why == MicTrouble.Refused && !host.canOpenSettings)) null else ({ TextButton(onClick = { micWhy = null }) { Text(tr("Cancel")) } }),
            title = { Text(tr("The microphone didn't open")) },
            text = {
                Text(when (why) {
                    MicTrouble.Refused -> if (host.canOpenSettings) tr("Graba isn't allowed to use the microphone. In the settings, open Permissions and allow the microphone.")
                        else tr("Graba isn't allowed to use the microphone. Allow it in the system settings, then try again.")
                    MicTrouble.Busy -> tr("Another app is using the microphone (a call or another recorder). Close it and try again.")
                    MicTrouble.Missing -> tr("This device has no microphone Graba can use. Plug one in, or open an audio file instead.")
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
        val now = System.currentTimeMillis()
        val title = importTitle(p.name, now)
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
        working -> tr("Transcribing… {p}%", "p" to (jobs.share * 100).toInt())
        queued -> tr("Waiting for its turn to be transcribed")
        r.durationMs > 0uL && r.textDoneMs >= r.durationMs && r.words > 0u -> plural(r.words.toInt(), "1 word", "{n} words")
        r.textDoneMs > 0uL && r.textDoneMs >= r.durationMs -> tr("No speech heard")
        r.textDoneMs > 0uL -> tr("Transcribed up to {time}", "time" to durationText(r.textDoneMs.toLong()))
        else -> tr("Not transcribed yet")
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

/** What a screen reader hears about a running job: in quarters, so it isn't read out at every percent (U-G12). */
fun coarse(share: Float): Int = ((share.coerceIn(0f, 1f) * 4).toInt() * 25)
private fun coarseDownload(got: Long, total: Long) = tr("Getting the speech model: {p}% done", "p" to coarse(got.toFloat() / total.coerceAtLeast(1)))

// ---------------------------------------------------------------- recording

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingScreen(jobs: Jobs, keys: Keys, onDone: (String?) -> Unit, onBack: () -> Unit) {
    LaunchedEffect(jobs.recId) { if (jobs.recId == null) onBack() }
    DisposableEffect(Unit) {
        keys.space = { if (jobs.paused) jobs.resume() else jobs.pause() }
        onDispose { keys.space = null }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(if (jobs.paused) tr("Paused") else tr("Recording"), maxLines = 1) },
            navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Ic.Back, tr("Back")) } })
        Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(durationText(jobs.recMs), fontSize = 56.sp, fontWeight = FontWeight.Light, modifier = Modifier.testTag("recTime"))
            Spacer(Modifier.height(16.dp))
            // the level, so the person sees the microphone hears them; a screen reader hears it in words
            val lv = jobs.level
            Box(Modifier.fillMaxWidth(0.7f).height(12.dp).clearAndSetSemantics {
                contentDescription = tr("Sound level")
                stateDescription = if (jobs.paused) tr("Paused") else if (lv < 0.02f) tr("Silent") else tr("Hears you")
            }) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {}
                Surface(Modifier.fillMaxWidth(kotlin.math.sqrt(lv).coerceIn(0.02f, 1f)).height(12.dp), color = MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.small) {}
            }
            Spacer(Modifier.height(16.dp))
            if (jobs.marks.isNotEmpty()) Text(plural(jobs.marks.size, "1 mark", "{n} marks") + " · " + tr("last at {time}", "time" to durationText(jobs.marks.last())),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("markCount"))
            // a muted microphone and a filling disk are said while it records, not found out afterwards (U-G26)
            if (jobs.recQuiet) Text(tr("Graba hears nothing: check that the microphone is on and not muted."), color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("quiet"))
            jobs.recRoomMin?.let { m ->
                Text(plural(m, "This device has room for about 1 more minute.", "This device has room for about {n} more minutes."), color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("room"))
            }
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
            Button(onClick = { onDone(jobs.stopAndKeep()) }, modifier = Modifier.heightIn(min = 56.dp).testTag("stop")) {
                Icon(Ic.Stop, null)
                Spacer(Modifier.size(6.dp))
                Text(tr("Stop and keep"))
            }
        }
    }
}

// ---------------------------------------------------------------- one recording

/** The ±10 s buttons' icon: the turn arrow with "10" in it (U-G21). */
@Composable
private fun Skip10(forward: Boolean) {
    Box(contentAlignment = Alignment.Center) {
        Icon(Ic.TurnLeft, null, Modifier.graphicsLayer { if (forward) scaleX = -1f })
        Text("10", fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 3.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScreen(host: Host, jobs: Jobs, toasts: Toasts, keys: Keys, id: String, at: Long, fresh: Boolean, onBack: () -> Unit, onNamed: () -> Unit) {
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
    val dur = r.durationMs.toLong().coerceAtLeast(1)
    fun seek(ms: Long, play: Boolean = false) {
        val t = ms.coerceIn(0, r.durationMs.toLong())
        player.seek(t)
        pos = t
        if (play && !playing) { player.play(); playing = true }
    }
    fun toggle() { if (playing) { player.pause(); playing = false } else { if (pos >= dur - 200) seek(0); player.play(); playing = true } }
    var more by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var pickLang by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Int?>(null) }
    var askRedo by remember { mutableStateOf(false) }
    val dialogOpen = rename || pickLang || edit != null || askRedo || fresh
    DisposableEffect(dialogOpen) {
        if (!dialogOpen) {
            keys.space = { toggle() }
            keys.left = { seek(pos - 10_000) }
            keys.right = { seek(pos + 10_000) }
        }
        onDispose { keys.space = null; keys.left = null; keys.right = null }
    }
    val list = rememberLazyListState()
    val current = segs.indexOfLast { it.startMs.toLong() <= pos }
    // the words follow the sound while it plays (APP-RULE 213), until the person scrolls away themselves (U-G22)
    var follow by remember(id) { mutableStateOf(true) }
    var autoScroll by remember { mutableStateOf(false) }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (it && !autoScroll) follow = false } }
    LaunchedEffect(current, playing, follow) {
        if (playing && follow && current >= 0) { autoScroll = true; try { list.animateScrollToItem(current) } finally { autoScroll = false } }
    }
    LaunchedEffect(id, at, segs.size) { if (at >= 0 && segs.isNotEmpty()) segs.indexOfLast { it.startMs.toLong() <= at }.takeIf { it >= 0 }?.let { list.scrollToItem(it) } }

    fun save(kind: String) {
        val (name, mime) = jobs.exportName(kind)
        host.save(name, mime, kind) { place -> if (place != null) toasts.say(savedText(place, name)) }
    }
    /** Each share gets its own folder, so a second share never takes away a file an app is still reading (U-G28). */
    fun shareSound() {
        if (jobs.exporting != null) return
        scope.launch {
            val (name, _) = jobs.exportName("wav:$id")
            jobs.exporting = tr("Making a smaller copy for sending…")
            jobs.exportShare = 0f
            val out = withContext(Dispatchers.IO) {
                val dir = File(host.appFiles, "out/" + System.nanoTime()).also { it.mkdirs() }
                val wav = File(jobs.recs.audioPath(id))
                val (ext, mime) = host.compressed
                val small = File(dir, name.substringBeforeLast('.') + "." + ext)
                // AAC where the platform has it: about a quarter of the WAV, and chats show it as sound (U-G10)
                if (host.compress(wav, small) { s -> scope.launch { jobs.exportShare = s }; true }) small to mime
                else {
                    small.delete()
                    // the recording itself under its name: a link, not a 100 MB copy (U-G1)
                    val f = File(dir, name)
                    runCatching { java.nio.file.Files.createLink(f.toPath(), wav.toPath()) }.onFailure { runCatching { wav.copyTo(f, overwrite = true) } }
                    f to "audio/wav"
                }
            }
            jobs.exporting = null
            host.share(out.first.name, out.second, out.first)
            host.shareNote?.let { toasts.say(it) }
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
                        // the text itself, so a chat gets words to read and not an attachment (U-G10)
                        DropdownMenuItem(text = { Text(tr("Share the text")) }, onClick = {
                            more = false
                            scope.launch { host.shareText(withContext(Dispatchers.IO) { jobs.recs.text(id, false) }); host.shareNote?.let { toasts.say(tr("Copied")) } }
                        }, modifier = Modifier.testTag("shareText"))
                        DropdownMenuItem(text = { Text(tr("Copy the text")) }, onClick = {
                            more = false
                            scope.launch { host.copyText(withContext(Dispatchers.IO) { jobs.recs.text(id, false) }); toasts.say(tr("Copied")) }
                        }, modifier = Modifier.testTag("copyText"))
                        DropdownMenuItem(text = { Text(tr("Save the text (.txt)")) }, onClick = { more = false; save("txt:$id") }, modifier = Modifier.testTag("saveText"))
                        DropdownMenuItem(text = { Text(tr("Save as subtitles (.srt)")) }, onClick = { more = false; save("srt:$id") }, modifier = Modifier.testTag("saveSrt"))
                    }
                    DropdownMenuItem(text = { Text(tr("Share the sound")) }, onClick = { more = false; shareSound() }, modifier = Modifier.testTag("shareSound"))
                    DropdownMenuItem(text = { Text(tr("Save the sound (.wav)")) }, onClick = { more = false; save("wav:$id") }, modifier = Modifier.testTag("saveSound"))
                    DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { more = false; rename = true }, modifier = Modifier.testTag("rename"))
                    DropdownMenuItem(text = { Text(tr("Language: {lang}", "lang" to langName(r.lang))) }, onClick = { more = false; pickLang = true }, modifier = Modifier.testTag("lang"))
                    if (hasWords && id !in jobs.queue) DropdownMenuItem(text = { Text(tr("Transcribe again")) }, onClick = { more = false; askRedo = true }, modifier = Modifier.testTag("redo"))
                    DropdownMenuItem(text = { Text(tr("Delete")) }, onClick = {
                        more = false
                        player.pause()
                        playing = false
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { jobs.delete(id) }
                            if (!ok) { toasts.say(tr("It couldn't be deleted. Try again.")); return@launch }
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
        // right after Stop: a name, or keep the date (U-G24)
        if (fresh) {
            var t by remember(id) { mutableStateOf("") }
            Row(Modifier.fillMaxWidth().padding(12.dp, 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(t, { t = it.take(120) }, singleLine = true, placeholder = { Text(tr("Name it (optional)")) },
                    modifier = Modifier.weight(1f).testTag("nameIt"))
                TextButton(onClick = {
                    if (t.isNotBlank()) { runCatching { jobs.recs.rename(id, t) }; jobs.changed() }
                    onNamed()
                }, modifier = Modifier.heightIn(min = 48.dp).testTag("nameItOk")) { Text(if (t.isBlank()) tr("Skip") else tr("Save")) }
            }
        }
        // the sound: a picture of its loudness with the marks; tap or drag to go to a place
        val barColor = MaterialTheme.colorScheme.outline
        val doneColor = MaterialTheme.colorScheme.primary
        val markColor = MaterialTheme.colorScheme.error
        Canvas(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp)
            .pointerInput(id, dur) { detectTapGestures { o -> seek((o.x / size.width * dur).toLong()) } }
            .pointerInput(id, dur) { detectHorizontalDragGestures { ch, _ -> seek((ch.position.x / size.width * dur).toLong()) } }
            // a screen reader gets a slider and a play/pause action, not a tap in the middle (U-G12)
            .semantics {
                contentDescription = tr("Sound of the recording")
                stateDescription = durationText(pos) + " / " + durationText(dur)
                progressBarRangeInfo = ProgressBarRangeInfo(pos.toFloat() / dur, 0f..1f)
                setProgress(tr("Go to a place")) { v -> seek((v * dur).toLong()); true }
                onClick(if (playing) tr("Pause") else tr("Play")) { toggle(); true }
            }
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
            // where it is and how long it is, on every platform (U-G9)
            Text(durationText(pos) + " / " + durationText(dur), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp).testTag("pos"))
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { seek(pos - 10_000) }, modifier = Modifier.semantics { contentDescription = tr("Back 10 seconds") }.testTag("back10")) { Skip10(false) }
            FilledIconButton(onClick = { toggle() }, modifier = Modifier.size(56.dp).testTag("play")) { Icon(if (playing) Ic.Pause else Ic.Play, if (playing) tr("Pause") else tr("Play")) }
            IconButton(onClick = { seek(pos + 10_000) }, modifier = Modifier.semantics { contentDescription = tr("Forward 10 seconds") }.testTag("fwd10")) { Skip10(true) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = {
                speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; 2f -> 0.75f; else -> 1f }
                player.speed(speed)
            }, modifier = Modifier.heightIn(min = 48.dp).testTag("speed").semantics { contentDescription = tr("Speed {x}", "x" to speedText(speed)) }) { Text(speedText(speed)) }
        }
        // the marks made while recording, to jump to (U-G9)
        if (r.marks.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            r.marks.forEachIndexed { i, m ->
                AssistChip(onClick = { seek(m.toLong()) }, label = { Text(tr("Mark {n} · {time}", "n" to i + 1, "time" to durationText(m.toLong()))) },
                    leadingIcon = { Icon(Ic.Flag, null, Modifier.size(16.dp)) }, modifier = Modifier.testTag("markChip-$i"))
            }
        }
        if (playing && !follow) TextButton(onClick = { follow = true }, modifier = Modifier.padding(horizontal = 8.dp).testTag("backToNow")) { Text(tr("Back to what's playing")) }
        HorizontalDivider()
        WordsPart(host, jobs, r, segs, current, playing, list, onSeek = { seek(it, play = true) }, onEdit = { edit = it }, modifier = Modifier.weight(1f))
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
        if (id in jobs.queue) { jobs.redoIn(id, code); return@LangDialog }
        runCatching { jobs.recs.setLang(id, code) }
        jobs.changed()
        if (segs.isNotEmpty()) askRedo = true
    }
    if (askRedo) {
        val edited = remember { runCatching { jobs.recs.edited(id) }.getOrDefault(false) }
        AlertDialog(onDismissRequest = { askRedo = false }, title = { Text(tr("Transcribe again?")) },
            text = { Text(if (edited) tr("The lines you corrected by hand are replaced too.") else tr("It is transcribed again from the start, in {lang}.", "lang" to langName(r.lang))) },
            confirmButton = { TextButton(onClick = {
                askRedo = false
                runCatching { jobs.recs.clearText(id) }
                jobs.changed()
                if (jobs.haveModel()) jobs.transcribe(id)
            }, modifier = Modifier.testTag("redoOk")) { Text(tr("Transcribe again")) } },
            dismissButton = { TextButton(onClick = { askRedo = false }) { Text(tr("Cancel")) } })
    }
    edit?.let { i ->
        val s = segs.getOrNull(i) ?: return@let
        var t by remember(i) { mutableStateOf(s.text) }
        AlertDialog(onDismissRequest = { edit = null }, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
            title = { Text(tr("Correct the text at {time}", "time" to durationText(s.startMs.toLong()))) },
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
private fun WordsPart(host: Host, jobs: Jobs, r: RecInfo, segs: List<Seg>, current: Int, playing: Boolean,
                      list: androidx.compose.foundation.lazy.LazyListState, onSeek: (Long) -> Unit, onEdit: (Int) -> Unit, modifier: Modifier) {
    val id = r.id
    val working = jobs.queue.firstOrNull() == id
    val waiting = id in jobs.queue && !working
    val complete = r.durationMs > 0uL && r.textDoneMs >= r.durationMs
    var changeLang by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        when {
            working -> Column(Modifier.fillMaxWidth().padding(16.dp).testTag("working")) {
                val p = (jobs.share * 100).toInt()
                Text(tr("Transcribing… {p}%", "p" to p), style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = tr("Transcribing: {p}% done", "p" to coarse(jobs.share)); liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(progress = { jobs.share }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                // the language it heard, while it is still early to change it (U-G2)
                jobs.heard[id]?.let { heard ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Heard: {lang}", "lang" to langName(heard)), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { changeLang = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("changeLang")) { Text(tr("Not {lang}? Change", "lang" to langName(heard))) }
                    }
                }
                val left = jobs.leftMs
                Text((left?.let { aboutLeft(it) + ". " } ?: "") + tr("You can use other apps meanwhile. If Graba is closed, it goes on the next time you open it."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // a long one works the phone hard: said once it is clear it will take a while (U-G6)
                if (left != null && left > 10 * 60_000) Text(tr("This uses a lot of battery: best with the charger plugged in."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp).testTag("battery"))
                TextButton(onClick = { jobs.stopText(id) }, modifier = Modifier.testTag("stopText")) { Text(tr("Stop for now")) }
            }
            waiting -> Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Waiting for its turn to be transcribed"), Modifier.weight(1f))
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
                    .padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp).testTag("seg-$i"), verticalAlignment = Alignment.Top) {
                    Text(durationText(s.startMs.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.widthIn(min = 44.dp).padding(top = 7.dp))
                    Text(s.text, Modifier.weight(1f).padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (here && playing) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (here) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f))
                    // 48 dp: a whole touch target (U-G21)
                    IconButton(onClick = { onEdit(i) }, modifier = Modifier.size(48.dp).testTag("edit-$i")) {
                        Icon(Ic.Fill, tr("Correct this line"), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (changeLang) LangDialog(jobs.heard[id] ?: "", onClose = { changeLang = false }) { code ->
        changeLang = false
        jobs.redoIn(id, code)
    }
}

/** The "Transcribe" part: says what it needs (the model once, its size; APP-RULES 253/254) before it starts. */
@Composable
private fun GetWords(host: Host, jobs: Jobs, r: RecInfo, partly: Boolean) {
    val key = jobs.settings.model
    val have = jobs.haveModel(key)
    val m = jobs.modelInfo(key)
    Card(Modifier.fillMaxWidth().padding(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (partly) tr("Transcribed up to {time}.", "time" to durationText(r.textDoneMs.toLong())) else tr("Transcribe this recording, here on this device."),
                style = MaterialTheme.typography.bodyMedium)
            Text(tr("Language: {lang}", "lang" to langName(r.lang)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val dl = jobs.downloading
            when {
                !jobs.modelsChecked -> Text(tr("Checking the speech model…"), style = MaterialTheme.typography.bodySmall)
                dl != null -> {
                    Text(tr("Getting the speech model: {got} of {size}", "got" to sizeLabel(dl), "size" to sizeLabel(m.bytes.toLong())),
                        modifier = Modifier.clearAndSetSemantics { contentDescription = coarseDownload(dl, m.bytes.toLong()); liveRegion = LiveRegionMode.Polite })
                    LinearProgressIndicator(progress = { (dl.toFloat() / m.bytes.toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text(tr("Keep Graba open until it finishes: the screen stays on."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { jobs.cancelDownload() }, modifier = Modifier.testTag("cancelDownload")) { Text(tr("Cancel")) }
                }
                !have -> {
                    Text(tr("Graba needs its speech model once: {size}. It stays on this device, and after that no internet is needed.", "size" to sizeLabel(m.bytes.toLong())),
                        style = MaterialTheme.typography.bodySmall)
                    // mobile data costs money: said before, not after (APP-RULE 254)
                    if (host.metered) Text(tr("You're on mobile data: this uses {size} of your data plan.", "size" to sizeLabel(m.bytes.toLong())),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("metered"))
                    jobs.downloadProblem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button(onClick = { jobs.getModel(key) { jobs.transcribe(r.id) } }, modifier = Modifier.heightIn(min = 48.dp).testTag("getModel")) {
                        Text(tr("Download {size} and transcribe", "size" to sizeLabel(m.bytes.toLong())))
                    }
                }
                else -> Button(onClick = { jobs.transcribe(r.id) }, modifier = Modifier.heightIn(min = 48.dp).testTag("getWords")) {
                    Icon(Ic.Words, null)
                    Spacer(Modifier.size(8.dp))
                    Text(if (partly) tr("Continue transcribing") else tr("Transcribe"))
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
private fun SearchScreenView(jobs: Jobs, keys: Keys, onBack: () -> Unit, open: (String, Long) -> Unit) {
    val q = jobs.lastSearch
    var hits by remember { mutableStateOf<List<com.jurisgames.graba.core.Hit>>(emptyList()) }
    var titles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(q, jobs.version) {
        delay(200)
        hits = withContext(Dispatchers.IO) { runCatching { jobs.recs.search(q) }.getOrDefault(emptyList()) }
        titles = withContext(Dispatchers.IO) { runCatching { jobs.recs.list().associate { it.id to it.title } }.getOrDefault(emptyMap()) }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(tr("Search"), maxLines = 1) }, navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Ic.Back, tr("Back")) } })
        OutlinedTextField(q, { jobs.lastSearch = it.take(200) }, placeholder = { Text(tr("A word said in any recording")) }, singleLine = true,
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
private fun SettingsView(host: Host, jobs: Jobs, toasts: Toasts, keys: Keys, onBack: () -> Unit, onDark: (DarkMode) -> Unit) {
    var model by remember { mutableStateOf(jobs.settings.model) }
    var lang by remember { mutableStateOf(jobs.settings.lang) }
    var dark by remember { mutableStateOf(darkMode(host.appFiles)) }
    var pickLang by remember { mutableStateOf(false) }
    var used by remember { mutableStateOf(0L) }
    LaunchedEffect(jobs.version) { used = withContext(Dispatchers.IO) { jobs.recs.bytesUsed().toLong() } }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(tr("Settings"), maxLines = 1) }, navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Ic.Back, tr("Back")) } })
        LazyColumn(Modifier.fillMaxSize().testTag("settingsList"), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text(tr("Speech model"), style = MaterialTheme.typography.titleSmall) }
            for ((key, label, note) in listOf(Triple("base", "Quick", "Good for clear speech. {size}."), Triple("small", "More exact", "Better with noise and accents, about 3 times slower. {size}."))) {
                item {
                    val m = jobs.modelInfo(key)
                    val have = jobs.haveModel(key)
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(model == key, role = Role.RadioButton) { model = key; jobs.settings.model = key; jobs.changed() }.testTag("model-$key"),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(model == key, null)
                        Spacer(Modifier.size(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tr(label))
                            Text(tr(note, "size" to sizeLabel(m.bytes.toLong())) + if (have) " " + tr("On this device.") else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (have && key != model) TextButton(onClick = { jobs.removeModel(key); toasts.say(tr("Removed: {size} free again", "size" to sizeLabel(m.bytes.toLong()))) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("removeModel-$key")) { Text(tr("Remove")) }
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
            // the recordings past this device: one file with all of them, and bringing it back (U-G14)
            item { Text(tr("Your recordings"), style = MaterialTheme.typography.titleSmall) }
            item {
                Text(tr("Recordings take {size} on this device and are not in the phone's own backups. Save a copy of all of them to keep them elsewhere.", "size" to sizeLabel(used)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("used"))
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        if (jobs.exporting == null) {
                            val (name, mime) = jobs.exportName("all")
                            host.save(name, mime, "all") { place -> if (place != null) toasts.say(savedText(place, name)) }
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp).testTag("saveAll")) { Text(tr("Save all recordings")) }
                    OutlinedButton(onClick = {
                        host.pickBackup { p -> if (p != null) jobs.restoreBackup(p) { added, bad -> toasts.say(backupBroughtBack(p.name, added, bad)) } }
                    }, enabled = jobs.importing == null, modifier = Modifier.heightIn(min = 48.dp).testTag("restore")) { Text(tr("Bring back saved recordings")) }
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { Text(tr("About Graba"), style = MaterialTheme.typography.titleSmall) }
            item {
                Text(tr("Version {v}. Speech becomes text on this device with whisper.cpp; nothing you record is sent anywhere.", "v" to AppInfo.version),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { host.openUrl(PRIVACY_URL) }, modifier = Modifier.heightIn(min = 48.dp).testTag("privacy")) { Text(tr("Privacy")) }
                    TextButton(onClick = { host.openUrl(SOURCE_URL) }, modifier = Modifier.heightIn(min = 48.dp).testTag("source")) { Text(tr("Source code")) }
                }
            }
        }
    }
    if (pickLang) LangDialog(lang, onClose = { pickLang = false }) { code -> lang = code; jobs.settings.lang = code; pickLang = false }
}

/** What a backup restore brought back, in words (the button's answer, and APP-RULES 285's late answer). */
fun backupBroughtBack(name: String, added: Int, bad: Int): String = when {
    bad < 0 -> tr("{name} isn't a Graba backup.", "name" to name)
    added == 0 && bad == 0 -> tr("All the recordings in it are already here.")
    bad > 0 -> plural(added, "1 recording brought back; some couldn't be read.", "{n} recordings brought back; some couldn't be read.")
    else -> plural(added, "1 recording brought back.", "{n} recordings brought back.")
}
