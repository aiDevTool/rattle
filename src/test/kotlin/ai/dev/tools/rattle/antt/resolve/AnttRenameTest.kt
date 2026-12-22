package ai.dev.tools.rattle.antt.resolve

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class AnttRenameTest : BasePlatformTestCase() {
    private fun library(folder: String, name: String) {
        myFixture.addFileToProject("$folder/antt-project.json", "{\"name\": \"$name\"}")
    }

    private fun rename(before: String, newName: String, after: String) {
        library("demo", "demo")
        val file = myFixture.addFileToProject("demo/src/Lib.antt", before.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.renameElementAtCaret(newName)
        myFixture.checkResult(after.trimIndent())
    }

    /** A file's text as the editor has it, saved or not. */
    private fun text(path: String): String =
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path))!!.text

    fun `test a definition`() = rename(
        """
        on<caret>e : ℕ
        one = suc zero
        two : ℕ
        two = add one one
        """,
        "unit",
        """
        unit : ℕ
        unit = suc zero
        two : ℕ
        two = add unit unit
        """,
    )

    fun `test a definition from its usage`() = rename(
        """
        one : ℕ
        one = suc zero
        two : ℕ
        two = add o<caret>ne one
        """,
        "unit",
        """
        unit : ℕ
        unit = suc zero
        two : ℕ
        two = add unit unit
        """,
    )

    fun `test a data type and its constructor`() = rename(
        """
        data Sha<caret>pe : Type 0 where
          dot : Shape
          circle : ℕ → Shape
        area : Shape → ℕ
        """,
        "Figure",
        """
        data Figure : Type 0 where
          dot : Figure
          circle : ℕ → Figure
        area : Figure → ℕ
        """,
    )

    fun `test a constructor`() = rename(
        """
        data Shape : Type 0 where
          do<caret>t : Shape
        area : Shape → ℕ
        area dot = zero
        origin = Shape.dot
        """,
        "point",
        """
        data Shape : Type 0 where
          point : Shape
        area : Shape → ℕ
        area point = zero
        origin = Shape.point
        """,
    )

    fun `test to a reserved word`() = rename(
        """
        on<caret>e : ℕ
        two = suc one
        """,
        "in",
        """
        «in» : ℕ
        two = suc «in»
        """,
    )

    fun `test from an escaped name`() = rename(
        """
        «i<caret>n» : ℕ
        two = suc «in»
        """,
        "inner",
        """
        inner : ℕ
        two = suc inner
        """,
    )

    fun `test a variable of the same spelling stays`() = rename(
        """
        x<caret> : ℕ
        f : ℕ → ℕ
        f x = x
        g = x
        """,
        "y",
        """
        y : ℕ
        f : ℕ → ℕ
        f x = x
        g = y
        """,
    )

    fun `test a where function`() = rename(
        """
        f : ℕ
        f = go
          where
            g<caret>o : ℕ
            go = zero
        go : ℕ
        """,
        "loop",
        """
        f : ℕ
        f = loop
          where
            loop : ℕ
            loop = zero
        go : ℕ
        """,
    )

    fun `test an operator keeps its usages by word`() = rename(
        """
        ◌+<caret>◌ : ℕ → ℕ → ℕ
        infixl 6 ◌+◌
        two = one + one
        """,
        "◌⊕◌",
        """
        ◌⊕◌ : ℕ → ℕ → ℕ
        infixl 6 ◌⊕◌
        two = one + one
        """,
    )

    fun `test a name in other files`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\nmod Till\nfrom Stock use Coin\nPurse = Coin")
        myFixture.addFileToProject("shop/src/Till.antt", "from shop.Stock use Coin as Money, penny\nsmall : Money\nsmall = penny")
        val stock = myFixture.addFileToProject("shop/src/Stock.antt", "pub data Co<caret>in : Type 0 where\n  penny : Coin")
        myFixture.configureFromExistingVirtualFile(stock.virtualFile)
        myFixture.renameElementAtCaret("Note")
        myFixture.checkResult("pub data Note : Type 0 where\n  penny : Note")
        assertEquals("pub mod Stock\nmod Till\nfrom Stock use Note\nPurse = Note", text("shop/src/Lib.antt"))
        // The new name of a line stays, and what it names follows.
        assertEquals("from shop.Stock use Note as Money, penny\nsmall : Money\nsmall = penny", text("shop/src/Till.antt"))
    }

    fun `test a module's line renames its file`() {
        library("shop", "shop")
        val root = myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Sto<caret>ck\nmod Till\nfrom Stock use Coin")
        myFixture.addFileToProject("shop/src/Stock.antt", "pub data Coin : Type 0 where\n  penny : Coin")
        myFixture.addFileToProject("shop/src/Till.antt", "from shop.Stock use Coin\nuse shop.Stock\nc : Stock.Coin")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        myFixture.renameElementAtCaret("Store")
        myFixture.checkResult("pub mod Store\nmod Till\nfrom Store use Coin")
        assertNull(myFixture.tempDirFixture.getFile("shop/src/Stock.antt"))
        assertNotNull(myFixture.tempDirFixture.getFile("shop/src/Store.antt"))
        assertEquals("from shop.Store use Coin\nuse shop.Store\nc : Store.Coin", text("shop/src/Till.antt"))
    }

    fun `test a module's file renames its line`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\nmod Till\nfrom Stock use Coin")
        val stock = myFixture.addFileToProject("shop/src/Stock.antt", "pub data Coin : Type 0 where\n  penny : Coin")
        myFixture.addFileToProject("shop/src/Till.antt", "from shop.Stock use Coin")
        myFixture.renameElement(stock, "Store.antt")
        assertEquals("pub mod Store\nmod Till\nfrom Store use Coin", text("shop/src/Lib.antt"))
        assertEquals("from shop.Store use Coin", text("shop/src/Till.antt"))
    }

    fun `test a module in its own folder`() {
        library("shop", "shop")
        val root = myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Sto<caret>ck\nfrom Stock use Coin")
        myFixture.addFileToProject("shop/src/Stock/Lib.antt", "pub mod Deep\npub data Coin : Type 0 where\n  penny : Coin")
        myFixture.addFileToProject("shop/src/Stock/Deep.antt", "from shop.Stock use Coin")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        myFixture.renameElementAtCaret("Store")
        myFixture.checkResult("pub mod Store\nfrom Store use Coin")
        assertNotNull(myFixture.tempDirFixture.getFile("shop/src/Store/Lib.antt"))
        assertNull(myFixture.tempDirFixture.getFile("shop/src/Stock/Lib.antt"))
        assertEquals("from shop.Store use Coin", text("shop/src/Store/Deep.antt"))
    }

    fun `test a named block`() = rename(
        """
        mod Ba<caret>g where
          card : ℕ
        from Bag use card
        twice = Bag.card
        """,
        "Sack",
        """
        mod Sack where
          card : ℕ
        from Sack use card
        twice = Sack.card
        """,
    )
}
