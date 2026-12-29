package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Reads the sources: what a screen reader needs and is easily forgotten in a new screen. */
class A11yGuardsTest {
    private val files = File("src/main/java").walk().filter { it.extension == "kt" }.toList()

    /** The argument list that starts at the first "(" from [from] on. */
    private fun call(s: String, from: Int): String {
        var depth = 0; val a = s.indexOf('(', from)
        for (i in a until s.length) { if (s[i] == '(') depth++ else if (s[i] == ')' && --depth == 0) return s.substring(a, i + 1) }
        return s.substring(a)
    }

    private fun calls(name: String): List<Pair<String, String>> = files.flatMap { f ->
        val s = f.readText()
        Regex("(?<![A-Za-z.])$name\\(").findAll(s).map { "${f.name}:${s.take(it.range.first).count { c -> c == '\n' } + 1}" to call(s, it.range.first) }.toList()
    }

    @Test fun `every title bar is a heading`() {
        val bars = calls("TopAppBar")
        assertTrue(bars.size > 10)
        assertEquals(emptyList<String>(), bars.filter { "asHeading()" !in it.second }.map { it.first })
    }

    @Test fun `icon buttons have a name`() {
        val icons = files.flatMap { f ->
            val s = f.readText()
            Regex("(?<![A-Za-z.])IconButton\\(").findAll(s).mapNotNull { m ->
                val end = m.range.first + "IconButton".length + call(s, m.range.first).length
                val body = s.substring(end, minOf(s.length, end + 400)).trimStart()
                val icon = Regex("^\\{\\s*Icon\\(").find(body) ?: return@mapNotNull null
                (f.name + ":" + (s.take(m.range.first).count { it == '\n' } + 1)) to (call(s, m.range.first) + call(body, icon.range.last))
            }.toList()
        }
        assertTrue(icons.size > 10)
        assertEquals(emptyList<String>(), icons.filter { Regex(",\\s*(contentDescription\\s*=\\s*)?null\\b").containsMatchIn(it.second) && "contentDescription = " !in it.second.replace(Regex("contentDescription\\s*=\\s*null"), "") }.map { it.first })
    }
}
