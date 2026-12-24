package ai.dev.tools.rattle.tools

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** What a check said is shown in the code, and what it offers is pasted into the crate's proofs. */
class RattleGoalsTest : BasePlatformTestCase() {
    private val code = """
        // The crate.

        pub fn small(items: &[u32], limit: u32) -> Vec<u32>
            ensures { result ≡ specs.below limit items.now }
        {
            Vec::new()
        }

        pub fn find(items: &[u32], key: u32) -> Option<usize> {
            let mut i = 0;
            let mut byte = 0;
            while i < items.len() {
                if items[i] == key { return Some(i); }
            *byte = 0;
                i += 1;
            }

            None
        }
    """.trimIndent()

    private fun report() {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.configureFromTempProjectFile(myFixture.addFileToProject("sift/src/lib.rt", code).virtualFile.path.removePrefix("/src/"))
        RattleGoals.of(project).report("Check //sift", "/nowhere", RattleOutput.parse(RattleOutputTest.REPORT), 1)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    fun testOutputFromAFile() {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.addFileToProject("sift/src/lib.rt", code)
        val output = myFixture.addFileToProject("out/check.log", RattleOutputTest.REPORT).virtualFile
        RattleReadOutputAction.read(project, output)
        val report = RattleGoals.of(project).current!!
        assertEquals("check.log", report.title)
        assertEquals(1, report.exitCode)
        assertEquals(RattleOutput.parse(RattleOutputTest.REPORT).map { it.message }, report.diagnostics.map { it.message })
        RattleGoals.of(project).clear()
    }

    fun testMarksInTheCode() {
        report()
        val found = myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.description to it.text }
        assertContainsElements(
            found,
            "`find` has goals that its tactic doesn't prove" to "pub fn find(items: &[u32], key: u32) -> Option<usize> {",
            "Open goal in_bounds-items : known.loop-i.i < length known.args.items.now" to "if items[i] == key { return Some(i); }",
            "Open goal returns-clause-miss : (i : ℕ) → get_elem? items.now i ≢ Some key" to "None",
            "this is assigned while it is borrowed" to "*byte = 0",
            "`small` has goals that proofs/ doesn't answer" to "pub fn small(items: &[u32], limit: u32) -> Vec<u32>",
        )
    }

    fun testMarksGoWhenTheFileChanges() {
        report()
        myFixture.type("\n")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR).filter { "goal" in it.description.orEmpty() })
    }

    fun testRowsOfTheWindow() {
        report()
        val rows = RattleGoalsWindow.rows(RattleGoals.of(project).current!!)
        assertEquals(listOf("find", "this is assigned while it is borrowed", "`core` has a tuple or `!`, so its proof needs `core`", "small"), rows.map { it.first.text })
        val (function, children) = rows[0]
        assertEquals("given find : find-given", function.detail.lines().first())
        assertEquals(
            listOf("in_bounds-items", "returns-clause-miss", "give those in proofs/Invariants.antt, like this", "otherwise answer each goal in proofs/, like this"),
            children.map { it.text },
        )
        val goal = children[0] as RattleGoalsWindow.GoalRow
        assertEquals(RattleOutput.Place("sift/src/lib.rt", 13, 1), goal.place)
        assertEquals(
            """
            goal in_bounds-items : known.loop-i.i < length known.args.items.now
              -- the goal does not follow from what it read

            known:
              args : { items : RefValue (List ℕ); key : ℕ; }
              loop-i : { i : ℕ; invariant : ⊤; }

            """.trimIndent(),
            goal.detail,
        )
    }

    fun testPasteIntoANewFileAndAnOldOne() {
        report()
        myFixture.addFileToProject(
            "sift/proofs/Lib.antt",
            "from RattleGenerated.Prelude use ThisTarget\nmod proofs ⦃this_target : ThisTarget⦄ where\n\nfrom std.Path use sym\n\npub lemma : ⊤\nlemma = tt\n",
        )
        val children = RattleGoalsWindow.rows(RattleGoals.of(project).current!!)[0].second
        for (row in children.filterIsInstance<RattleGoalsWindow.PasteRow>()) RattleGoalsWindow.paste(project, "/nowhere", row)
        assertEquals(
            """
            from RattleGenerated.Prelude use ThisTarget
            mod invariants ⦃this_target : ThisTarget⦄ where

            from Rattle.sift.crate.given use find-given

            abbrev pub find {𝓁} : find-given {𝓁, _}
            find = record { loop-i = ..; }

            """.trimIndent(),
            String(myFixture.findFileInTempDir("sift/proofs/Invariants.antt").contentsToByteArray(), Charsets.UTF_8),
        )
        assertEquals(
            """
            from RattleGenerated.Prelude use ThisTarget
            mod proofs ⦃this_target : ThisTarget⦄ where

            from std.Path use sym
            from Rattle.sift.crate.needs use
              find-in_bounds-items-goal

            pub lemma : ⊤
            lemma = tt

            pub find-in_bounds-items {𝓁} : find-in_bounds-items-goal {𝓁}
            find-in_bounds-items known = grind_qf

            """.trimIndent(),
            String(myFixture.findFileInTempDir("sift/proofs/Lib.antt").contentsToByteArray(), Charsets.UTF_8),
        )
    }

    fun testLinksInTheConsole() {
        report()
        val filter = RattleConsoleFilter(project, null)
        val line = "  --> sift/src/lib.rt:14:5\n"
        val result = filter.applyFilter(line, 100 + line.length)!!
        val item = result.resultItems.single()
        assertEquals(100 + line.indexOf("sift"), item.highlightStartOffset)
        assertEquals(100 + line.length - 1, item.highlightEndOffset)
        assertNotNull(item.hyperlinkInfo)
        assertNull(filter.applyFilter("14 |     *byte = 0;\n", 20))
        assertNull(filter.applyFilter("  --> elsewhere/none.rt:1:1\n", 30))
    }
}

/** The steps that the last check printed are offered where a proof reads what a goal knows. */
class RattleKnownFactsTest : BasePlatformTestCase() {
    fun testFieldsOfAPrintedRecord() {
        assertEquals(
            listOf("result" to "ℕ", "ensures" to "{ value : ⟦word result ≡ twin.eval self.now⟧; other : (a ; b) }", "range" to "eval.result < (2 ^ 64)"),
            RattleKnownFacts.fields("{ result : ℕ; ensures : { value : ⟦word result ≡ twin.eval self.now⟧; other : (a ; b) }; range : eval.result < (2 ^ 64); }"),
        )
        assertEquals(listOf("is" to "get_elem? items.now i ≡ Some key", "branch" to ""), RattleKnownFacts.fields("{ is : get_elem? items.now i ≡ Some key; branch :\n  inl way ↦ {\n    found : ⊤\n  }"))
        assertEquals(emptyList<Pair<String, String>>(), RattleKnownFacts.fields("⊤"))
    }

    private fun variants(text: String): List<String> {
        myFixture.addFileToProject("sift/BUILD.bazel", "rattle_library(name = \"sift\")")
        myFixture.addFileToProject("sift/src/lib.rt", "pub fn small(items: &[u32], limit: u32) {}\npub fn find(items: &[u32], key: u32) -> Option<usize> { None }\n")
        RattleGoals.of(project).report("Check //sift", "/nowhere", RattleOutput.parse(RattleOutputTest.REPORT), 1)
        val file = myFixture.addFileToProject("sift/proofs/Lib.antt", "use Rattle.sift.crate.needs as needs\npub find-miss : needs.find-returns-clause-miss-goal\n$text\n")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        return myFixture.completeBasic().orEmpty().map { it.lookupString }.sorted()
    }

    fun testStepsAfterKnown() =
        assertEquals(listOf("args", "if-items", "items", "key", "loop-i"), variants("find-miss known = known.<caret>"))

    fun testFieldsOfAStep() = assertEquals(listOf("i", "invariant"), variants("find-miss known = known.loop-i.<caret>"))

    fun testTheCodesOwnNamesComeFirst() = assertEquals(listOf("items", "key"), variants("find-miss known = known.args.<caret>"))
}
