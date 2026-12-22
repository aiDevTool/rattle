package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.intentions.AddArmBracesIntention
import ai.dev.tools.rattle.ide.intentions.AddDeriveDropIntention
import ai.dev.tools.rattle.ide.intentions.AddEnsuresIntention
import ai.dev.tools.rattle.ide.intentions.AddRemainingArmsIntention
import ai.dev.tools.rattle.ide.intentions.AddRequiresIntention
import ai.dev.tools.rattle.ide.intentions.ChopListIntention
import ai.dev.tools.rattle.ide.intentions.DeMorganIntention
import ai.dev.tools.rattle.ide.intentions.FlipBinaryIntention
import ai.dev.tools.rattle.ide.intentions.IfLetToMatchIntention
import ai.dev.tools.rattle.ide.intentions.InvertIfIntention
import ai.dev.tools.rattle.ide.intentions.JoinListIntention
import ai.dev.tools.rattle.ide.intentions.MakePrivateIntention
import ai.dev.tools.rattle.ide.intentions.MakePublicIntention
import ai.dev.tools.rattle.ide.intentions.MatchToIfLetIntention
import ai.dev.tools.rattle.ide.intentions.NameClauseIntention
import ai.dev.tools.rattle.ide.intentions.RattleIntention
import ai.dev.tools.rattle.ide.intentions.RemoveArmBracesIntention
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The intentions over Rattle's own code: wherever one is offered, the text that it leaves still has to
 * be read with no error, and what it took must not be lost.
 */
class RattleIntentionsCorpusTest : BasePlatformTestCase() {
    private val intentions: List<RattleIntention> = listOf(
        FlipBinaryIntention(), InvertIfIntention(), DeMorganIntention(), AddArmBracesIntention(), RemoveArmBracesIntention(),
        IfLetToMatchIntention(), MatchToIfLetIntention(), AddRemainingArmsIntention(), MakePublicIntention(), MakePrivateIntention(),
        ChopListIntention(), JoinListIntention(), AddRequiresIntention(), AddEnsuresIntention(), NameClauseIntention(),
        AddDeriveDropIntention(),
    )

    private fun errors(file: PsiFile): Int = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).size

    /** The text with no blanks, which an intention that only moves code keeps but for what it adds. */
    private fun letters(text: CharSequence): Int = text.count { !it.isWhitespace() }

    fun `test what the intentions leave is still Rattle`() {
        val sources = Corpus.rattleFiles.filter { Corpus.relative(it).startsWith("rattle/library/") }.filterIndexed { index, _ -> index % 9 == 0 }
        if (sources.isEmpty()) return println("No corpus: skipped")
        val factory = PsiFileFactory.getInstance(project)
        val applied = HashMap<String, Int>()
        val broken = ArrayList<String>()
        for ((index, source) in sources.withIndex()) {
            val text = source.readText()
            val file = factory.createFileFromText("c$index.rt", RattleLanguage, text) as RtFile
            if (errors(file) > 0) continue
            val perFile = HashMap<String, Int>()
            for (leaf in SyntaxTraverser.psiTraverser(file).filter { it.firstChild == null }) {
                for (intention in intentions) {
                    val name = intention.javaClass.simpleName
                    // Enough of each in a file: every place costs a parse.
                    if ((perFile[name] ?: 0) >= 6) continue
                    val change = intention.change(file, leaf) ?: continue
                    perFile.merge(name, 1, Int::plus)
                    applied.merge(name, 1, Int::plus)
                    val after = text.substring(0, change.range.startOffset) + change.text + text.substring(change.range.endOffset)
                    val result = factory.createFileFromText("r.rt", RattleLanguage, after)
                    val line = text.substring(0, change.range.startOffset).count { it == '\n' } + 1
                    val where = "${Corpus.relative(source)}:$line $name"
                    if (errors(result) > 0) {
                        broken += "$where: no longer read"
                    } else if (letters(after) < letters(text) - 12) {
                        broken += "$where: lost text"
                    }
                    if (change.caret != null && (change.caret!! < 0 || change.caret!! + change.selected > change.text.length)) {
                        broken += "$where: the caret is out of the text"
                    }
                }
            }
        }
        println("Intentions over ${sources.size} files: " + intentions.joinToString(" ") { "${it.javaClass.simpleName.removeSuffix("Intention")}×${applied[it.javaClass.simpleName] ?: 0}" })
        println("  broken ${broken.size}")
        broken.take(30).forEach { println("  $it") }
        for (intention in intentions) {
            if (intention is AddRemainingArmsIntention) continue
            assertTrue("${intention.javaClass.simpleName} was never offered", (applied[intention.javaClass.simpleName] ?: 0) > 0)
        }
        assertEquals(broken.take(8).toString(), 0, broken.size)
    }
}
