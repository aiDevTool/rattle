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

    // Loops and their invariants

    private val loopCode = """
        pub fn find(pairs: &[(u32, u32)], key: u32) -> u32 {
            for i in 0..9 {
                let mut left = 9;
                while left > 0 { left -= 1; }
            }
            'scan: loop { break; }
            for (a, b) in pairs {}
            0
        }
        pub fn other() {
            for i in 0..3 {}
        }
        pub fn plain() { for i in 0..3 {} }
    """.trimIndent()

    private val loopProofs = """
        from Rattle.sift.crate.given use find-given, other-given
        abbrev pub find : find-given
        find = record {
          loop-i = λ now. now.i ≤ 9;
          loop-i-measure = λ now. 9 - now.i;
          loop-left = λ now. now.left ≤ 9;
          loop-scan = λ now. now;
          loop-a = λ now. now;
          loop-nowhere = λ now. now;
        }
        abbrev pub other : other-given
        other = record { loop-i = λ now. now; }
        helper = record { loop-i = λ now. now; }
    """.trimIndent()

    private fun addLoops() {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.addFileToProject("sift/src/lib.rt", loopCode)
        myFixture.addFileToProject("sift/proofs/Lib.antt", loopProofs)
    }

    /** Where the fields named [name] of the proofs lead: the line and the text at each target. */
    private fun fieldTargets(name: String): List<String> {
        val file = psiManager.findFile(myFixture.findFileInTempDir("sift/proofs/Lib.antt"))!!
        return PsiTreeUtil.findChildrenOfType(file, ai.dev.tools.rattle.antt.psi.AnttNameRef::class.java).filter { it.referenceName == name }.map { ref ->
            (ref.reference as com.intellij.psi.PsiPolyVariantReference).multiResolve(false).mapNotNull { it.element }.joinToString(",") {
                val text = it.containingFile.text
                "${text.substring(0, it.textOffset).count { c -> c == '\n' } + 1}:${it.text.lines().first().take(12).trim()}"
            }
        }
    }

    fun `test an invariant leads to the variable of its for`() {
        addLoops()
        assertEquals(listOf("2:i", "11:i", ""), fieldTargets("loop-i"))
        assertEquals(listOf("2:i"), fieldTargets("loop-i-measure"))
    }

    fun `test an invariant leads to the first variable of a pattern`() {
        addLoops()
        assertEquals(listOf("7:a"), fieldTargets("loop-a"))
    }

    fun `test an invariant leads to the while of its variable`() {
        addLoops()
        assertEquals(listOf("4:while left >"), fieldTargets("loop-left"))
    }

    fun `test an invariant leads to the label of its loop`() {
        addLoops()
        assertEquals(listOf("6:'scan:"), fieldTargets("loop-scan"))
    }

    fun `test a goal of a loop leads to it`() {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.addFileToProject("sift/src/lib.rt", "pub fn bin_of(n: usize) {\n    for doubling in 0..n {}\n}")
        myFixture.addFileToProject(
            "sift/proofs/Lib.antt",
            "use Rattle.sift.crate.needs as needs\npub bin_of : needs.bin_of-needs\nbin_of = record {\n  loop-doubling-init = tt;\n  loop-doubling-preserved = tt;\n}",
        )
        assertEquals(listOf("2:doubling"), fieldTargets("loop-doubling-init"))
        assertEquals(listOf("2:doubling"), fieldTargets("loop-doubling-preserved"))
        assertEquals(
            listOf("2 bin_of: Is about the function 'bin_of'", "4 loop-doubling-init: Is about a loop", "5 loop-doubling-preserved: Is about a loop"),
            gutters("sift/proofs/Lib.antt"),
        )
    }

    fun `test an invariant of no loop`() {
        addLoops()
        assertEquals(listOf(""), fieldTargets("loop-nowhere"))
    }

    fun `test the names of the loops`() {
        addLoops()
        val file = psiManager.findFile(myFixture.findFileInTempDir("sift/src/lib.rt"))!!
        val names = ArrayList<String?>()
        PsiTreeUtil.processElements(file) { if (RtProofs.isLoop(it)) names += RtProofs.loopName(it); true }
        assertEquals(listOf("i", "left", "scan", "a", "i", "i"), names)
    }

    fun `test the invariants of a loop`() {
        addLoops()
        val file = psiManager.findFile(myFixture.findFileInTempDir("sift/src/lib.rt"))!!
        val found = ArrayList<String>()
        PsiTreeUtil.processElements(file) {
            if (RtProofs.isLoop(it)) found += RtProofs.invariants(it).joinToString(",") { field -> field.referenceName }
            true
        }
        assertEquals(listOf("loop-i,loop-i-measure", "loop-left", "loop-scan", "loop-a", "loop-i", ""), found)
    }

    fun `test the gutter of the loops`() {
        addLoops()
        assertEquals(
            listOf(
                "1 find: Has a proof: 'find'",
                "10 other: Has a proof: 'other'",
                "11 for: Has an invariant: 'loop-i'",
                "2 for: Has an invariant: 'loop-i'",
                "4 while: Has an invariant: 'loop-left'",
                "6 loop: Has an invariant: 'loop-scan'",
                "7 for: Has an invariant: 'loop-a'",
            ),
            gutters("sift/src/lib.rt"),
        )
    }

    fun `test the gutter of the invariants`() {
        addLoops()
        assertEquals(
            listOf(
                "11 other: Is about the function 'other'",
                "12 loop-i: Is the invariant of a loop",
                "2 find: Is about the function 'find'",
                "4 loop-i: Is the invariant of a loop",
                "5 loop-i-measure: Is the measure of a loop",
                "6 loop-left: Is the invariant of a loop",
                "7 loop-scan: Is the invariant of a loop",
                "8 loop-a: Is the invariant of a loop",
            ),
            gutters("sift/proofs/Lib.antt"),
        )
    }

    private fun proofText(): String =
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir("sift/proofs/Lib.antt"))!!.text

    fun `test renaming a loop's variable rewrites its invariant`() {
        addLoops()
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/src/lib.rt"))
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("for i") + 4)
        myFixture.renameElementAtCaret("index")
        val text = proofText()
        assertTrue(text, "  loop-index = λ now. now.index ≤ 9;\n  loop-index-measure = λ now. 9 - now.index;" in text)
        // Another function's loop of the same name keeps its own.
        assertTrue(text, "other = record { loop-i = λ now. now; }" in text)
        assertTrue(text, "helper = record { loop-i = λ now. now; }" in text)
    }

    fun `test renaming a loop's label rewrites its invariant`() {
        addLoops()
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("sift/src/lib.rt"))
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("'scan") + 2)
        myFixture.renameElementAtCaret("'sweep")
        assertTrue(myFixture.file.text, "'sweep: loop" in myFixture.file.text)
        assertTrue(proofText(), "  loop-sweep = λ now. now;" in proofText())
    }

    fun `test a variable that names no loop is used in its function alone`() {
        addLoops()
        val file = psiManager.findFile(myFixture.findFileInTempDir("sift/src/lib.rt"))!!
        val bindings = PsiTreeUtil.findChildrenOfType(file, ai.dev.tools.rattle.psi.RtBindingPat::class.java)
        fun files(name: String) = RtProofs.filesNaming(bindings.first { it.name == name }).map { it.name }
        assertEquals(listOf("Lib.antt"), files("i"))
        assertEquals(listOf("Lib.antt"), files("a"))
        assertEmpty(files("b"))
        assertEmpty(files("left"))
        assertEmpty(files("key"))
    }
}
