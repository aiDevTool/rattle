package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.AnttUnresolvedImportInspection
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The intentions and the fix that start a text in a crate's `proofs` or `specs`. */
class RattleProofIntentionsTest : BasePlatformTestCase() {
    private val head = "from RattleGenerated.Prelude use ThisTarget\nmod proofs ⦃this_target : ThisTarget⦄ where\n\nuse Rattle.sift.crate.needs as needs\n"

    private fun open(path: String, text: String, vararg others: Pair<String, String>) {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        for ((other, content) in others) myFixture.addFileToProject(other, content)
        val file = myFixture.addFileToProject(path, text)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
    }

    private fun launch(prefix: String) {
        val action = myFixture.availableIntentions.firstOrNull { it.text.startsWith(prefix) }
            ?: error("no '$prefix' among ${myFixture.availableIntentions.map { it.text }}")
        myFixture.launchAction(action)
    }

    private fun none(prefix: String) = assertEmpty(myFixture.availableIntentions.filter { it.text.startsWith(prefix) }.map { it.text })

    /** The text of a file of the crate, which has to be AnTT with no error. */
    private fun written(path: String): String {
        val file = myFixture.findFileInTempDir(path) ?: error("no $path")
        val text = FileDocumentManager.getInstance().getDocument(file)!!.text
        val psi = PsiManager.getInstance(project).findFile(file)!!
        assertNull(text, PsiTreeUtil.findChildOfType(psi, PsiErrorElement::class.java))
        return text
    }

    // Proofs

    fun `test a proof in a new file`() {
        open("sift/src/lib.rt", "pub fn ma<caret>x(x: u8, y: u8) -> u8\n    ensures { result ≥ x }\n{\n    if x < y { y } else { x }\n}\n")
        launch("Create a proof of 'max'")
        assertEquals(head + "\npub max {𝓁} : needs.max-needs {𝓁}\nmax = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test a proof from the keyword`() {
        open("sift/src/lib.rt", "pub <caret>fn max(x: u8) -> u8 { x }\n")
        launch("Create a proof of 'max'")
        assertEquals(head + "\npub max {𝓁} : needs.max-needs {𝓁}\nmax = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test a proof after those that are there`() {
        val before = head + "\npub min {𝓁} : needs.min-needs {𝓁}\nmin = record { returns = λ known. grind_qf }\n"
        open("sift/src/lib.rt", "pub fn min(x: u8) -> u8 { x }\npub fn ma<caret>x(x: u8) -> u8 { x }\n", "sift/proofs/Lib.antt" to before)
        launch("Create a proof of 'max'")
        assertEquals(before + "\npub max {𝓁} : needs.max-needs {𝓁}\nmax = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test a proof in a file that names its goals in full`() {
        val before = "from RattleGenerated.Prelude use ThisTarget\nmod proofs ⦃this_target : ThisTarget⦄ where\n\nfrom Rattle.sift.crate.needs use min-needs\n\npub min {𝓁} : min-needs {𝓁}\nmin = ?\n"
        open("sift/src/lib.rt", "pub fn min(x: u8) -> u8 { x }\npub fn ma<caret>x(x: u8) -> u8 { x }\n", "sift/proofs/Lib.antt" to before)
        launch("Create a proof of 'max'")
        assertEquals(before + "\npub max {𝓁} : Rattle.sift.crate.needs.max-needs {𝓁}\nmax = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test a proof of a method`() {
        open("sift/src/lib.rt", "pub struct Tally;\nimpl Tally {\n    pub fn cou<caret>nt(&self) -> u8 { 1 }\n}\n")
        launch("Create a proof of 'count'")
        assertEquals(head + "\npub impl-Tally-count {𝓁} : needs.impl-Tally-count-needs {𝓁}\nimpl-Tally-count = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test a proof of a trait's method`() {
        open("sift/src/lib.rt", "pub struct Tally;\npub trait Sized { fn size(&self) -> u8; }\nimpl Sized for Tally {\n    fn si<caret>ze(&self) -> u8 { 1 }\n}\n")
        launch("Create a proof of 'size'")
        assertEquals(
            head + "\npub impl-Sized-for-Tally-size {𝓁} : needs.impl-Sized-for-Tally-size-needs {𝓁}\nimpl-Sized-for-Tally-size = ?\n",
            written("sift/proofs/Lib.antt"),
        )
    }

    fun `test a proof of a function of a module`() {
        open("sift/src/deep.rt", "pub fn ma<caret>x(x: u8) -> u8 { x }\n", "sift/src/lib.rt" to "pub mod deep;\n")
        launch("Create a proof of 'max'")
        assertEquals(head + "\npub deep-max {𝓁} : needs.deep-max-needs {𝓁}\ndeep-max = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test a proof of a generic function`() {
        open("sift/src/lib.rt", "pub fn be<caret>st<T: Score>(a: T, b: T) -> T { a }\n")
        launch("Create a proof of 'best'")
        assertEquals(head + "\npub best {𝓁} : (generics : _) → needs.best-needs {𝓁} generics\nbest _ = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test a proof of a function with a reserved name`() {
        open("sift/src/lib.rt", "pub fn op<caret>en(x: u8) -> u8 { x }\n")
        launch("Create a proof of 'open'")
        assertEquals(head + "\npub «open» {𝓁} : needs.open-needs {𝓁}\n«open» = ?\n", written("sift/proofs/Lib.antt"))
    }

    fun `test no second proof`() {
        open(
            "sift/src/lib.rt", "pub fn ma<caret>x(x: u8) -> u8 { x }\n",
            "sift/proofs/Lib.antt" to head + "\npub max {𝓁} : needs.max-needs {𝓁}\nmax = ?\n",
        )
        none("Create a proof")
    }

    fun `test no proof of a function with no body`() {
        open("sift/src/lib.rt", "pub trait Sized {\n    fn si<caret>ze(&self) -> u8;\n}\n")
        none("Create a proof")
    }

    fun `test no proof of a method of a type with arguments`() {
        open("sift/src/lib.rt", "pub struct Stack<T>(T);\nimpl<T> Stack<T> {\n    pub fn pu<caret>sh(&mut self) {}\n}\n")
        none("Create a proof")
    }

    fun `test no proof of a function in a body`() {
        open("sift/src/lib.rt", "pub fn outer() {\n    fn in<caret>ner() {}\n}\n")
        none("Create a proof")
    }

    fun `test no proof from a parameter`() {
        open("sift/src/lib.rt", "pub fn max(x<caret>: u8) -> u8 { x }\n")
        none("Create a proof")
    }

    // Invariants

    private val invariants = "from RattleGenerated.Prelude use ThisTarget\nmod invariants ⦃this_target : ThisTarget⦄ where\n"

    private val counting = "fn count<caret>_above(readings: &[u32], limit: u32) -> usize {\n    let mut count = 0;\n    for &x in readings {\n" +
        "        if x > limit {\n            count += 1;\n        }\n    }\n    let mut index = 0;\n    while index < count {\n        index += 1;\n    }\n    count\n}\n"

    fun `test the invariants in a new file`() {
        open("sift/src/lib.rt", counting)
        launch("Create the invariants of 'count_above'")
        assertEquals(
            invariants + "\nfrom Rattle.sift.crate.given use count_above-given\n\n" +
                "abbrev pub count_above {𝓁} : count_above-given {𝓁, _}\ncount_above = record {\n  loop-x = λ now. ?;\n  loop-index = λ now. ?;\n}\n",
            written("sift/proofs/Invariants.antt"),
        )
    }

    fun `test the invariants after those that are there`() {
        val before = invariants + "\nfrom Rattle.sift.crate.given use other-given\nfrom Rattle.sift.specs use\n    above, below\n\n" +
            "abbrev pub other {𝓁} : other-given {𝓁, _}\nother = record {\n  loop-i = λ now. now.i ≡ 0;\n}\n"
        open("sift/src/lib.rt", "fn other() {}\n$counting", "sift/proofs/Invariants.antt" to before)
        launch("Create the invariants of 'count_above'")
        assertEquals(
            invariants + "\nfrom Rattle.sift.crate.given use other-given\nfrom Rattle.sift.specs use\n    above, below\nfrom Rattle.sift.crate.given use count_above-given\n\n" +
                "abbrev pub other {𝓁} : other-given {𝓁, _}\nother = record {\n  loop-i = λ now. now.i ≡ 0;\n}\n\n" +
                "abbrev pub count_above {𝓁} : count_above-given {𝓁, _}\ncount_above = record {\n  loop-x = λ now. ?;\n  loop-index = λ now. ?;\n}\n",
            written("sift/proofs/Invariants.antt"),
        )
    }

    fun `test the invariants of a labelled loop`() {
        open("sift/src/lib.rt", "fn sp<caret>in() {\n    'outer: loop {\n        break 'outer;\n    }\n}\n")
        launch("Create the invariants of 'spin'")
        assertTrue(written("sift/proofs/Invariants.antt").contains("  loop-outer = λ now. ?;\n"))
    }

    fun `test no invariants without a loop`() {
        open("sift/src/lib.rt", "pub fn ma<caret>x(x: u8) -> u8 { x }\n")
        none("Create the invariants")
    }

    fun `test no second invariants`() {
        open(
            "sift/src/lib.rt", counting,
            "sift/proofs/Invariants.antt" to invariants + "\nfrom Rattle.sift.crate.given use count_above-given\n\n" +
                "abbrev pub count_above {𝓁} : count_above-given {𝓁, _}\ncount_above = record {\n  loop-x = λ now. ?;\n}\n",
        )
        none("Create the invariants")
    }

    // Specs

    fun `test create a definition in the specs`() {
        myFixture.enableInspections(AnttUnresolvedImportInspection())
        val specs = "from Prim.Native.Nat use ℕ\n\nabbrev pub below : ℕ → ℕ\nbelow n = n\n"
        open("sift/src/lib.rt", "pub fn small(limit: u32) -> u32\n    ensures { result ≡ specs.ab<caret>ove limit }\n{ limit }\n", "sift/specs/Lib.antt" to specs)
        myFixture.launchAction(myFixture.getAllQuickFixes().single { it.text == "Create 'above' in specs/Lib.antt" })
        assertEquals(specs + "\nabbrev pub above : ?\nabove = ?\n", written("sift/specs/Lib.antt"))
        // And the name is found now.
        myFixture.checkHighlighting(true, false, false)
    }

    fun `test no definition to create for a module of the specs`() {
        myFixture.enableInspections(AnttUnresolvedImportInspection())
        open("sift/src/lib.rt", "pub fn small(limit: u32)\n    ensures { specs.li<caret>nux.request limit }\n{}\n", "sift/specs/Lib.antt" to "abbrev pub below : ℕ → ℕ\n")
        assertEmpty(myFixture.getAllQuickFixes().filter { it.text.startsWith("Create") })
    }
}
