package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.lang.RattleMessages
import ai.dev.tools.rattle.lang.RattleSharedBundle
import junit.framework.TestCase
import java.io.File
import java.text.MessageFormat
import java.util.Properties

/**
 * The messages of the plugin are in its two bundles, to be translated without a change of the code. What the
 * code and the XML name has to be there, what is there has to be named, and each value has to be written in the
 * way of whoever reads it.
 */
class RattleBundleTest : TestCase() {
    private class Bundle(val module: String, val name: String) {
        val values = Properties().apply { File("$module/src/main/resources/messages/$name.properties").reader().use(::load) }
        val sources = File("$module/src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        val xml = File("$module/src/main/resources").walkTopDown().filter { it.isFile && it.extension == "xml" }.joinToString("\n") { it.readText() }

        /** The keys that the code asks for: the words in quotes of a call of the bundle, a choice between two keys too. */
        val asked: Set<String> = sources.flatMapTo(HashSet()) { file ->
            CALL.findAll(file.readText()).flatMap { call -> KEY.findAll(call.groupValues[1]).map { it.groupValues[1] } }
        }

        /** The keys that the platform reads for the XML: by an attribute, or by the id of an action. */
        val declared: Set<String> = HashSet<String>().apply {
            Regex("(?:key|nameKey|descriptionKey)=\"([^\"]+)\"").findAll(xml).forEach { add(it.groupValues[1]) }
            Regex("<action id=\"([^\"]+)\"").findAll(xml).forEach { add("action.${it.groupValues[1]}.text"); add("action.${it.groupValues[1]}.description") }
        }

        private val CALL get() = Regex("\\b$name\\.message\\(((?:[^()]|\\([^()]*\\))*)")
    }

    private val bundles by lazy { listOf(Bundle("backend", "RattleBundle"), Bundle("shared", "RattleSharedBundle")) }

    private val hasSources = File("backend/src/main").isDirectory

    fun `test every key that is asked for is in its bundle, and every key of a bundle is asked for`() {
        if (!hasSources) return println("No sources: skipped")
        for (bundle in bundles) {
            val keys = bundle.values.stringPropertyNames()
            assertTrue("${bundle.name} is asked for nothing", bundle.asked.size > 50)
            assertEquals("${bundle.name}: asked for, and not there", emptyList<String>(), (bundle.asked + bundle.declared - keys).sorted())
            assertEquals("${bundle.name}: there, and never asked for", emptyList<String>(), (keys - bundle.asked - bundle.declared).sorted())
        }
    }

    fun `test each value is written for its reader`() {
        if (!hasSources) return println("No sources: skipped")
        for (bundle in bundles) {
            for (key in bundle.values.stringPropertyNames()) {
                val value = bundle.values.getProperty(key)
                if (key in bundle.declared) {
                    // The platform takes '&' before a letter for a mnemonic, and with no argument reads the rest as it is.
                    assertFalse("$key: $value", '&' in value || '{' in value)
                    assertFalse("$key is read by the platform and by the code", key in bundle.asked)
                    continue
                }
                val format = try {
                    MessageFormat(value)
                } catch (e: IllegalArgumentException) {
                    throw AssertionError("$key is no pattern: $value", e)
                }
                // An apostrophe alone would swallow what follows it, the argument too.
                val shown = format.format(Array<Any>(format.formatsByArgumentIndex.size) { "<$it>" })
                assertEquals("$key: $value", value.count { it == '\'' } % 2, 0)
                for (index in format.formatsByArgumentIndex.indices) assertTrue("$key loses {$index}: $shown", "<$index>" in shown)
            }
        }
    }

    fun `test a message is written with its arguments as they are`() {
        assertEquals("'x' is never called", RattleBundle.message("inline.function.is.never.called", "x"))
        assertEquals("Expected '{'", RattleSharedBundle.message("parser.expected.brace"))
        // A number is no amount of money, and a reference is no mnemonic.
        assertEquals("a 12345 &mut b", RattleMessages.format("a {0} &mut {1}", arrayOf<Any?>(12345, "b")))
        assertEquals("it's {here}", RattleMessages.format("it''s '{'here'}'", emptyArray()))
        assertEquals("null", RattleMessages.format("{0}", arrayOf<Any?>(null)))
    }

    private companion object {
        val KEY = Regex("\"([a-z][a-zA-Z0-9]*(?:\\.[a-zA-Z0-9]+)+)\"")
    }
}
