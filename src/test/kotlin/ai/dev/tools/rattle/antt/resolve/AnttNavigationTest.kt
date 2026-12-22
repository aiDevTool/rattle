package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttFile
import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class AnttNavigationTest : BasePlatformTestCase() {
    private fun library(folder: String, name: String) {
        myFixture.addFileToProject("$folder/antt-project.json", "{\"name\": \"$name\"}")
    }

    private fun targetsAtCaret(): List<String> =
        GotoDeclarationAction.findAllTargetElements(project, myFixture.editor, myFixture.caretOffset).map {
            if (it is AnttFile) it.virtualFile.path.removePrefix("/src/") else it.text
        }

    fun `test a mod line opens its file`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Stock.antt", "pub x : ℕ")
        val root = myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Sto<caret>ck")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        assertEquals(listOf("shop/src/Stock.antt"), targetsAtCaret())
    }

    fun `test a mod line opens the file of its folder`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Stock/Lib.antt", "pub x : ℕ")
        val root = myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Sto<caret>ck")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        assertEquals(listOf("shop/src/Stock/Lib.antt"), targetsAtCaret())
    }

    fun `test a mod line without a file leads nowhere`() {
        library("shop", "shop")
        val root = myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Sto<caret>ck")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        assertEmpty(targetsAtCaret().filter { it.endsWith(".antt") })
    }

    fun `test a named block's line is no file`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Bag.antt", "pub x : ℕ")
        val root = myFixture.addFileToProject("shop/src/Lib.antt", "mod Ba<caret>g where\n  card : ℕ")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        assertEmpty(targetsAtCaret().filter { it.endsWith(".antt") })
    }

    fun `test a usage leads to its declaration`() {
        library("shop", "shop")
        myFixture.addFileToProject("shop/src/Stock.antt", "pub data Coin : Type 0 where\n  penny : Coin")
        val root = myFixture.addFileToProject("shop/src/Lib.antt", "pub mod Stock\nfrom Stock use Coin\nPurse = Co<caret>in")
        myFixture.configureFromExistingVirtualFile(root.virtualFile)
        assertEquals(listOf("Coin"), targetsAtCaret())
    }

    fun `test the line of a module's file`() {
        library("lib", "mathlib")
        val root = myFixture.addFileToProject("lib/src/Lib.antt", "pub mod Data\nmod Other")
        val data = myFixture.addFileToProject("lib/src/Data/Lib.antt", "pub mod Vec") as AnttFile
        val vec = myFixture.addFileToProject("lib/src/Data/Vec.antt", "") as AnttFile
        val other = myFixture.addFileToProject("lib/src/Other.antt", "") as AnttFile
        val loose = myFixture.addFileToProject("lib/src/Loose.antt", "") as AnttFile
        fun line(file: AnttFile) = AnttModules.lineOf(file)?.let { "${it.containingFile.virtualFile.path.removePrefix("/src/")} ${it.name}" }
        assertEquals("lib/src/Lib.antt Data", line(data))
        assertEquals("lib/src/Data/Lib.antt Vec", line(vec))
        assertEquals("lib/src/Lib.antt Other", line(other))
        assertNull(line(loose))
        assertNull(line(root as AnttFile))
        val names = PsiTreeUtil.findChildrenOfType(root, AnttDefinedName::class.java).toList()
        assertEquals(listOf(data, other), names.map(AnttModules::fileOf))
    }
}
