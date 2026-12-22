package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.templates.RattlePlace
import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.impl.TemplateImpl
import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.codeInsight.template.impl.TemplateSettings
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The live templates of Rattle and AnTT: where each may be written and what it writes. */
class RattleLiveTemplatesTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        TemplateManagerImpl.setTemplateTesting(testRootDisposable)
    }

    private fun templates(group: String): List<TemplateImpl> =
        TemplateSettings.getInstance().templates.filter { it.groupName == group }

    /** The keys of this plugin's templates that may be written at the caret. */
    private fun offered(name: String, text: String): Set<String> {
        myFixture.configureByText(name, text)
        val context = TemplateActionContext.expanding(myFixture.file, myFixture.editor)
        return TemplateManagerImpl.listApplicableTemplates(context)
            .filter { it.groupName == "Rattle" || it.groupName == "AnTT" }
            .map { it.key }
            .toSet()
    }

    private fun expand(name: String, before: String, vararg typed: String): String {
        myFixture.configureByText(name, before)
        myFixture.type("\t")
        for (text in typed) {
            myFixture.type(text)
            myFixture.type("\t")
        }
        return myFixture.editor.document.text
    }

    // What there is

    fun `test the templates are there`() {
        val rattle = templates("Rattle").map { it.key }.toSet()
        assertTrue(rattle.toString(), rattle.containsAll(listOf("f", "pf", "tf", "rf", "st", "en", "im", "tr", "gu", "ifl", "fori", "mat", "pr")))
        val antt = templates("AnTT").map { it.key }.toSet()
        assertTrue(antt.toString(), antt.containsAll(listOf("imports", "spec", "lemma", "invariants", "given", "proofs", "goal", "cases", "step")))
    }

    fun `test each template says what it is`() {
        for (template in templates("Rattle") + templates("AnTT")) {
            assertTrue(template.key, template.description?.isNotBlank() == true)
            assertTrue(template.key, template.string.isNotBlank())
        }
    }

    fun `test the keys do not repeat`() {
        for (group in listOf("Rattle", "AnTT")) {
            val keys = templates(group).map { it.key }
            assertEquals(keys.toString(), keys.size, keys.toSet().size)
        }
    }

    /** A template's text with something that parses in place of each variable. */
    private fun filled(template: TemplateImpl, values: Map<String, String>): String {
        var text = template.string.replace("\$END\$", "")
        for (index in 0 until template.variableCount) {
            val name = template.getVariableNameAt(index)
            val default = template.getDefaultValueStringAt(index).trim('"')
            text = text.replace("\$$name\$", values[name] ?: default.ifEmpty { "x" })
        }
        return text
    }

    fun `test Rattle's templates are Rattle`() {
        val values = mapOf("PARAMS" to "", "RESULT" to "u8", "ENSURES" to "⊤", "REQUIRES" to "⊤", "NAMES" to "length", "PATTERN" to "y")
        for (template in templates("Rattle")) {
            var text = filled(template, values)
            val statement = template.key in setOf("ifl", "whl", "lel", "fori", "fore", "whi", "mat", "pr", "pl")
            if (template.key == "mat") text = text.replace("=> ,", "=> 1,")
            if (statement) text = "fn f() {\n$text\n}"
            if (template.key == "dd") text += "\nstruct S;"
            val file = PsiFileFactory.getInstance(project).createFileFromText("${template.key}.rt", myFixture.configureByText("a.rt", "").fileType, text)
            val errors = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java)
            assertTrue("${template.key}: ${errors.map { it.errorDescription }}\n$text", errors.isEmpty())
        }
    }

    fun `test AnTT's templates are AnTT`() {
        val values = mapOf("TYPE" to "ℕ", "FACT" to "ℕ", "ARGS" to "a", "CRATE" to "sift", "LEFT" to "a", "RIGHT" to "b", "FACTS" to "a", "JOIN" to "if-x-y")
        for (template in templates("AnTT")) {
            var text = filled(template, values)
            if (text.trimEnd().endsWith("=") || text.trimEnd().endsWith("in") || text.contains("↦  |")) {
                text = text.trimEnd().replace("↦  |", "↦ tt |") + (if (text.contains("↦  |")) "" else " tt")
            }
            if (template.key == "measure") text = "f = record {\n  $text\n}"
            if (template.key in setOf("cases", "step", "branch")) text = "f =\n" + text.lines().joinToString("\n") { "    $it" }
            if (template.key == "given") text = text.replace("λ now. ;", "λ now. tt;")
            if (template.key == "measure") text = text.replace("λ now. ;", "λ now. tt;")
            val file = PsiFileFactory.getInstance(project).createFileFromText("${template.key}.antt", myFixture.configureByText("a.antt", "").fileType, text)
            val errors = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java)
            assertTrue("${template.key}: ${errors.map { it.errorDescription }}\n$text", errors.isEmpty())
        }
    }

    // Where

    fun `test among items the item templates are offered`() {
        val keys = offered("lib.rt", "fn before() {}\n\n<caret>\n")
        assertTrue(keys.toString(), keys.containsAll(listOf("f", "pf", "tf", "st", "en", "im", "gu")))
        assertFalse(keys.toString(), "ifl" in keys || "mat" in keys || "imports" in keys)
    }

    fun `test in an empty file the item templates are offered`() {
        assertTrue("f" in offered("lib.rt", "<caret>"))
    }

    fun `test at a file's end the item templates are offered`() {
        assertTrue("f" in offered("lib.rt", "fn before() {}\n<caret>"))
    }

    fun `test in an impl the item templates are offered`() {
        val keys = offered("lib.rt", "impl A {\n    <caret>\n}")
        assertTrue(keys.toString(), "f" in keys && "ifl" !in keys)
    }

    fun `test in a module the item templates are offered`() {
        assertTrue("st" in offered("lib.rt", "mod a {\n    <caret>\n}"))
    }

    fun `test in a body the statement templates are offered`() {
        val keys = offered("lib.rt", "fn f() {\n    <caret>\n}")
        assertTrue(keys.toString(), keys.containsAll(listOf("ifl", "whl", "fori", "fore", "mat", "pr")))
        assertFalse(keys.toString(), "f" in keys || "st" in keys)
    }

    fun `test in a nested body the statement templates are offered`() {
        assertTrue("fori" in offered("lib.rt", "fn f() {\n    loop {\n        a();\n        <caret>\n    }\n}"))
    }

    fun `test in a comment nothing is offered`() {
        assertEquals(emptySet<String>(), offered("lib.rt", "// a <caret>\nfn f() {}"))
        assertEquals(emptySet<String>(), offered("lib.rt", "fn f() {\n    // a<caret>\n}"))
        assertEquals(emptySet<String>(), offered("lib.rt", "/* a <caret> */\nfn f() {}"))
    }

    fun `test in a text nothing is offered`() {
        assertEquals(emptySet<String>(), offered("lib.rt", "fn f() {\n    let a = \"b <caret>\";\n}"))
    }

    fun `test in a clause nothing is offered`() {
        assertEquals(emptySet<String>(), offered("lib.rt", "fn f()\n    ensures { a <caret> }\n{\n}"))
    }

    fun `test in a macro's tokens nothing is offered`() {
        assertEquals(emptySet<String>(), offered("lib.rt", "fn f() {\n    ring! { a <caret> }\n}"))
    }

    fun `test in arguments neither kind is offered`() {
        val keys = offered("lib.rt", "fn f() {\n    call(<caret>);\n}")
        assertFalse(keys.toString(), "f" in keys || "ifl" in keys)
    }

    fun `test in a struct's fields neither kind is offered`() {
        val keys = offered("lib.rt", "struct S {\n    <caret>\n}")
        assertFalse(keys.toString(), "f" in keys || "ifl" in keys)
    }

    fun `test the places`() {
        fun place(text: String): RattlePlace {
            myFixture.configureByText("lib.rt", text)
            return RattlePlace.at(myFixture.file, myFixture.caretOffset)
        }
        assertEquals(RattlePlace.ITEM, place("<caret>"))
        assertEquals(RattlePlace.ITEM, place("<caret>fn f() {}"))
        assertEquals(RattlePlace.ITEM, place("fn f() {}\n<caret>\nfn g() {}"))
        assertEquals(RattlePlace.STATEMENT, place("fn f() {<caret>}"))
        assertEquals(RattlePlace.STATEMENT, place("fn f() {\n    <caret>a();\n}"))
        assertEquals(RattlePlace.STATEMENT, place("fn f() {\n    a();<caret>\n}"))
        assertEquals(RattlePlace.OTHER, place("fn f(<caret>) {}"))
        assertEquals(RattlePlace.OTHER, place("fn f() {\n    let a = <caret>;\n}"))
        assertEquals(RattlePlace.NONE, place("fn f() {\n    let a = \"<caret>\";\n}"))
        assertEquals(RattlePlace.NONE, place("// a<caret>"))
        myFixture.configureByText("A.antt", "a<caret>")
        assertEquals(RattlePlace.NONE, RattlePlace.at(myFixture.file, myFixture.caretOffset))
    }

    fun `test in AnTT its templates are offered`() {
        val keys = offered("Lib.antt", "<caret>\n")
        assertTrue(keys.toString(), keys.containsAll(listOf("imports", "spec", "lemma", "given", "goal", "cases", "step")))
        assertFalse(keys.toString(), "f" in keys || "ifl" in keys)
    }

    fun `test in AnTT's comment nothing is offered`() {
        assertEquals(emptySet<String>(), offered("Lib.antt", "-- a <caret>\n"))
        assertEquals(emptySet<String>(), offered("Lib.antt", "{- a <caret> -}\n"))
    }

    fun `test in AnTT's text nothing is offered`() {
        assertEquals(emptySet<String>(), offered("Lib.antt", "a = \"b <caret>\"\n"))
    }

    fun `test in Rattle AnTT's templates are not offered`() {
        assertFalse("imports" in offered("lib.rt", "fn f() {\n    <caret>\n}"))
    }

    // What is written

    fun `test a function`() {
        assertEquals("fn small(limit: u32) {\n    \n}", expand("lib.rt", "f<caret>", "small", "limit: u32"))
    }

    fun `test a function in an impl is indented`() {
        assertEquals(
            "impl A {\n    fn get(&self) {\n        \n    }\n}",
            expand("lib.rt", "impl A {\n    f<caret>\n}", "get", "&self"),
        )
    }

    fun `test a total function with its clause`() {
        assertEquals(
            "#[total]\npub fn small(limit: u32) -> u32\n    ensures { result ≡ limit }\n{\n    \n}",
            expand("lib.rt", "tf<caret>", "small", "limit: u32", "u32", "result ≡ limit"),
        )
    }

    fun `test a loop over indices`() {
        assertEquals(
            "fn f() {\n    for i in 0..n {\n        \n    }\n}",
            expand("lib.rt", "fn f() {\n    fori<caret>\n}", "i", "n"),
        )
    }

    fun `test a while loop names its variable three times`() {
        assertEquals(
            "fn f() {\n    let mut k = 0;\n    while k < n {\n        \n        k += 1;\n    }\n}",
            expand("lib.rt", "fn f() {\n    whi<caret>\n}", "k", "n"),
        )
    }

    fun `test a prove`() {
        myFixture.configureByText("lib.rt", "fn f() {\n    pr<caret>\n}")
        myFixture.type("\t")
        myFixture.checkResult("fn f() {\n    prove! { <caret> };\n}")
    }

    fun `test a ghost use`() {
        assertEquals("ghost { from native.List use length };", expand("lib.rt", "gu<caret>", "native.List", "length"))
    }

    fun `test a template key in a comment stays`() {
        // Tab there is only a tab.
        assertEquals("// f", expand("lib.rt", "// f<caret>").trimEnd())
    }

    fun `test the invariants of a function`() {
        assertEquals(
            "abbrev pub find {𝓁} : find-given {𝓁, _}\nfind = record {\n  loop-i = λ now. ;\n}",
            expand("Invariants.antt", "given<caret>", "find", "i"),
        )
    }

    fun `test an answer to a goal`() {
        assertEquals(
            "pub find-returns {𝓁} : find-returns-goal {𝓁}\nfind-returns known = ",
            expand("Lib.antt", "goal<caret>", "find-returns"),
        )
    }

    fun `test the imports`() {
        val text = expand("Lib.antt", "imports<caret>")
        assertTrue(text, text.startsWith("from Prim.Native.Nat use suc, zero\nfrom RattleGenerated.Prelude use\n    Bool, Err"))
        assertTrue(text, text.trimEnd().endsWith("from std.Path use ap, subst, sym, ◌∙◌"))
    }

    fun `test a split on numbers`() {
        assertEquals(
            "f =\n    let cases : (i < k) ⊎ (k ≤ i) = omega in\n    elim cases [ inl lt ↦  | inr ge ↦ _ ]",
            expand("Lib.antt", "f =\n    cases<caret>", "i < k", "k ≤ i", "lt", "ge"),
        )
    }
}
