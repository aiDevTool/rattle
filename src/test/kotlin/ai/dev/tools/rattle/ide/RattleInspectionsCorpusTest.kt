package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.inspections.AnttAsciiSignInspection
import ai.dev.tools.rattle.ide.inspections.RattleClauseLayoutInspection
import ai.dev.tools.rattle.ide.inspections.RattleDuplicateNameInspection
import ai.dev.tools.rattle.ide.inspections.RattleImplClauseInspection
import ai.dev.tools.rattle.ide.inspections.RattleMissingFeatureInspection
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.SyntaxTraverser
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * The inspections over Rattle's own code. That code compiles, so what they report in it is wrong, but for
 * the tests that show what the compiler refuses.
 */
class RattleInspectionsCorpusTest : BasePlatformTestCase() {
    private fun run(tool: LocalInspectionTool, files: List<File>, allowed: Int) {
        if (files.isEmpty()) return println("No corpus: skipped")
        val manager = InspectionManager.getInstance(project)
        var found = 0
        val samples = ArrayList<String>()
        for ((index, source) in files.withIndex()) {
            val text = source.readText()
            val file = myFixture.addFileToProject("c$index/${source.name}", text)
            val holder = ProblemsHolder(manager, file, false)
            val visitor = tool.buildVisitor(holder, false)
            SyntaxTraverser.psiTraverser(file).forEach { it.accept(visitor) }
            for (problem in holder.results) {
                found++
                val element = problem.psiElement
                val at = element.textRange.startOffset + (problem.textRangeInElement?.startOffset ?: 0)
                val line = text.substring(0, at).count { it == '\n' } + 1
                if (samples.size < 12) samples.add("${Corpus.relative(source)}:$line: ${problem.descriptionTemplate}")
            }
            com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) { file.delete() }
        }
        println("Inspection ${tool.javaClass.simpleName}: ${files.size} files, $found problems")
        samples.forEach { println("  $it") }
        assertTrue("$found problems: $samples", found <= allowed)
    }

    /** The code that is written to compile: not the tests of what is refused. */
    private val rattle: List<File> by lazy {
        Corpus.rattleFiles.filter { file ->
            val path = Corpus.relative(file)
            path.startsWith("rattle/library/") || path.startsWith("rattle/compiler/") && "/tests/" !in path ||
                path.startsWith("rattle/tools/") || path.startsWith("rattle/examples/")
        }
    }

    private val antt: List<File> by lazy { Corpus.anttFiles.filterIndexed { index, _ -> index % 12 == 0 } }

    fun `test no ASCII signs in AnTT`() = run(AnttAsciiSignInspection(), antt, 0)

    fun `test no ASCII signs in clauses`() = run(AnttAsciiSignInspection(), rattle, 0)

    fun `test each clause of several lines starts below its brace`() = run(RattleClauseLayoutInspection(), rattle, 0)

    fun `test nothing that Rattle refuses`() = run(RattleMissingFeatureInspection(), rattle, 0)

    fun `test no impl adds clauses`() = run(RattleImplClauseInspection(), rattle, 0)

    fun `test no second declarations`() = run(RattleDuplicateNameInspection(), rattle, 0)
}
