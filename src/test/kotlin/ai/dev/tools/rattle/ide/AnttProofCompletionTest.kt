package ai.dev.tools.rattle.ide

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What is offered after the dot of a record that the build hands a proof. */
class AnttProofCompletionTest : BasePlatformTestCase() {
    private val code = """
        pub struct Tally { received: u32 }
        pub fn count(limit: u32, readings: &[u32], tally: &mut Tally) -> u32 {
            let mut total = 0;
            for x in readings { let inner = 1; total += inner; }
            total
        }
    """.trimIndent()

    private fun variants(field: String): List<String> {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.addFileToProject("sift/src/lib.rt", code)
        val file = myFixture.addFileToProject(
            "sift/proofs/Invariants.antt",
            "from Rattle.sift.crate.given use count-given\nabbrev pub count : count-given\ncount = record {\n  $field\n}",
        )
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return myFixture.completeBasic().orEmpty().map { it.lookupString }.sorted()
    }

    fun `test the variables at a loop`() =
        assertEquals(listOf("args", "limit", "readings", "tally", "total", "x"), variants("loop-x = λ now. now.<caret>"))

    fun `test the arguments`() = assertEquals(listOf("limit", "readings", "tally"), variants("loop-x = λ now. now.args.<caret>"))

    fun `test the words of a reference and the fields behind them`() {
        assertEquals(listOf("now"), variants("loop-x = λ now. now.readings.<caret>"))
    }

    fun `test the fields of what a reference points to`() =
        assertEquals(listOf("received"), variants("loop-x = λ now. now.tally.old.<caret>"))
}
