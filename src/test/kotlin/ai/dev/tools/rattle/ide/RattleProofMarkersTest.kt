package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.resolve.RtProofs
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** A function and the definitions of its crate's `proofs` that answer for it. */
class RattleProofMarkersTest : BasePlatformTestCase() {
    private val code = """
        pub mod vec {
            pub struct Vec<T>(T);
            impl<T> Vec<T> {
                pub fn push(&mut self) {}
                pub fn pop(&mut self) {}
            }
        }
        pub fn find(key: u32) -> u32 { key }
        pub fn small(limit: u32) -> u32 { limit }
        pub fn unproved() {}
    """.trimIndent()

    private val proofs = """
        from Rattle.sift.crate.given use find-given, small-given
        use Rattle.sift.crate.needs as needs
        pub mod Vectors

        abbrev pub find : find-given
        find = record { }

        pub find-miss : needs.find-returns-clause-miss-goal
        find-miss known = known

        abbrev pub small : small-given
        small = record { }

        helper : ℕ → ℕ
        helper find = find
    """.trimIndent()

    private val vectors = """
        use Rattle.sift.crate.needs as needs
        pub pushed : needs.vec-impl-Vec-T-push-returns-goal
        pub both : needs.vec-impl-Vec-T-push-returns-goal → needs.vec-impl-Vec-T-pop-returns-goal
    """.trimIndent()

    private fun addCrate(withProofs: Boolean = true) {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.addFileToProject("sift/src/lib.rt", code)
        if (withProofs) {
            myFixture.addFileToProject("sift/proofs/Lib.antt", proofs)
            myFixture.addFileToProject("sift/proofs/Vectors.antt", vectors)
        }
        // A definition of the specs is no proof, whatever its type names.
        myFixture.addFileToProject("sift/specs/Lib.antt", "use Rattle.sift.crate.needs as needs\nspec : needs.find-returns-goal")
    }

    private fun function(name: String): RtFunction {
        val file = psiManager.findFile(myFixture.findFileInTempDir("sift/src/lib.rt"))!!
        return PsiTreeUtil.findChildrenOfType(file, RtFunction::class.java).first { it.name == name }
    }

    private fun defined(path: String, name: String): AnttDefinedName {
        val file = psiManager.findFile(myFixture.findFileInTempDir(path))!!
        return PsiTreeUtil.findChildrenOfType(file, AnttDefinedName::class.java).first { it.name == name }
    }

    private fun proofsOf(name: String): List<String> = RtProofs.of(function(name)).map { "${it.containingFile.name}:${it.name}" }

    fun `test the proofs of a function`() {
        addCrate()
        assertEquals(listOf("Lib.antt:find", "Lib.antt:find-miss"), proofsOf("find"))
        assertEquals(listOf("Lib.antt:small"), proofsOf("small"))
    }

    fun `test the proofs of a method are found in a module of the proofs`() {
        addCrate()
        assertEquals(listOf("Vectors.antt:pushed", "Vectors.antt:both"), proofsOf("push"))
        assertEquals(listOf("Vectors.antt:both"), proofsOf("pop"))
    }

    fun `test a function without proofs`() {
        addCrate()
        assertEmpty(proofsOf("unproved"))
    }

    fun `test a crate without proofs`() {
        addCrate(withProofs = false)
        assertEmpty(proofsOf("find"))
    }

    fun `test the functions of a proof`() {
        addCrate()
        assertEquals(listOf("find"), RtProofs.functions(defined("sift/proofs/Lib.antt", "find")).map { it.name })
        assertEquals(listOf("find"), RtProofs.functions(defined("sift/proofs/Lib.antt", "find-miss")).map { it.name })
        assertEquals(listOf("push", "pop"), RtProofs.functions(defined("sift/proofs/Vectors.antt", "both")).map { it.name })
    }

    fun `test a definition that is about no function`() {
        addCrate()
        assertEmpty(RtProofs.functions(defined("sift/proofs/Lib.antt", "helper")))
        assertEmpty(RtProofs.functions(defined("sift/proofs/Lib.antt", "Vectors")))
    }

    fun `test a definition of the specs is no proof`() {
        addCrate()
        assertEmpty(RtProofs.functions(defined("sift/specs/Lib.antt", "spec")))
    }

    private fun gutters(path: String): List<String> {
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir(path))
        val text = myFixture.file.text
        return myFixture.findAllGutters().map {
            val info = (it as LineMarkerInfo.LineMarkerGutterIconRenderer<*>).lineMarkerInfo
            val line = text.substring(0, info.startOffset).count { c -> c == '\n' } + 1
            "$line ${text.substring(info.startOffset, info.endOffset)}: ${it.tooltipText}"
        }.sorted()
    }

    fun `test the gutter of the functions`() {
        addCrate()
        assertEquals(
            listOf(
                "4 push: Has 2 proofs",
                "5 pop: Has a proof: 'both'",
                "8 find: Has 2 proofs",
                "9 small: Has a proof: 'small'",
            ),
            gutters("sift/src/lib.rt"),
        )
    }

    fun `test the gutter of the proofs`() {
        addCrate()
        assertEquals(
            listOf(
                "11 small: Is about the function 'small'",
                "5 find: Is about the function 'find'",
                "8 find-miss: Is about the function 'find'",
            ),
            gutters("sift/proofs/Lib.antt"),
        )
        assertEquals(
            listOf("2 pushed: Is about the function 'push'", "3 both: Is about the function 'push'"),
            gutters("sift/proofs/Vectors.antt"),
        )
    }

    fun `test the specs have no arrows`() {
        addCrate()
        assertEmpty(gutters("sift/specs/Lib.antt"))
    }

    fun `test the proofs follow a change`() {
        addCrate()
        assertEquals(listOf("Lib.antt:small"), proofsOf("small"))
        val file = myFixture.findFileInTempDir("sift/proofs/Lib.antt")
        myFixture.saveText(file, proofs.replace("abbrev pub small : small-given", "abbrev pub small : ℕ"))
        com.intellij.psi.PsiDocumentManager.getInstance(project).commitAllDocuments()
        assertEmpty(proofsOf("small"))
    }
}
