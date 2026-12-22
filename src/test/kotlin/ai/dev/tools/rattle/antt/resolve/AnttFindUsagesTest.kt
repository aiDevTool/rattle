package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import com.intellij.lang.cacheBuilder.WordOccurrence
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class AnttFindUsagesTest : BasePlatformTestCase() {
    private fun library(folder: String, name: String, mounts: String = "") {
        myFixture.addFileToProject("$folder/antt-project.json", "{\"name\": \"$name\", \"mounts\": {$mounts}}")
    }

    private fun defined(file: PsiFile, name: String, index: Int = 0): AnttDefinedName =
        PsiTreeUtil.collectElementsOfType(file, AnttDefinedName::class.java).filter { it.name == name }[index]

    /** Where the usages of an element are: `file:line` of each, sorted. */
    private fun usages(element: PsiElement): List<String> = ReferencesSearch.search(element).findAll().map {
        val file = it.element.containingFile
        val line = file.text.substring(0, it.element.textOffset).count { c -> c == '\n' } + 1
        "${file.virtualFile.path.removePrefix("/src/")}:$line"
    }.sorted()

    private fun words(text: String): List<String> {
        val found = ArrayList<String>()
        AnttWordsScanner().processWords(text) {
            val kind = when (it.kind) {
                WordOccurrence.Kind.CODE -> "C"
                WordOccurrence.Kind.COMMENTS -> "K"
                WordOccurrence.Kind.LITERALS -> "L"
                else -> "?"
            }
            found += "${it.baseText.subSequence(it.start, it.end)}:$kind"
            true
        }
        return found
    }

    // The words of a file

    fun `test a name is a word`() = assertEquals(listOf("larger:C", "x:C", "y:C", "x:C"), words("larger x y = x"))

    fun `test a name with a dash is a word and its parts`() =
        assertEquals(listOf("zero-add:C", "zero:C", "add:C"), words("zero-add"))

    fun `test a name with a prime`() = assertEquals(listOf("mem':C", "mem:C"), words("mem'"))

    fun `test an escaped name is a word without its marks`() = assertEquals(listOf("in:C"), words("«in»"))

    fun `test an operator is a word`() = assertEquals(listOf("a:C", "+:C", "b:C"), words("a + b"))

    fun `test an operator's whole name`() = assertEquals(listOf("◌+◌:C"), words("◌+◌"))

    fun `test keywords are no words`() = assertEquals(listOf("Shape:C"), words("data Shape : Type 0 where"))

    fun `test the words of a comment and a text`() =
        assertEquals(listOf("x:C", "see:K", "it:K", "hello:L", "there:L"), words("x -- see it\n\"hello there\""))

    // Usages

    fun `test usages in one file`() {
        library("demo", "demo")
        val file = myFixture.addFileToProject("demo/src/Lib.antt", "one : ℕ\none = suc zero\ntwo : ℕ\ntwo = add one one")
        assertEquals(listOf("demo/src/Lib.antt:2", "demo/src/Lib.antt:4", "demo/src/Lib.antt:4"), usages(defined(file, "one")))
    }

    fun `test usages in other files`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\nmod Till\nfrom Stock use Coin\nPurse : Type 0\nPurse = Coin")
        val stock = myFixture.addFileToProject("shop/src/Stock.antt", "pub data Coin : Type 0 where\n  penny : Coin")
        myFixture.addFileToProject("shop/src/Till.antt", "from shop.Stock use Coin, penny\nsmall : Coin\nsmall = penny")
        assertEquals(
            listOf("shop/src/Lib.antt:3", "shop/src/Lib.antt:5", "shop/src/Stock.antt:2", "shop/src/Till.antt:1", "shop/src/Till.antt:2"),
            usages(defined(stock, "Coin")),
        )
        assertEquals(listOf("shop/src/Till.antt:1", "shop/src/Till.antt:3"), usages(defined(stock, "penny")))
    }

    fun `test another module's name of the same spelling is no usage`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\nmod Till")
        val stock = myFixture.addFileToProject("shop/src/Stock.antt", "pub size : ℕ")
        myFixture.addFileToProject("shop/src/Till.antt", "size : ℕ\ntwice : ℕ\ntwice = size")
        assertEmpty(usages(defined(stock, "size")))
    }

    fun `test usages of a name with a dash`() {
        library("demo", "demo")
        val file = myFixture.addFileToProject("demo/src/Lib.antt", "zero-add : P\nother : P\nother = zero-add\nadd : P\nmore = add")
        assertEquals(listOf("demo/src/Lib.antt:3"), usages(defined(file, "zero-add")))
        assertEquals(listOf("demo/src/Lib.antt:5"), usages(defined(file, "add")))
    }

    fun `test usages of an operator`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Sums\nfrom Sums use ◌+◌\ntwo : ℕ\ntwo = one + one")
        val sums = myFixture.addFileToProject("shop/src/Sums.antt", "pub ◌+◌ : ℕ → ℕ → ℕ\ninfixl 6 ◌+◌\nthree = one + two")
        assertEquals(
            listOf("shop/src/Lib.antt:2", "shop/src/Lib.antt:4", "shop/src/Sums.antt:2", "shop/src/Sums.antt:3"),
            usages(defined(sums, "◌+◌")),
        )
    }

    fun `test usages of a name of signs`() {
        library("demo", "demo")
        val file = myFixture.addFileToProject("demo/src/Lib.antt", "data ⊥ : Type 0 where\nno : ⊥ → ⊥")
        assertEquals(listOf("demo/src/Lib.antt:2", "demo/src/Lib.antt:2"), usages(defined(file, "⊥")))
    }

    fun `test usages of a where function stay in its clause`() {
        library("demo", "demo")
        val file = myFixture.addFileToProject(
            "demo/src/Lib.antt",
            "f : ℕ\nf = go\n  where\n    go : ℕ\n    go = zero\ng : ℕ\ng = go",
        )
        assertEquals(listOf("demo/src/Lib.antt:2", "demo/src/Lib.antt:5"), usages(defined(file, "go")))
    }

    fun `test usages of a module's file`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\nmod Till\nfrom Stock use Coin")
        val stock = myFixture.addFileToProject("shop/src/Stock.antt", "pub data Coin : Type 0 where\n  penny : Coin")
        myFixture.addFileToProject("shop/src/Till.antt", "from shop.Stock use Coin\nuse shop.Stock\nc : Stock.Coin")
        assertEquals(
            listOf("shop/src/Lib.antt:3", "shop/src/Till.antt:1", "shop/src/Till.antt:2", "shop/src/Till.antt:3"),
            usages(stock),
        )
    }

    fun `test usages through an alias lead to the declaration`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\nfrom Stock use Coin as Money\nPurse : Type 0\nPurse = Money")
        val stock = myFixture.addFileToProject("shop/src/Stock.antt", "pub data Coin : Type 0 where\n  penny : Coin")
        // `Money` is spelled otherwise, so only the line that names `Coin` is found by its word.
        assertEquals(listOf("shop/src/Lib.antt:2", "shop/src/Stock.antt:2"), usages(defined(stock, "Coin")))
    }

    // The provider

    fun `test what can be searched for`() {
        library("demo", "demo")
        val file = myFixture.addFileToProject(
            "demo/src/Lib.antt",
            "data Shape : Type 0 where\n  dot : Shape\nrecord Point : Type 0 where\n  x : ℕ\none : ℕ\nmod Bag where\n  card : ℕ",
        )
        val provider = AnttFindUsagesProvider()
        fun describe(name: String) = defined(file, name).let { "${provider.getType(it)} ${provider.getDescriptiveName(it)}" }
        assertEquals("data Shape", describe("Shape"))
        assertEquals("constructor dot", describe("dot"))
        assertEquals("record Point", describe("Point"))
        assertEquals("field x", describe("x"))
        assertEquals("definition one", describe("one"))
        assertEquals("module Bag", describe("Bag"))
        assertEquals("definition card", describe("card"))
        assertTrue(provider.canFindUsagesFor(defined(file, "one")))
        assertTrue(provider.canFindUsagesFor(file))
        assertEquals("module demo", "${provider.getType(file)} ${provider.getDescriptiveName(file)}")
    }

    fun `test names`() {
        val validator = AnttNamesValidator()
        for (name in listOf("x", "zero-add", "mem'", "◌+◌", "ℕ", "in", "data", "is_prop→PathP", "l₁")) {
            assertTrue(name, validator.isIdentifier(name, project))
        }
        for (name in listOf("", "a b", "a.b", "(x)", "a,b", "x{")) assertFalse(name, validator.isIdentifier(name, project))
        assertFalse(validator.isKeyword("data", project))
    }

    fun `test the spelling of a name`() {
        assertEquals("x", AnttNames.spell("x"))
        assertEquals("«in»", AnttNames.spell("in"))
        assertEquals("«data»", AnttNames.spell("data"))
        assertEquals("«pub»", AnttNames.spell("pub"))
        assertEquals("«in»", AnttNames.spell("«in»"))
        assertEquals("in", AnttNames.plain("«in»"))
        assertEquals(listOf("if", "then", "else"), AnttNames.parts("if◌then◌else◌"))
        assertEquals(listOf("+"), AnttNames.parts("◌+◌"))
        assertEmpty(AnttNames.parts("plus"))
    }
}
