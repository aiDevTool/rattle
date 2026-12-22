package ai.dev.tools.rattle.tools

import com.intellij.openapi.editor.impl.DocumentImpl
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * AnTT's answers as data. The first tests read answers that were saved from `antt`; the last ones run the
 * tool itself, where a checkout of Rattle has built it (`cargo build --release -p antt` in its `antt/`).
 */
class AnttToolsTest : BasePlatformTestCase() {
    private val source = """
        mod Other
        mod Base
        from scratch.Base use Nat, zero
        from scratch.Other use one, two

        x : Nat
        x = one zero

        y : Nat
        y = {! one !}

        z : Nat
        z = missing

    """.trimIndent()

    private fun resource(name: String): String =
        javaClass.getResourceAsStream("/antt/report/$name")!!.use { String(it.readBytes(), Charsets.UTF_8) }

    private fun check(findings: List<AnttReport.Finding>) {
        assertEquals(listOf(AnttReport.Kind.GOAL, AnttReport.Kind.ERROR), findings.map { it.kind })
        val (goal, error) = findings
        assertEquals("? : Nat", goal.message)
        assertEquals(
            "⊢ Nat\nthe term in the hole does not fit: expected type `Nat`, but this has type `Nat → Nat` — " +
                "this is a function: an argument may be missing, or parentheses around a call, as in `f (g x)`",
            goal.detail,
        )
        assertEquals("Scope", error.label)
        assertEquals("`missing` is not in scope", error.message)
        val document = DocumentImpl(source)
        assertEquals("{! one !}", document.getText(AnttReport.range(document, goal)!!))
        assertEquals("missing", document.getText(AnttReport.range(document, error)!!))
    }

    fun testSavedReport() = check(AnttReport.parse(resource("holes.json"), "Lib.antt"))

    fun testGoalWithItsContext() {
        val json = """
            {"declarations": [{"errors": [], "notes": [], "goals": [{"computed": {"glued": "suc n ≡ m"},
              "context": [{"in_scope": false, "kind": "term", "name": "A", "note": "not in scope", "type": {"glued": "Type 0"}, "value": null},
                          {"in_scope": true, "kind": "term", "name": "x", "note": null, "type": {"glued": "A"}, "value": {"glued": "y"}}],
              "goal": {"glued": "A"}, "name": "later", "probe": null,
              "span": {"bytes": [227, 233], "end": [16, 14], "file": "/somewhere/Lib.antt", "start": [16, 8]}}]}],
             "stopped": {"kind": "Parse", "message": "the `(` at 2:5 is never closed (reached end of file)",
              "span": {"bytes": [14, 14], "end": [3, 1], "file": "Lib.antt", "start": [3, 1]}}}
        """.trimIndent()
        val (stopped, goal) = AnttReport.parse(json, "Lib.antt")
        assertEquals(AnttReport.Finding(AnttReport.Kind.ERROR, "Parse", "the `(` at 2:5 is never closed (reached end of file)", "the `(` at 2:5 is never closed (reached end of file)", 3, 1, 3, 1), stopped)
        assertEquals("?later : A", goal.message)
        assertEquals("A : Type 0  (not in scope)\nx ≔ y : A\n⊢ A\n  (computed: suc n ≡ m)", goal.detail)
        // An error at the end of the text underlines what is before it.
        val document = DocumentImpl("x : Nat\nx = (\n")
        assertEquals("\n", document.getText(AnttReport.range(document, stopped)!!))
        // What another module's file holds is not this file's to show.
        assertEmpty(AnttReport.parse(json, "Other.antt"))
        assertEmpty(AnttReport.parse("antt: no such file", "Lib.antt"))
    }

    fun testInfoAsText() {
        val hole = """{"hover": {"context": "A : Type 0  (not in scope)\nx : A", "declared": "⊢ A", "doc": null, "instantiated": null},
            "refused": null, "token": {"kind": "hole", "span": [227, 233], "text": "?later"}, "version": 3}"""
        assertEquals("hole `?later`\nA : Type 0  (not in scope)\nx : A\n⊢ A", AnttInfo.parse(hole))
        val name = """{"hover": {"context": null, "declared": "plus : Nat → Nat → Nat", "doc": "Adds.\n", "instantiated": "Nat → Nat → Nat"},
            "refused": null, "token": {"kind": "definition", "text": "plus"}}"""
        assertEquals("definition `plus`\nplus : Nat → Nat → Nat\nhere: Nat → Nat → Nat\nAdds.", AnttInfo.parse(name))
        assertNull(AnttInfo.parse("""{"hover": null, "token": null, "refused": null}"""))
        assertNull(AnttInfo.parse("not json"))
    }

    fun testPlaceCountsCharacters() {
        val document = DocumentImpl("a\n𝓁 ≡ x\n")
        assertEquals("2:3", AnttInfo.place(document, 5, 0))
        assertEquals("2:1-2:4", AnttInfo.place(document, 2, 6))
    }

    private fun antt(): File? = System.getProperty("rattle.corpus")?.let { File(it, "antt/target/release/antt") }?.takeIf { it.canExecute() }

    private fun library(): File {
        val folder = FileUtil.createTempDirectory("antt-library", null, true)
        File(folder, "antt-project.json").writeText("{\"name\": \"scratch\", \"src\": \".\"}\n")
        File(folder, "Lib.antt").writeText(source)
        File(folder, "Base.antt").writeText("pub data Nat : Type 0 where\n  zero : Nat\n")
        File(folder, "Other.antt").writeText("from scratch.Base use Nat\npub one : Nat → Nat\none n = n\npub two : Nat → Nat\ntwo n = n\n")
        return folder
    }

    fun testTheToolsOwnReport() {
        val antt = antt() ?: return
        val folder = library()
        val result = AnttTool.run(antt, folder, listOf("report", "--allow-holes", "Lib.antt"), 120)!!
        assertFalse(result.timedOut)
        check(AnttReport.parse(result.stdout, "Lib.antt"))
        // A file with nothing wrong has nothing to show.
        assertEmpty(AnttReport.parse(AnttTool.run(antt, folder, listOf("report", "--allow-holes", "Other.antt"), 120)!!.stdout, "Other.antt"))
    }

    fun testTheToolsOwnInfo() {
        val antt = antt() ?: return
        val result = AnttTool.run(antt, library(), listOf("info", "--json", "Lib.antt:7:5"), 120)!!
        assertEquals("definition `one`\n(scratch.Other) one : Nat → Nat\nhere: Nat → Nat", AnttInfo.parse(result.stdout))
    }

    fun testTheToolsOwnFormatter() {
        val antt = antt() ?: return
        val words = listOf(antt.path, "fmt", "--stdout")
        val formatted = RattleExternalFormattingService.format(words, "Other.antt", "pub one   :   Nat → Nat\none n   =   n\n")
        assertEquals("pub one : Nat → Nat\none n = n\n", (formatted as RattleExternalFormattingService.Formatted.Text).text)
        val refused = RattleExternalFormattingService.format(words, "Bad.antt", "x : Nat\nx = (\n") as RattleExternalFormattingService.Formatted.Refused
        assertEquals("Bad.antt:3:1: Parse: the `(` at 2:5 is never closed (reached end of file)", refused.words)
        val missing = RattleExternalFormattingService.format(listOf("/nowhere/antt", "fmt", "--stdout"), "A.antt", "x : Nat\n")
        assertTrue(missing is RattleExternalFormattingService.Formatted.Refused)
    }
}
