package ai.dev.tools.rattle.antt

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What is offered at the caret of an AnTT file. */
class AnttCompletionTest : BasePlatformTestCase() {
    private var autocomplete = true

    override fun setUp() {
        super.setUp()
        // A lone variant is shown too, and not written at once.
        autocomplete = CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION
        CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = false
    }

    override fun tearDown() {
        try {
            CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = autocomplete
        } finally {
            super.tearDown()
        }
    }

    private val lemmas = """
        pub mod Auto
        pub swap : ℕ → ℕ
        pub zero-add : ℕ
        pub ◌+◌ : ℕ → ℕ → ℕ
        pub data Proof : Type 0 where
          done : Proof
          later : ℕ → Proof
        pub record Pair : Type 0 where
          left right : ℕ
    """.trimIndent()

    /** The variants at the caret of the root module of a library `geo`, which has the modules `Lemmas` and `Lemmas.Auto`. */
    private fun variants(root: String): List<String> {
        myFixture.addFileToProject("lib/antt-project.json", "{\"name\": \"geo\", \"mounts\": {\"std\": \"../std\"}}")
        myFixture.addFileToProject("std/antt-project.json", "{\"name\": \"std\"}")
        myFixture.addFileToProject("std/src/Lib.antt", "pub mod List")
        myFixture.addFileToProject("std/src/List.antt", "pub map : ℕ")
        myFixture.addFileToProject("lib/src/Lemmas.antt", lemmas)
        myFixture.addFileToProject("lib/src/Lemmas/Auto.antt", "pub auto : ℕ")
        val file = myFixture.addFileToProject("lib/src/Lib.antt", root.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return myFixture.completeBasic().orEmpty().map { it.lookupString }
    }

    private fun has(root: String, vararg names: String) {
        val found = variants(root)
        for (name in names) assertTrue("'$name' is missing among $found", name in found)
    }

    private fun hasNot(root: String, vararg names: String) {
        val found = variants(root)
        for (name in names) assertFalse("'$name' should not be among $found", name in found)
    }

    // Paths

    fun `test the first name of a path`() = has(
        """
        pub mod Lemmas
        from <caret> use swap
        """,
        "Lemmas", "geo", "std", "Prim", "package",
    )

    fun `test the first name of a path is no definition`() = hasNot(
        """
        pub mod Lemmas
        area : ℕ
        from <caret> use swap
        """,
        "area",
    )

    fun `test a module of a library`() = has(
        """
        pub mod Lemmas
        from geo.<caret> use swap
        """,
        "Lemmas",
    )

    fun `test a module of a mounted library`() = has("from std.<caret> use map", "List")

    fun `test a module of a module`() = has(
        """
        pub mod Lemmas
        from Lemmas.<caret> use auto
        """,
        "Auto",
    )

    fun `test a module by the letters that begin it`() {
        val found = variants("pub mod Lemmas\npub mod Lists\nuse Lem<caret>")
        assertEquals(listOf("Lemmas"), found)
    }

    fun `test a path of use`() = has("pub mod Lemmas\nuse <caret>", "Lemmas", "geo")

    // Lists of names

    fun `test the names of a module`() = has(
        """
        pub mod Lemmas
        from Lemmas use <caret>
        """,
        "swap", "zero-add", "◌+◌", "Proof", "Pair", "done",
    )

    fun `test a record's fields are not names of its module`() = hasNot("pub mod Lemmas\nfrom Lemmas use <caret>", "left", "right")

    fun `test a name already in the list is not offered again`() {
        val found = variants("pub mod Lemmas\nfrom Lemmas use swap, <caret>")
        assertFalse(found.toString(), "swap" in found)
        assertTrue(found.toString(), "zero-add" in found)
    }

    fun `test a mod line is not brought by a list`() = hasNot("pub mod Lemmas\nfrom Lemmas use <caret>", "Auto")

    fun `test a name with signs by the letters that begin it`() {
        val found = variants("pub mod Lemmas\nfrom Lemmas use zero-a<caret>")
        assertEquals(listOf("zero-add"), found)
    }

    fun `test the names of a library's module`() = has("from std.List use <caret>", "map")

    fun `test the members of a type in a list`() {
        val found = variants("pub mod Lemmas\nfrom Lemmas use Proof.<caret>")
        assertTrue(found.toString(), "done" in found && "later" in found)
        assertFalse(found.toString(), "swap" in found)
    }

    // Terms

    fun `test the names of the file in a term`() = has(
        """
        area : ℕ
        data Shape : Type 0 where
          dot : Shape
        side : ℕ
        side = <caret>
        """,
        "area", "Shape", "dot", "side",
    )

    fun `test the names that a line brings`() = has(
        """
        pub mod Lemmas
        from Lemmas use swap, zero-add as za
        side : ℕ
        side = <caret>
        """,
        "swap", "za", "Lemmas",
    )

    fun `test a name that is not brought is not offered`() = hasNot(
        """
        pub mod Lemmas
        from Lemmas use swap
        side : ℕ
        side = <caret>
        """,
        "zero-add", "done",
    )

    fun `test the variables of a clause`() = has(
        """
        add : ℕ → ℕ → ℕ
        add left right = <caret>
        """,
        "left", "right", "add",
    )

    fun `test the variable of a λ`() = has(
        """
        twice : ℕ → ℕ
        twice = λ count. <caret>
        """,
        "count",
    )

    fun `test a variable of another clause is not offered`() = hasNot(
        """
        one : ℕ → ℕ
        one first = first
        two : ℕ → ℕ
        two second = <caret>
        """,
        "first",
    )

    fun `test a variable that is bound later is not offered`() = hasNot(
        """
        f : ℕ → ℕ
        f x = <caret> (λ later. later)
        """,
        "later",
    )

    fun `test a where function sees the variables of its clause`() = has(
        """
        f : ℕ → ℕ
        f outer = go outer
          where
            go : ℕ → ℕ
            go inner = <caret>
        """,
        "outer", "inner", "go",
    )

    fun `test an operator is offered by its whole name`() {
        val found = variants("◌+◌ : ℕ → ℕ → ℕ\nside : ℕ\nside = <caret>")
        assertTrue(found.toString(), "◌+◌" in found)
        assertFalse(found.toString(), "+" in found)
    }

    fun `test the words of a term`() = has("side : ℕ\nside = <caret>", "let", "λ", "elim")

    fun `test the words that begin a declaration`() {
        val found = variants("side : ℕ\n<caret>")
        for (word in listOf("data", "record", "from", "use", "mod", "pub", "abbrev")) assertTrue("'$word' is missing among $found", word in found)
        assertFalse(found.toString(), "elim" in found)
    }

    fun `test a term by the letters that begin it`() {
        val found = variants("area : ℕ\narena : ℕ\nside : ℕ\nside = are<caret>")
        assertEquals(listOf("area", "arena"), found.sorted())
    }

    // After a dot

    fun `test the names of a module after its dot`() {
        val found = variants("pub mod Lemmas\nside : ℕ\nside = Lemmas.<caret>")
        assertTrue(found.toString(), "swap" in found && "Proof" in found && "Auto" in found)
        assertFalse(found.toString(), "side" in found)
        assertFalse(found.toString(), "let" in found)
    }

    fun `test the constructors of a type after its dot`() {
        val found = variants("data Shape : Type 0 where\n  dot : Shape\n  circle : ℕ → Shape\nside = Shape.<caret>")
        assertEquals(listOf("circle", "dot"), found.sorted())
    }

    fun `test the fields of a record after its dot`() {
        val found = variants("pub mod Lemmas\nfrom Lemmas use Pair\nside = Pair.<caret>")
        assertTrue(found.toString(), "left" in found && "right" in found)
    }

    fun `test the names of a renamed module after its dot`() = has(
        """
        pub mod Lemmas
        use Lemmas.Auto as A
        side = A.<caret>
        """,
        "auto",
    )

    fun `test nothing after the dot of an unknown name`() {
        assertEmpty(variants("side = Nowhere.<caret>"))
    }

    // What is written

    fun `test choosing a name writes it`() {
        variants("pub mod Lemmas\nfrom Lemmas use zero<caret>")
        myFixture.checkResult("pub mod Lemmas\nfrom Lemmas use zero<caret>")
        myFixture.type("-")
        val found = myFixture.completeBasic().orEmpty()
        val element = found.first { it.lookupString == "zero-add" }
        myFixture.lookup.currentItem = element
        myFixture.finishLookup('\n')
        myFixture.checkResult("pub mod Lemmas\nfrom Lemmas use zero-add<caret>")
    }

    fun `test a name that AnTT reserves is written in its marks`() {
        myFixture.addFileToProject("lib/antt-project.json", "{\"name\": \"geo\"}")
        val file = myFixture.addFileToProject("lib/src/Lib.antt", "«in» : ℕ\nside = <caret>")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val found = myFixture.completeBasic().orEmpty().map { it.lookupString }
        assertTrue(found.toString(), "«in»" in found)
    }

    fun `test a comment offers no words of the language`() = hasNot("area : ℕ\n-- <caret>", "let", "data", "geo")
}
