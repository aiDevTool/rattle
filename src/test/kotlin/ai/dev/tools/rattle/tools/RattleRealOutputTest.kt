package ai.dev.tools.rattle.tools

import junit.framework.TestCase

/**
 * Reports that the compiler itself wrote, read back. The files under `rattle-output/` are the standard
 * error of the bootstrap's second stage, run on 2026-12-23 under `qemu-system-x86_64`: `e1`..`e4` from
 * `rattle build --unproved`, the others from `rattle theorem` on a crate above `core`.
 */
class RattleRealOutputTest : TestCase() {
    private fun report(name: String): List<RattleOutput.Diagnostic> =
        RattleOutput.parse(javaClass.getResourceAsStream("/rattle-output/$name.err")!!.use { String(it.readBytes(), Charsets.UTF_8) })

    fun testTypeAndNameErrors() {
        val found = report("e1")
        assertEquals(
            listOf("expected `u32`, found `&str`", "nothing named `duble` is in scope", "nothing named `missing` is in scope"),
            found.map { it.message },
        )
        assertEquals(RattleOutput.Place("err/e1.rt", 8, 21), found[0].place)
        assertEquals(7, found[0].width)
        // A line of two digits widens the margin, and so the arrow's indent.
        assertEquals(RattleOutput.Place("err/e1.rt", 10, 35), found[2].place)
        assertEquals(7, found[2].width)
        assertTrue(found.all { it.notes.isEmpty() && it.details.isEmpty() && it.goals == null && it.pastes.isEmpty() })
    }

    fun testBorrowAndMoveWithTheirNotes() {
        val (borrow, move) = report("e2")
        assertEquals("this is assigned while it is borrowed", borrow.message)
        assertEquals(RattleOutput.Place("err/e2.rt", 8, 5), borrow.place)
        assertEquals(8, borrow.width)
        assertEquals(listOf(RattleOutput.Note("the borrow is", RattleOutput.Place("err/e2.rt", 7, 27))), borrow.notes)
        assertEquals("this value may have been moved", move.message)
        assertEquals(RattleOutput.Place("err/e2.rt", 12, 20), move.place)
        assertEquals(listOf(RattleOutput.Note("the move is", RattleOutput.Place("err/e2.rt", 11, 17))), move.notes)
    }

    fun testAnErrorInAMacroIsAtItsTextAndNotesTheCall() {
        val found = report("e3")
        assertEquals(2, found.size)
        for ((error, line) in found.zip(listOf(8 to 13, 9 to 19))) {
            assertEquals("nothing named `nothing_here` is in scope", error.message)
            assertEquals(RattleOutput.Place("err/e3.rt", 4, 25), error.place)
            assertEquals(12, error.width)
            assertEquals(listOf(RattleOutput.Note("in the macro call", RattleOutput.Place("err/e3.rt", line.first, line.second))), error.notes)
        }
    }

    fun testSyntaxError() {
        val error = report("e4").single()
        assertEquals("expected an expression", error.message)
        assertEquals(RattleOutput.Place("err/e4.rt", 4, 18), error.place)
        assertEquals(1, error.width)
    }

    fun testOneGoalAndTheDefaultTactic() {
        val error = report("halve").single()
        assertEquals(RattleOutput.Place("/job/goals/halve.rt", 1, 1), error.place)
        val goals = error.goals!!
        assertEquals("f", goals.function)
        assertFalse(goals.tacticFailed)
        val goal = goals.goals.single()
        assertEquals("overflow_add-result", goal.name)
        assertEquals(1, goal.line)
        assertEquals("((args.a / 2) + 1) < (2 ^ 8)", goal.claim)
        assertEquals(listOf("this-call", "args", "ranges"), goal.known.map { it.name })
        assertEquals("ranges : { a : args.a < (2 ^ 8); }", goal.known[2].text)
        // The line for the default tactic is to be pasted too, and is no note.
        assertEquals(emptyList<String>(), goals.notes)
        assertEquals(
            listOf("to have the default tactic try every goal, put this line in proofs/Lib.antt:", "or answer each goal in proofs/, like this:"),
            goals.pastes.map { it.title },
        )
        assertEquals("pub from Rattle.core.specs.Lemmas.Auto use auto as default_tactic\n", goals.pastes[0].text)
        assertEquals("proofs/Lib.antt", goals.pastes[0].path)
        val (head, imports, text) = RattleGoalsWindow.split(goals.pastes[1].text)
        assertEquals("from RattleGenerated.Prelude use ThisTarget\nmod proofs ⦃this_target : ThisTarget⦄ where\n", head)
        assertEquals(listOf("from Rattle.app.crate.needs use f-overflow_add-result-goal"), imports)
        assertEquals(
            "pub f-overflow_add-result {𝓁} : f-overflow_add-result-goal {𝓁}\n" +
                "-- A tactic sees inside an `unfoldable` spec only with the line `unfolding NAME` here.\n" +
                "f-overflow_add-result known = grind_qf\n",
            text,
        )
        val (_, tactic, nothing) = RattleGoalsWindow.split(goals.pastes[0].text)
        assertEquals(listOf("pub from Rattle.core.specs.Lemmas.Auto use auto as default_tactic"), tactic)
        assertEquals("\n", nothing)
    }

    fun testALoopsGivensAndItsGoals() {
        val (g, f) = report("both")
        val loop = g.goals!!
        assertEquals("g", loop.function)
        assertEquals(listOf("loop-a : g-loop-a → Type κ", "loop-a-measure : g-loop-a-measure → ℕ"), loop.givens)
        assertEquals(listOf("loop-a-init", "loop-a-preserved", "loop-a-smaller"), loop.goals.map { it.name })
        assertEquals(listOf(7, 7, 7), loop.goals.map { it.line })
        assertEquals(listOf("this-call", "args", "ranges"), loop.goals[0].known.map { it.name })
        assertEquals(listOf("this-call", "args", "ranges", "loop-a", "loop-a-test"), loop.goals[1].known.map { it.name })
        assertEquals(2, loop.notes.size)
        assertTrue(loop.notes[0].startsWith("g-loop-a is { this-call : ThisCall;"))
        assertEquals(
            listOf("proofs/Invariants.antt", "proofs/Lib.antt", "proofs/Lib.antt"),
            loop.pastes.map { it.path },
        )
        assertTrue(loop.pastes[0].text.endsWith("g = record { loop-a = ..; loop-a-measure = ..; }\n"))
        assertEquals("f", f.goals!!.function)
        assertEquals(2, f.goals!!.goals.single().line)
    }

    fun testFactsComeAndGoBetweenGoals() {
        val (find, sum) = report("find")
        val first = find.goals!!
        assertEquals(listOf("in_bounds-items", "overflow_add-i"), first.goals.map { it.name })
        assertEquals("loop-i.i < (length args.items.now)", first.goals[0].claim)
        assertEquals("loop-i-test", first.goals[0].known.last().name)
        assertTrue(first.goals[1].known.map { it.name }.containsAll(listOf("element-items", "ranges-items", "if-items-key")))
        assertEquals(listOf("a `usize` may have 32 bits here, unless the crate has #![targets(\"x86_64-linux\")]"), first.goals[1].hints)
        assertTrue("each loop's invariant is ⊤ until Invariants.antt gives these" in first.notes)

        assertEquals(RattleOutput.Place("/job/goals/find.rt", 12, 1), sum.place)
        val second = sum.goals!!
        val (overflow, returns) = second.goals
        assertEquals(17, overflow.line)
        assertTrue(overflow.known.map { it.name }.containsAll(listOf("in-Some", "ranges-item")))
        // "no longer known: in-Some, ranges-item" takes both back, and the other branch adds its own.
        assertEquals("⟦result ≡ 0⟧ where result = loop-item.total", returns.claim)
        assertEquals(19, returns.line)
        val later = returns.known.map { it.name }
        assertFalse("in-Some" in later || "ranges-item" in later)
        assertTrue(later.containsAll(listOf("next", "in-None", "drop-item-iterator")))
        assertEquals("drop-item-iterator : ⟦dropped self⟧ where self = borrow-next.new", returns.known.last().text)
    }

    fun testAnErrorWithNoGoalsOffersAPasteToo() {
        val (goals, size) = report("down")
        assertEquals(listOf("overflow_sub-n", "f-smaller"), goals.goals!!.goals.map { it.name })
        assertEquals("`f` is recursive and has to end, so it needs a size", size.message)
        assertNull(size.goals)
        assertEquals(listOf("it may call itself", "a size is a ℕ, from its generics and arguments, that falls at each such call"), size.details.take(2))
        val paste = size.pastes.single()
        assertEquals("define it in proofs/Invariants.antt, like this:", paste.title)
        assertEquals("proofs/Invariants.antt", paste.path)
        val (head, imports, text) = RattleGoalsWindow.split(paste.text)
        assertEquals("from RattleGenerated.Prelude use ThisTarget\nmod invariants ⦃this_target : ThisTarget⦄ where\n", head)
        assertEquals(listOf("use Rattle.app.crate.given as given"), imports)
        assertEquals("abbrev pub f-size {m 𝓁} : given.f-size-type {m, 𝓁}\nf-size T it n = ..\n", text)
    }

    fun testAdviceWithNothingToPaste() {
        val (mark, io) = report("marks")
        val goals = mark.goals!!
        assertEquals("is_wall", goals.function)
        assertEquals("eq-allowed", goals.goals.single().name)
        assertTrue(goals.pastes.isEmpty())
        assertEquals(
            listOf(
                "the contract of the derived `Cell::eq` lets it panic",
                "so goal eq-allowed is false, unless that code is never reached",
                "to rule that out, mark `Cell` `#[total]`, or start the crate with `#![total(derives)]`",
                "to let `is_wall` do that too, remove its `#[never_panics]`",
            ),
            goals.notes,
        )
        assertEquals("the function around this uses `app::io`, which may do any IO", io.message)
        assertEquals(RattleOutput.Place("/job/goals/marks.rt", 10, 14), io.place)
        assertEquals(4, io.width)
        assertEquals(listOf("mark the function `#[unconfined]`"), io.details)
        assertNull(io.goals)
    }

    fun testEveryPlaceIsALinkInTheConsole() {
        for (name in listOf("e1", "e2", "e3", "e4", "halve", "both", "find", "down", "marks")) {
            val text = javaClass.getResourceAsStream("/rattle-output/$name.err")!!.use { String(it.readBytes(), Charsets.UTF_8) }
            for (line in text.lines().filter { it.trimStart().startsWith("--> ") || (it.startsWith("note: ") && " at " in it) }) {
                val (place, range) = RattleOutput.placeIn(line) ?: error("no place in: $line")
                assertEquals("${place.path}:${place.line}:${place.column}", line.substring(range))
            }
        }
    }
}
