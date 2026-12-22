package ai.dev.tools.rattle.ide

import com.intellij.psi.search.PsiTodoSearchHelper
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What the platform does for any language once it knows the language's comments and names. */
class RattlePlatformServicesTest : BasePlatformTestCase() {
    fun `test a TODO in a comment of Rattle is found`() {
        val file = myFixture.configureByText("lib.rt", "// TODO: count the rest\nfn f() {}\n/* FIXME later */\n")
        val items = PsiTodoSearchHelper.getInstance(project).findTodoItems(file)
        val found = items.map { file.text.substring(it.textRange.startOffset, it.textRange.endOffset).trim() }.sorted()
        assertEquals(2, found.size)
        assertTrue(found.toString(), found[0].startsWith("FIXME later") && found[1] == "TODO: count the rest")
    }

    fun `test a TODO in a comment of AnTT is found`() {
        val file = myFixture.configureByText("Lib.antt", "-- TODO: prove it\ndef one : Nat := 1\n")
        val items = PsiTodoSearchHelper.getInstance(project).findTodoItems(file)
        assertEquals(1, items.size)
    }

    fun `test a misspelled word in a comment and in a name`() {
        val inspection = com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION.extensionList
            .firstOrNull { it.shortName == "SpellCheckingInspection" }?.instantiateTool() as? com.intellij.codeInspection.LocalInspectionTool
            ?: return println("no spellchecker in this IDE")
        myFixture.enableInspections(inspection)
        myFixture.configureByText("lib.rt", "// A coment about the function.\nfn functoin() {}\nfn f() { let text = \"a mesage\"; }\n")
        val typos = myFixture.doHighlighting().filter { it.severity.name == "TYPO" }.map { it.text }
        assertEquals(listOf("coment", "functoin", "mesage"), typos)
        myFixture.configureByText("Lib.antt", "-- A coment.\ndef one : Nat := 1\n")
        assertEquals(listOf("coment"), myFixture.doHighlighting().filter { it.severity.name == "TYPO" }.map { it.text })
    }
}
