package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.antt.editor.AnttIndents
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** Where Enter puts the caret in AnTT. */
class AnttEnterTest : BasePlatformTestCase() {
    private fun enter(before: String, after: String) {
        myFixture.configureByText("A.antt", before)
        myFixture.type('\n')
        myFixture.checkResult(after)
    }

    fun `test after a signature's colon`() = enter("twice :<caret>", "twice :\n    <caret>")

    fun `test after a definition's equals`() = enter("twice n =<caret>", "twice n =\n    <caret>")

    fun `test after where`() = enter("data Flow : Type 0 where<caret>", "data Flow : Type 0 where\n  <caret>")

    fun `test after a member`() = enter(
        "data Flow : Type 0 where\n  stop : Flow<caret>",
        "data Flow : Type 0 where\n  stop : Flow\n  <caret>",
    )

    fun `test after a complete line`() = enter("twice : ℕ → ℕ<caret>", "twice : ℕ → ℕ\n<caret>")

    fun `test after a module's where`() = enter(
        "mod _ {A : Type 0} where<caret>",
        "mod _ {A : Type 0} where\n  <caret>",
    )

    fun `test in a nested block`() = enter(
        "mod a where\n  record Pair : Type 0 where<caret>",
        "mod a where\n  record Pair : Type 0 where\n    <caret>",
    )

    fun `test after a nested definition's equals`() = enter(
        "mod a where\n  twice n =<caret>",
        "mod a where\n  twice n =\n      <caret>",
    )

    fun `test after a let's equals`() = enter("f =\n    let step =<caret>", "f =\n    let step =\n      <caret>")

    fun `test after an open bracket`() = enter("f = g (<caret>", "f = g (\n  <caret>")

    fun `test after a lambda's dot`() = enter("f = λ x y.<caret>", "f = λ x y.\n  <caret>")

    fun `test after do`() = enter("e = do<caret>", "e = do\n  <caret>")

    fun `test after a case's arrow`() = enter("  | zero ↦<caret>", "  | zero ↦\n      <caret>")

    fun `test after a case's bracket`() = enter("  | suc n ↦ lift (<caret>", "  | suc n ↦ lift (\n      <caret>")

    fun `test after an import's use`() = enter("from native.List use<caret>", "from native.List use\n    <caret>")

    fun `test after an open list`() = enter("xs = [<caret>", "xs = [\n  <caret>")

    fun `test a comment after the sign does not hide it`() = enter(
        "twice n = -- doubles<caret>",
        "twice n = -- doubles\n    <caret>",
    )

    fun `test a sign in a comment is not a sign`() = enter("-- twice n =<caret>", "-- twice n =\n<caret>")

    fun `test a sign in a text is not a sign`() = enter("name = \"a =\"<caret>", "name = \"a =\"\n<caret>")

    fun `test a blank line between`() = enter("mod a where\n<caret>", "mod a where\n\n  <caret>")

    fun `test after a header of several lines`() = enter(
        "mod _ {A : Type 0}\n    (f : A → A) where<caret>",
        "mod _ {A : Type 0}\n    (f : A → A) where\n  <caret>",
    )

    fun `test after a nested header of several lines`() = enter(
        "mod a where\n  record Pair\n      (A : Type 0) : Type 0 where<caret>",
        "mod a where\n  record Pair\n      (A : Type 0) : Type 0 where\n    <caret>",
    )

    fun `test a block four columns in is not a header's end`() = enter(
        "f =\n    g where<caret>",
        "f =\n    g where\n      <caret>",
    )

    fun `test a line is broken in the middle`() = enter("twice n =<caret> n + n", "twice n =\n    <caret>n + n")

    fun `test the first line`() = enter("<caret>twice", "\n<caret>twice")

    fun `test an equals inside a name is not the sign`() = enter("lemma : a ≡ b<caret>", "lemma : a ≡ b\n<caret>")

    fun `test how far the next line goes`() {
        assertEquals(4, AnttIndents.after("f x ="))
        assertEquals(4, AnttIndents.after("  f {ℓ} :"))
        assertEquals(2, AnttIndents.after("  let x ="))
        assertEquals(2, AnttIndents.after("record R where"))
        assertEquals(2, AnttIndents.after("f = λ x."))
        assertEquals(4, AnttIndents.after("| j = 0 ↦ m."))
        assertEquals(0, AnttIndents.after("f x = x"))
        assertEquals(0, AnttIndents.after(""))
        assertEquals(0, AnttIndents.after("   "))
        assertEquals(3, AnttIndents.of("   x"))
        assertEquals(0, AnttIndents.of(""))
    }

    /** What share of the corpus's lines begin where Enter would have put them. */
    fun `test the corpus is written so`() {
        val files = Corpus.anttFiles.filterIndexed { index, _ -> index % 20 == 0 }
        if (files.isEmpty()) return println("No corpus: skipped")
        var openers = 0
        var right = 0
        val wrong = HashMap<String, Int>()
        for (file in files) {
            val lines = file.readLines().filter { it.isNotBlank() && !it.trimStart().startsWith("--") }
            for (index in 1 until lines.size) {
                val above = lines[index - 1]
                if (AnttIndents.after(above) == 0) continue
                openers++
                if (AnttIndents.of(lines[index]) == AnttIndents.below(index - 1) { lines[it] }) right++
                else wrong.merge(above.trim().substringAfterLast(' ').takeLast(6), 1, Int::plus)
            }
        }
        println("AnTT Enter: ${files.size} files, $right of $openers lines after an opener begin where Enter puts them")
        for ((key, count) in wrong.entries.sortedByDescending { it.value }.take(12)) println("  $count × $key")
        assertTrue("$right of $openers", right * 100 >= openers * 90)
    }
}
