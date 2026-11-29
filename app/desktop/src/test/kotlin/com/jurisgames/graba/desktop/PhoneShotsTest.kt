package com.jurisgames.graba.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.jurisgames.graba.core.Recordings
import com.jurisgames.graba.ui.AppTheme
import com.jurisgames.graba.ui.BackHook
import com.jurisgames.graba.ui.DarkMode
import com.jurisgames.graba.ui.GrabaApp
import com.jurisgames.graba.ui.Jobs
import com.jurisgames.graba.ui.Lang
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.assertTrue

/**
 * The app on a phone-sized screen with a lived-in set of recordings: home, recording, the words, search, settings.
 * With -Pshots=<folder> it saves the pictures (the store pictures come from here, APP-RULE 186; -Pstore=true for the
 * Play size, -Plang=es for Spanish). The small-phone pass checks every button fits (APP-RULE 196).
 */
@OptIn(ExperimentalTestApi::class)
class PhoneShotsTest {
    private val store = System.getProperty("gr.shots.store") == "true"
    private val out = System.getProperty("gr.shots")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
    private val es = Lang.spanish

    /** Speech-like sound: bursts of a voice-band tone with pauses, so the loudness picture looks like talk. */
    private fun sound(f: File, seconds: Int, seed: Int) {
        val n = seconds * 16_000
        val b = java.io.ByteArrayOutputStream(44 + n * 2)
        fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        b.write("RIFF".toByteArray()); b.write(le32(36 + n * 2)); b.write("WAVEfmt ".toByteArray())
        b.write(le32(16)); b.write(byteArrayOf(1, 0, 1, 0)); b.write(le32(16_000)); b.write(le32(32_000)); b.write(byteArrayOf(2, 0, 16, 0))
        b.write("data".toByteArray()); b.write(le32(n * 2))
        val r = java.util.Random(seed.toLong())
        var amp = 0.0
        var target = 0.5
        for (i in 0 until n) {
            if (i % 6400 == 0) target = if (r.nextDouble() < 0.3) 0.01 else 0.15 + r.nextDouble() * 0.85
            amp += (target - amp) * 0.002
            val v = (amp * (sin(2 * PI * 180 * i / 16_000.0) * 0.6 + (r.nextDouble() - 0.5) * 0.5) * 12_000).toInt()
            b.write(v and 0xff); b.write((v shr 8) and 0xff)
        }
        f.writeBytes(b.toByteArray())
    }

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** One recording in the store's own folder format (meta.json, text.json, audio.wav). */
    private fun seed(root: File, id: String, title: String, at: Long, seconds: Int, lines: List<String>, marks: List<Long> = emptyList(), from: String = "") {
        val d = File(root, "rec/$id").apply { mkdirs() }
        sound(File(d, "audio.wav"), seconds, id.hashCode())
        d.resolve("meta.json").writeText("{\"title\":${q(title)},\"created_ms\":$at,\"marks\":[${marks.joinToString(",")}],\"lang\":\"${if (es) "es" else "en"}\",\"from_file\":${q(from)}}")
        if (lines.isEmpty()) return
        val step = seconds * 1000L / lines.size
        val segs = lines.mapIndexed { i, t -> "{\"start_ms\":${i * step + 400},\"end_ms\":${(i + 1) * step},\"text\":${q(t)}}" }
        d.resolve("text.json").writeText("{\"lang\":\"${if (es) "es" else "en"}\",\"model\":\"base\",\"done_ms\":${seconds * 1000L},\"segments\":[${segs.joinToString(",")}],\"edited\":false}")
    }

    private val classLines get() = if (es) listOf(
        "Bueno, hoy empezamos con la célula, que es la unidad básica de todos los seres vivos.",
        "Primero vamos a ver la membrana: separa el interior de la célula de lo que la rodea.",
        "Dentro está el citoplasma, y ahí flotan los orgánulos, cada uno con su trabajo.",
        "Las mitocondrias producen la energía. Esto entra en el parcial, así que anótenlo.",
        "El núcleo guarda el ADN, que tiene las instrucciones para todo lo que hace la célula.",
        "En las células vegetales hay además una pared celular y cloroplastos.",
        "Los cloroplastos hacen la fotosíntesis: usan la luz para fabricar azúcar.",
        "Para el jueves lean el capítulo cuatro y traigan las preguntas del final.",
    ) else listOf(
        "Okay, today we start with the cell, the basic unit of every living thing.",
        "First, the membrane: it separates the inside of the cell from everything around it.",
        "Inside is the cytoplasm, where the organelles float, each one with its own job.",
        "Mitochondria make the energy. This will be on the midterm, so write it down.",
        "The nucleus keeps the DNA, the instructions for everything the cell does.",
        "Plant cells also have a cell wall and chloroplasts.",
        "Chloroplasts do photosynthesis: they use light to make sugar.",
        "For Thursday, read chapter four and bring the questions at the end.",
    )

    private fun library(root: File) {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        seed(root, "20261128-100000-aaaa", if (es) "Biología: la célula" else "Biology: the cell", now - 2 * 3_600_000, 372, classLines, marks = listOf(140_000, 290_000))
        seed(root, "20261127-160000-bbbb", if (es) "Reunión de equipo" else "Team meeting", now - day, 845, if (es) listOf(
            "Arrancamos con lo de la semana: el pedido de Rosario salió el martes.",
            "Falta confirmar la fecha de entrega con el cliente, eso lo veo yo mañana.",
            "Sofía, ¿podés mandar el presupuesto actualizado antes del viernes?") else listOf(
            "Let's start with this week: the Denver order went out on Tuesday.",
            "We still need the delivery date from the client, I'll check that tomorrow.",
            "Sofia, can you send the updated quote before Friday?"))
        seed(root, "20261126-090000-cccc", if (es) "Nota de voz de Ana" else "Voice note from Ana", now - 2 * day, 42, if (es) listOf(
            "Hola, te aviso que llego tipo ocho y media, guardame un lugar. ¡Gracias!") else listOf(
            "Hi, just letting you know I'll be there around eight thirty, save me a seat. Thanks!"), from = "PTT-20261126-WA0007.opus")
        seed(root, "20261124-180000-dddd", if (es) "Entrevista con el Dr. Paz" else "Interview with Dr. Hale", now - 4 * day, 207, emptyList())
    }

    @Test
    fun phone() = flow(if (store) 1080 else 412, if (store) 1920 else 860, fit = false)

    /** APP-RULE 196: the same screens on a small phone (360 dp), every fixed button wholly on screen (PhoneFit.kt). */
    @Test
    fun everyButtonFitsASmallPhone() { if (!store) flow(360, 760, fit = true) }

    private fun flow(w: Int, h: Int, fit: Boolean) = runDesktopComposeUiTest(width = w, height = h) {
        val problems = mutableListOf<String>()
        com.jurisgames.graba.ui.AppInfo.version = "1.0.0"
        val host = FakeHost()
        library(File(host.appFiles, "graba"))
        val jobs = Jobs(host, Recordings.open(File(host.appFiles, "graba").path))
        setContent {
            val body = @androidx.compose.runtime.Composable { AppTheme(DarkMode.Light) { GrabaApp(host, jobs, BackHook(), {}) } }
            if (store) androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2.625f)) { body() }
            else body()
        }
        fun shot(name: String) {
            // APP-RULE 225: a store picture is fit-checked too, so a broken label never goes public
            if (fit || store) problems += buttonsFit(w, name, 0)
            if (fit) return
            val o = out ?: return
            waitForIdle()
            val base = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
            val img = BufferedImage(base.getWidth(null), base.getHeight(null), BufferedImage.TYPE_INT_RGB)
            img.createGraphics().apply { drawImage(base, 0, 0, null); dispose() }
            ImageIO.write(img, "png", File(o, (if (store) "store-" else "phone-") + "$name.png"))
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag("rec-20261128-100000-aaaa")).fetchSemanticsNodes().isNotEmpty() }
        shot("1-home")
        // the class, with the words and the marks
        onNodeWithTag("rec-20261128-100000-aaaa").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag("seg-3")).fetchSemanticsNodes().isNotEmpty() }
        shot("2-words")
        onNodeWithTag("back").performClick()
        // one without words: what getting them needs, said first
        onNodeWithTag("list").performScrollToNode(hasTestTag("rec-20261124-180000-dddd"))
        onNodeWithTag("rec-20261124-180000-dddd").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag("getWords")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(800) // the loudness picture is read off the screen's thread
        waitForIdle()
        shot("3-get-words")
        onNodeWithTag("back").performClick()
        // search across everything
        onNodeWithTag("search").performClick()
        onNodeWithTag("searchField").performTextInput(if (es) "parcial" else "midterm")
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("hit")).fetchSemanticsNodes().isNotEmpty() }
        shot("4-search")
        onNodeWithTag("back").performClick()
        // recording, with a mark
        onNodeWithTag("record").performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.recMs >= 3_000 }
        onNodeWithTag("mark").performClick()
        waitUntil(timeoutMillis = 10_000) { jobs.recMs >= 4_000 }
        shot("5-recording")
        jobs.stopRecording()
        waitForIdle()
        // settings: the two speech models
        onNodeWithTag("more").performClick()
        onNodeWithTag("settings").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag("model-base")).fetchSemanticsNodes().isNotEmpty() }
        shot("6-settings")
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
