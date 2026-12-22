package ai.dev.tools.rattle.tools

import junit.framework.TestCase

/** The compiler's report, in the form that `compiler/cli/src/render.rt` and the prover's `answers.rt` write it. */
class RattleOutputTest : TestCase() {
    companion object {
        val REPORT = """
            INFO: Analyzed target //sift:sift.dev (0 packages loaded, 0 targets configured).
            error: `find` has goals that its tactic doesn't prove
             --> sift/src/lib.rt:9:1
              |
            9 | pub fn find(items: &[u32], key: u32) -> Option<usize>
              | ^
                given find : find-given
                  -- each loop's invariant is ⊤ until Invariants.antt gives these
                  args : { items : RefValue (List ℕ); key : ℕ; }
                  loop-i : { i : ℕ; invariant : ⊤; }
                goal in_bounds-items, line 13 : known.loop-i.i < length known.args.items.now
                  -- the goal does not follow from what it read
                  if-items : { is : get_elem? items.now i ≡ Some key; branch :
                    inl way ↦ {
                      found : ⊤
                    }
                  -- no longer known: loop-i
                goal returns-clause-miss, line 18 : (i : ℕ) → get_elem? items.now i ≢ Some key
                give those in proofs/Invariants.antt, like this:
                  from RattleGenerated.Prelude use ThisTarget
                  mod invariants ⦃this_target : ThisTarget⦄ where
                  from Rattle.sift.crate.given use find-given
                  abbrev pub find {𝓁} : find-given {𝓁, _}
                  find = record { loop-i = ..; }
                if a goal is false, fix the code, its contract or an invariant
                otherwise answer each goal in proofs/, like this:
                  from Rattle.sift.crate.needs use
                    find-in_bounds-items-goal
                  pub find-in_bounds-items {𝓁} : find-in_bounds-items-goal {𝓁}
                  find-in_bounds-items known = grind_qf

            error: this is assigned while it is borrowed
              --> sift/src/lib.rt:14:5
               |
            14 |     *byte = 0;
               |     ^^^^^^^^^
            note: the borrow is at sift/src/lib.rt:13:28
               |
            13 |     let _rest = vec![Reads(&*byte)].into_iter();
               |                            ^^^^^^
            note: you may mean `std::vec::Vec`

            error: `core` has a tuple or `!`, so its proof needs `core`

            error: `small` has goals that proofs/ doesn't answer
             --> sift/src/lib.rt:3:1
              |
            3 | pub fn small(items: &[u32], limit: u32) -> Vec<u32>
              | ^
                goal returns : ⟦result ≡ specs.below limit items.now⟧
                answer each goal in proofs/, like this:
                  pub small-returns {𝓁} : small-returns-goal {𝓁}
                  small-returns known = grind_qf

            found 4 errors
        """.trimIndent()
    }

    fun testErrorsAndTheirPlaces() {
        val found = RattleOutput.parse(REPORT)
        assertEquals(4, found.size)
        val borrow = found[1]
        assertEquals("this is assigned while it is borrowed", borrow.message)
        assertEquals(RattleOutput.Place("sift/src/lib.rt", 14, 5), borrow.place)
        assertEquals(9, borrow.width)
        assertEquals(listOf(RattleOutput.Note("the borrow is", RattleOutput.Place("sift/src/lib.rt", 13, 28))), borrow.notes)
        assertEquals(listOf("note: you may mean `std::vec::Vec`"), borrow.details)
        assertNull(borrow.goals)
        assertNull(found[2].place)
        assertEquals("`core` has a tuple or `!`, so its proof needs `core`", found[2].message)
    }

    fun testGoalsWithWhatEachKnows() {
        val report = RattleOutput.parse(REPORT)[0].goals!!
        assertEquals("find", report.function)
        assertTrue(report.tacticFailed)
        assertEquals(listOf("find : find-given"), report.givens)
        assertEquals(listOf("in_bounds-items", "returns-clause-miss"), report.goals.map { it.name })
        val first = report.goals[0]
        assertEquals(13, first.line)
        assertEquals("known.loop-i.i < length known.args.items.now", first.claim)
        assertEquals(listOf("args", "loop-i"), first.known.map { it.name })
        assertEquals("loop-i : { i : ℕ; invariant : ⊤; }", first.known[1].text)
        assertEquals(listOf("the goal does not follow from what it read"), first.hints)
        // The second goal has lost the loop's entry and gained the branch, with the lines of its ways.
        val second = report.goals[1]
        assertEquals(listOf("args", "if-items"), second.known.map { it.name })
        assertEquals("if-items : { is : get_elem? items.now i ≡ Some key; branch :\n  inl way ↦ {\n    found : ⊤\n  }", second.known[1].text)
        assertEquals(
            listOf("each loop's invariant is ⊤ until Invariants.antt gives these", "if a goal is false, fix the code, its contract or an invariant"),
            report.notes,
        )
    }

    fun testWhatToPaste() {
        val report = RattleOutput.parse(REPORT)[0].goals!!
        assertEquals(2, report.pastes.size)
        val invariants = report.pastes[0]
        assertEquals("proofs/Invariants.antt", invariants.path)
        assertTrue(invariants.text.endsWith("find = record { loop-i = ..; }\n"))
        val answer = report.pastes[1]
        assertEquals("otherwise answer each goal in proofs/, like this:", answer.title)
        assertEquals("proofs/Lib.antt", answer.path)
        val (head, imports, text) = RattleGoalsWindow.split(answer.text)
        assertEquals("", head)
        assertEquals(listOf("from Rattle.sift.crate.needs use\n  find-in_bounds-items-goal"), imports)
        assertEquals("pub find-in_bounds-items {𝓁} : find-in_bounds-items-goal {𝓁}\nfind-in_bounds-items known = grind_qf\n", text)
        val (start, given, record) = RattleGoalsWindow.split(invariants.text)
        assertEquals("from RattleGenerated.Prelude use ThisTarget\nmod invariants ⦃this_target : ThisTarget⦄ where\n", start)
        assertEquals(listOf("from Rattle.sift.crate.given use find-given"), given)
        assertEquals("abbrev pub find {𝓁} : find-given {𝓁, _}\nfind = record { loop-i = ..; }\n", record)
    }

    fun testUnansweredGoalWithoutLine() {
        val report = RattleOutput.parse(REPORT)[3].goals!!
        assertFalse(report.tacticFailed)
        assertEquals("small", report.function)
        assertNull(report.goals.single().line)
        assertEquals("⟦result ≡ specs.below limit items.now⟧", report.goals.single().claim)
    }

    fun testColorsAndWindowsLineEnds() {
        val text = "\u001B[31merror: expected `:`\u001B[0m\r\n --> syntax.rt:6:18\r\n  |\r\n6 | struct Point { x u8 }\r\n  |                  ^^\r\n\r\nfound 1 error\r\n"
        val found = RattleOutput.parse(text).single()
        assertEquals("expected `:`", found.message)
        assertEquals(RattleOutput.Place("syntax.rt", 6, 18), found.place)
        assertEquals(2, found.width)
    }

    fun testPlaceInALine() {
        val (place, range) = RattleOutput.placeIn("  --> guesses.rt:14:5")!!
        assertEquals(RattleOutput.Place("guesses.rt", 14, 5), place)
        assertEquals("guesses.rt:14:5", "  --> guesses.rt:14:5".substring(range))
        val line = "note: the borrow is at read_at_drop.rt:13:28"
        assertEquals("read_at_drop.rt:13:28", line.substring(RattleOutput.placeIn(line)!!.second))
        assertNull(RattleOutput.placeIn("14 |     give::<T, _>(1);"))
    }

    fun testOffsetCountsCharacters() {
        val text = "a\n𝓁 ≡ x\n"
        assertEquals(2, RattlePlaces.offset(text, 2, 1))
        // `𝓁` is one character of two UTF-16 units.
        assertEquals(5, RattlePlaces.offset(text, 2, 3))
        assertEquals(text.length, RattlePlaces.offset(text, 9, 1))
    }
}
