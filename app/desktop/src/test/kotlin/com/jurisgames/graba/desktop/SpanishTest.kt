package com.jurisgames.graba.desktop

import com.jurisgames.graba.ui.DarkMode
import com.jurisgames.graba.ui.ES
import com.jurisgames.graba.ui.Feedback
import com.jurisgames.graba.ui.LANG_NAMES
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** APP-RULE 180: every English text a screen can show has a Spanish entry. */
class SpanishTest {
    private val src = (File("../shared/src").walk() + File("../android/src").walk() + File("src/main").walk())
        .filter { it.extension == "kt" && it.name != "gr_ffi.kt" }.map { it.readText() }.joinToString("\n")

    @Test
    fun every_text_has_spanish() {
        val lit = """"((?:[^"\\]|\\.)*)""""
        val used = mutableSetOf<String>()
        Regex("""\btr\($lit""").findAll(src).forEach { used += it.groupValues[1] }
        // plural(n, "one", "many"): both
        Regex("""\bplural\([^,]+,\s*$lit,\s*$lit""").findAll(src).forEach { used += it.groupValues[1]; used += it.groupValues[2] }
        // labels that reach tr() through a list
        used += LANG_NAMES.map { it.second }
        used += Feedback.kinds.map { it.second }
        used += DarkMode.entries.map { it.label }
        Regex("""Triple\("\w+", $lit, $lit\)""").findAll(src).forEach { used += it.groupValues[1]; used += it.groupValues[2] }
        val missing = used.filter { it !in ES }
        assertTrue(missing.isEmpty(), "no Spanish for: $missing")
    }
}
