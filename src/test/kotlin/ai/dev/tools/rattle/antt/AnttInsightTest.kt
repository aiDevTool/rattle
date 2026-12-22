package ai.dev.tools.rattle.antt

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.ide.antt.AnttDocs
import ai.dev.tools.rattle.ide.antt.AnttDocumentationProvider
import ai.dev.tools.rattle.ide.antt.AnttGotoClassContributor
import ai.dev.tools.rattle.ide.antt.AnttGotoContributorBase
import ai.dev.tools.rattle.ide.antt.AnttGotoSymbolContributor
import ai.dev.tools.rattle.ide.antt.AnttStructure
import ai.dev.tools.rattle.ide.antt.AnttStructureViewFactory
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.navigation.NavigationItem
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FindSymbolParameters

/** Go to Symbol, the structure view and Quick Documentation of AnTT files. */
class AnttInsightTest : BasePlatformTestCase() {
    private val shapes = """
        -- The shapes that the proofs are about.
        from Prim use ℕ
        pub mod Lemmas

        -- A flat shape.
        -- Its size is a number.
        pub data Shape : Type 0 where
          dot : Shape
          circle square : ℕ → Shape

        record Point {ℓ} (A : Type ℓ) : Type ℓ where
          x y : A

        {- The larger of two. -}
        abbrev pub larger : ℕ → ℕ →
            ℕ
        larger x y = go x
          where
            go : ℕ → ℕ
            go n = n

        ◌+◌ : ℕ → ℕ → ℕ

        mutual
          even : ℕ → Type 0
          odd : ℕ → Type 0

        mod Bag where
          card : ℕ

        pub ruleset mine = (auto)
        from Lemmas use swap as flip
    """.trimIndent()

    private fun addLibrary(): PsiFile {
        myFixture.addFileToProject("lib/antt-project.json", "{\"name\": \"geo\"}")
        myFixture.addFileToProject("lib/src/Lemmas.antt", "pub swap : ℕ\npub data Proof : Type 0 where\n  done : Proof")
        return myFixture.addFileToProject("lib/src/Lib.antt", shapes)
    }

    private fun defined(file: PsiFile, name: String): AnttDefinedName =
        PsiTreeUtil.findChildrenOfType(file, AnttDefinedName::class.java).first { it.name == name }

    private fun names(contributor: AnttGotoContributorBase): List<String> {
        val found = ArrayList<String>()
        contributor.processNames({ found += it; true }, GlobalSearchScope.allScope(project), null)
        return found.filter { elements(contributor, it).isNotEmpty() }.sorted()
    }

    private fun elements(contributor: AnttGotoContributorBase, name: String): List<NavigationItem> {
        val found = ArrayList<NavigationItem>()
        contributor.processElementsWithName(name, { found += it; true }, FindSymbolParameters.wrap(name, project, false))
        return found
    }

    // Go to Class and Symbol

    fun `test go to class lists the types`() {
        addLibrary()
        assertEquals(listOf("Point", "Proof", "Shape"), names(AnttGotoClassContributor()))
    }

    fun `test go to symbol lists what is declared`() {
        addLibrary()
        assertEquals(
            listOf(
                "Bag", "Point", "Proof", "Shape", "card", "circle", "done", "dot", "even", "go", "larger", "mine", "odd",
                "square", "swap", "x", "y", "◌+◌",
            ),
            names(AnttGotoSymbolContributor()),
        )
    }

    fun `test a new name and a mod line are no symbols`() {
        addLibrary()
        val contributor = AnttGotoSymbolContributor()
        assertEmpty(elements(contributor, "flip"))
        assertEmpty(elements(contributor, "Lemmas"))
    }

    fun `test the whole name of a symbol`() {
        addLibrary()
        val contributor = AnttGotoSymbolContributor()
        fun whole(name: String) = elements(contributor, name).map { contributor.getQualifiedName(it) }
        assertEquals(listOf("geo.larger"), whole("larger"))
        assertEquals(listOf("geo.Shape.dot"), whole("dot"))
        assertEquals(listOf("geo.Point.x"), whole("x"))
        assertEquals(listOf("geo.Lemmas.swap"), whole("swap"))
        assertEquals(listOf("geo.Lemmas.Proof"), elements(AnttGotoClassContributor(), "Proof").map { AnttGotoClassContributor().getQualifiedName(it) })
        assertEquals(".", contributor.qualifiedNameSeparator)
    }

    // The structure view

    private fun tree(element: PsiElement, indent: String = ""): String =
        AnttStructure.childrenOf(element).joinToString("") { child ->
            val name = child as AnttDefinedName
            "$indent${name.kind} ${name.text}${AnttStructure.typeText(name)?.let { " : $it" }.orEmpty()}\n" + tree(child, "$indent  ")
        }

    fun `test the structure of a file`() {
        val file = addLibrary()
        assertEquals(
            """
            data Shape
              constructor dot : Shape
              constructor circle : ℕ → Shape
              constructor square : ℕ → Shape
            record Point
              field x : A
              field y : A
            definition larger : ℕ → ℕ → ℕ
              definition go : ℕ → ℕ
            definition ◌+◌ : ℕ → ℕ → ℕ
            definition even : ℕ → Type 0
            definition odd : ℕ → Type 0
            module Bag
              definition card : ℕ
            ruleset mine

            """.trimIndent(),
            tree(file),
        )
    }

    fun `test the structure view shows the file's names`() {
        val file = addLibrary()
        val builder = AnttStructureViewFactory().getStructureViewBuilder(file) as TreeBasedStructureViewBuilder
        val model = builder.createStructureViewModel(null)
        try {
            val shown = model.root.children.map { "${it.presentation.presentableText} ${it.presentation.locationString.orEmpty()}".trim() }
            assertEquals(
                listOf("Shape", "Point", "larger ℕ → ℕ → ℕ", "◌+◌ ℕ → ℕ → ℕ", "even ℕ → Type 0", "odd ℕ → Type 0", "Bag", "mine"),
                shown,
            )
        } finally {
            com.intellij.openapi.util.Disposer.dispose(model)
        }
        assertNull(AnttStructureViewFactory().getStructureViewBuilder(myFixture.addFileToProject("x.txt", "")))
    }

    fun `test a long type is cut`() {
        myFixture.configureByText("Long.antt", "f : " + (1..40).joinToString(" → ") { "A$it" })
        val text = AnttStructure.typeText(defined(myFixture.file, "f"))!!
        assertEquals(58, text.length)
        assertTrue(text.endsWith("…"))
    }

    // Quick Documentation

    fun `test a definition's declaration`() {
        val file = addLibrary()
        assertEquals("abbrev pub larger : ℕ → ℕ →\n  ℕ", AnttDocs.declaration(defined(file, "larger")))
        assertEquals("go : ℕ → ℕ", AnttDocs.declaration(defined(file, "go")))
        assertEquals("circle square : ℕ → Shape", AnttDocs.declaration(defined(file, "square")))
    }

    fun `test a type's declaration`() {
        val file = addLibrary()
        assertEquals("pub data Shape : Type 0 where", AnttDocs.declaration(defined(file, "Shape")))
        assertEquals("record Point {ℓ} (A : Type ℓ) : Type ℓ where", AnttDocs.declaration(defined(file, "Point")))
        assertEquals("mod Bag where", AnttDocs.declaration(defined(file, "Bag")))
        assertEquals("pub ruleset mine = (auto)", AnttDocs.declaration(defined(file, "mine")))
    }

    fun `test a new name's declaration`() {
        val file = addLibrary()
        assertEquals("swap as flip", AnttDocs.declaration(defined(file, "flip")))
    }

    fun `test the comment above a declaration`() {
        val file = addLibrary()
        assertEquals("A flat shape.\nIts size is a number.", AnttDocs.comment(defined(file, "Shape").parent))
        assertEquals("The larger of two.", AnttDocs.comment(defined(file, "larger").parent))
        assertEquals("", AnttDocs.comment(defined(file, "Point").parent))
        assertEquals("", AnttDocs.comment(defined(file, "dot").parent))
    }

    fun `test a comment parted by an empty line is not the declaration's`() {
        myFixture.configureByText("Far.antt", "-- About the file.\n\nx : ℕ\n-- About y.\ny : ℕ")
        assertEquals("", AnttDocs.comment(defined(myFixture.file, "x").parent))
        assertEquals("About y.", AnttDocs.comment(defined(myFixture.file, "y").parent))
    }

    fun `test the documentation of a type`() {
        val file = addLibrary()
        val html = AnttDocumentationProvider().generateDoc(defined(file, "Shape"), null)!!
        assertTrue(html, "geo" in html)
        assertTrue(html, "<pre>pub data Shape : Type 0 where</pre>" in html)
        assertTrue(html, "<p>A flat shape. Its size is a number.</p>" in html)
        assertTrue(html, "Constructors:" in html)
        assertTrue(html, "<code>dot</code><br><code>circle</code><br><code>square</code>" in html)
    }

    fun `test the documentation of a constructor and a field`() {
        val file = addLibrary()
        val provider = AnttDocumentationProvider()
        assertTrue("geo · data Shape" in provider.generateDoc(defined(file, "dot"), null)!!)
        val field = provider.generateDoc(defined(file, "x"), null)!!
        assertTrue(field, "geo · record Point" in field)
        assertTrue(field, "<pre>x y : A</pre>" in field)
    }

    fun `test the documentation of a record lists its fields`() {
        val file = addLibrary()
        val html = AnttDocumentationProvider().generateDoc(defined(file, "Point"), null)!!
        assertTrue(html, "Fields:" in html)
        assertTrue(html, "<code>x</code><br><code>y</code>" in html)
    }

    fun `test html is escaped`() {
        myFixture.configureByText("Odd.antt", "-- a <b> c\n◌<◌ : ℕ → ℕ → Type 0")
        val html = AnttDocumentationProvider().generateDoc(defined(myFixture.file, "◌<◌"), null)!!
        assertTrue(html, "◌&lt;◌ : ℕ → ℕ → Type 0" in html)
        assertTrue(html, "a &lt;b&gt; c" in html)
    }

    fun `test the documentation of a module`() {
        val file = addLibrary()
        val provider = AnttDocumentationProvider()
        val html = provider.generateDoc(file, null)!!
        assertTrue(html, "<code>module geo</code>" in html)
        assertTrue(html, "<p>The shapes that the proofs are about.</p>" in html)
        assertEquals("module geo", provider.getQuickNavigateInfo(file, null))
        val lemmas = psiManager.findFile(myFixture.findFileInTempDir("lib/src/Lemmas.antt"))!!
        assertEquals("module geo.Lemmas", provider.getQuickNavigateInfo(lemmas, null))
    }

    fun `test the documentation at a usage`() {
        myFixture.addFileToProject("lib/antt-project.json", "{\"name\": \"geo\"}")
        myFixture.addFileToProject("lib/src/Lemmas.antt", "-- Turns a pair around.\npub swap : ℕ → ℕ")
        val root = myFixture.addFileToProject("lib/src/Lib.antt", "mod Lemmas\nfrom Lemmas use swap\nback = sw<caret>ap")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        val target = myFixture.elementAtCaret
        val html = AnttDocumentationProvider().generateDoc(target, null)!!
        assertTrue(html, "geo.Lemmas" in html)
        assertTrue(html, "<pre>pub swap : ℕ → ℕ</pre>" in html)
        assertTrue(html, "<p>Turns a pair around.</p>" in html)
    }

    fun `test the hint of ctrl and hover`() {
        val file = addLibrary()
        assertEquals("go : ℕ → ℕ", AnttDocumentationProvider().getQuickNavigateInfo(defined(file, "go"), null))
    }
}
