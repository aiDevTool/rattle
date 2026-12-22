package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.antt.resolve.AnttResolveTestBase
import ai.dev.tools.rattle.psi.RtBindingPat
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.util.PsiTreeUtil

/** What a proof reads off the records that the build hands it: `now.count`, `known.args.limit`. */
class RtProofStateTest : AnttResolveTestBase() {
    private val build = "sift/BUILD.bazel" to "rattle_library(name = \"sift\")"

    private val head = "from Rattle.sift.crate.given use count-given\nuse Rattle.sift.crate.needs as needs\n"

    private fun invariants(body: String) = "sift/proofs/Invariants.antt" to head + "abbrev pub count : count-given\ncount = record {\n$body\n}"

    fun `test a variable at a loop`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32, readings: &[u32]) -> u32 {\n    let mut ⟪total = 0;\n    for x in readings { total += 1; }\n    total\n}",
        invariants("  loop-x = λ now. now.⟦total ≤ 9;"),
    )

    fun `test a parameter at a loop`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(⟪limit: u32, readings: &[u32]) -> u32 {\n    let mut total = 0;\n    for x in readings { total += 1; }\n    total\n}",
        invariants("  loop-x = λ now. now.total ≤ now.⟦limit;"),
    )

    fun `test a variable before what a reference points to`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32, ⟪readings: &[u32]) -> u32 {\n    let mut total = 0;\n    for x in readings { total += 1; }\n    total\n}",
        invariants("  loop-x = λ now. length now.⟦readings.now ≤ 9;"),
    )

    fun `test the word after a reference names nothing`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32, readings: &[u32]) -> u32 {\n    let mut total = 0;\n    for x in readings { total += 1; }\n    total\n}",
        invariants("  loop-x = λ now. length now.readings.⟦now ≤ 9;"),
    )

    fun `test what is left of a for loop`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32, readings: &[u32]) -> u32 {\n    let mut total = 0;\n    for ⟪x in readings { total += 1; }\n    total\n}",
        invariants("  loop-x = λ now. length now.⟦x-iterator ≤ 9;"),
    )

    fun `test an argument as it was at the call`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(⟪limit: u32, readings: &[u32]) -> u32 {\n    let mut total = 0;\n    for x in readings { total += 1; }\n    total\n}",
        invariants("  loop-x = λ now. now.args.⟦limit ≤ 9;"),
    )

    fun `test a variable inside the loop is not the loop's state`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32, readings: &[u32]) -> u32 {\n    let mut total = 0;\n    for x in readings { let inner = 1; total += inner; }\n    total\n}",
        invariants("  loop-x = λ now. now.⟦inner ≤ 9;"),
    )

    fun `test a field of what self points to`() = check(
        build,
        "sift/src/lib.rt" to "pub struct Tally { ⟪received: u32 }\nimpl Tally {\n    pub fn count(&mut self) {\n        while self.received < 9 { self.received += 1; }\n    }\n}",
        "sift/proofs/Invariants.antt" to "from Rattle.sift.crate.given use impl-Tally-count-given\n" +
            "abbrev pub counted : impl-Tally-count-given\ncounted = record { loop-self = λ now. now.self.old.⟦received ≤ 9 }",
    )

    fun `test self at a loop`() = check(
        build,
        "sift/src/lib.rt" to "pub struct Tally { received: u32 }\nimpl Tally {\n    pub fn count(⟪&mut self) {\n        while self.received < 9 { self.received += 1; }\n    }\n}",
        "sift/proofs/Invariants.antt" to "from Rattle.sift.crate.given use impl-Tally-count-given\n" +
            "abbrev pub counted : impl-Tally-count-given\ncounted = record { loop-self = λ now. now.⟦self.old.received ≤ 9 }",
    )

    fun `test a goal's argument`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(⟪limit: u32) -> u32 { limit }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\npub count : needs.count-needs\ncount = record { returns = λ known. known.args.⟦limit }",
    )

    fun `test a goal's loop and its prove`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32) -> u32 {\n    let mut i = 0;\n    ⟪while i < limit { i += 1; }\n    i\n}",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\npub count : needs.count-needs\ncount = record { returns = λ known. known.⟦loop-i }",
    )

    private val loopCode = "pub fn count(limit: u32) -> u32 {\n    let mut ⟪i = 0;\n    while i < limit { i += 1; }\n    i\n}"

    private fun answer(body: String) =
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\npub count-kept : needs.count-loop-i-preserved-goal\n$body"

    fun `test a parameter of an answer is the record`() = check(build, "sift/src/lib.rt" to loopCode, answer("count-kept g it = it.⟦i"))

    fun `test another name for a loop's state`() =
        check(build, "sift/src/lib.rt" to loopCode, answer("count-kept g it =\n    let now = it.loop-i in\n    now.⟦i"))

    fun `test a loop's state without another name`() = check(build, "sift/src/lib.rt" to loopCode, answer("count-kept g it = it.loop-i.⟦i"))

    fun `test the invariant of a loop's state`() = check(
        build,
        "sift/src/lib.rt" to loopCode.replace("⟪", ""),
        "sift/proofs/Invariants.antt" to "from Rattle.sift.crate.given use count-given\nabbrev pub count : count-given\ncount = record { ⟪loop-i = λ now. now.i ≤ 9; loop-i-measure = λ now. 9 - now.i }",
        answer("count-kept g it =\n    let now = it.loop-i in\n    now.⟦invariant"),
    )

    fun `test a let of something else is no state`() = check(
        build,
        "sift/src/lib.rt" to loopCode.replace("⟪", ""),
        answer("count-kept g it =\n    let now = it.requires in\n    now.⟦i"),
    )

    fun `test a step of the build's own is left alone`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32) -> u32 { if limit < 2 { 1 } else { limit } }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\npub count : needs.count-needs\ncount = record { returns = λ known. known.⟦if-limit.branch }",
    )

    fun `test a variable of AnTT's own is no record`() = check(
        build,
        "sift/src/lib.rt" to "pub fn count(limit: u32) -> u32 { limit }",
        "sift/proofs/Lib.antt" to "use Rattle.sift.crate.needs as needs\npub count : needs.count-needs\ncount = record { returns = λ known. let pair = known in pair.⟦limit }",
    )

    fun `test renaming a variable rewrites the invariant`() {
        myFixture.addFileToProject(build.first, build.second)
        val (path, text) = invariants("  loop-x = λ now. now.total + length now.x-iterator ≤ now.limit;")
        myFixture.addFileToProject(path, text)
        val file = myFixture.addFileToProject(
            "sift/src/lib.rt",
            "pub fn count(limit: u32, readings: &[u32]) -> u32 {\n    let mut total = 0;\n    for x in readings { total += 1; }\n    total\n}",
        )
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val total = PsiTreeUtil.findChildrenOfType(file, RtBindingPat::class.java).first { it.name == "total" }
        myFixture.renameElement(total, "sum")
        val proofs = FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path))!!.text
        assertTrue(proofs, "loop-x = λ now. now.sum + length now.x-iterator ≤ now.limit;" in proofs)
        assertTrue(file.text, "let mut sum = 0;" in file.text && "sum += 1" in file.text)
    }
}
