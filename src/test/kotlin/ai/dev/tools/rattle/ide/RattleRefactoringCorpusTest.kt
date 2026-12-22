package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.refactoring.RattleChangeSignatureHandler
import ai.dev.tools.rattle.ide.refactoring.RattleExtractFunctionHandler
import ai.dev.tools.rattle.ide.refactoring.RattleInlineFunctionHandler
import ai.dev.tools.rattle.ide.refactoring.RattleInlineVariableHandler
import ai.dev.tools.rattle.ide.refactoring.RattleIntroduceConstantHandler
import ai.dev.tools.rattle.ide.refactoring.RattleIntroduceParameterHandler
import ai.dev.tools.rattle.ide.refactoring.RattleIntroduceVariableHandler
import ai.dev.tools.rattle.ide.refactoring.RattleParameterChange
import ai.dev.tools.rattle.ide.refactoring.RattleSignature
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.RefactoringActionHandler
import com.intellij.refactoring.util.CommonRefactoringUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The refactorings over Rattle's own code: wherever one goes through, the text that it leaves still has
 * to be read with no error; where it doesn't, it has to say why and change nothing.
 */
class RattleRefactoringCorpusTest : BasePlatformTestCase() {
    private val kinds = setOf(
        RtElementTypes.BINARY_EXPR, RtElementTypes.METHOD_CALL_EXPR, RtElementTypes.CALL_EXPR, RtElementTypes.LITERAL_EXPR,
        RtElementTypes.FIELD_EXPR, RtElementTypes.INDEX_EXPR, RtElementTypes.CAST_EXPR,
    )

    private fun errors(): Int = PsiTreeUtil.findChildrenOfType(myFixture.file, PsiErrorElement::class.java).size

    private fun restore(text: String) {
        WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText(text) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        myFixture.editor.selectionModel.removeSelection()
    }

    fun `test what the refactorings leave is still Rattle`() {
        val sources = Corpus.rattleFiles.filter { Corpus.relative(it).startsWith("rattle/library/") }.filterIndexed { index, _ -> index % 23 == 0 }
        if (sources.isEmpty()) return println("No corpus: skipped")
        val handlers: List<Pair<String, RefactoringActionHandler>> = listOf(
            "Variable" to RattleIntroduceVariableHandler(), "Constant" to RattleIntroduceConstantHandler(),
            "Parameter" to RattleIntroduceParameterHandler(), "Extract" to RattleExtractFunctionHandler(),
        )
        val applied = HashMap<String, Int>()
        val refused = HashMap<String, Int>()
        val reasons = HashMap<String, Int>()
        val broken = ArrayList<String>()
        val started = System.currentTimeMillis()

        fun attempt(name: String, where: String, text: String, action: () -> Unit) {
            try {
                action()
                PsiDocumentManager.getInstance(project).commitAllDocuments()
                if (myFixture.editor.document.text == text) {
                    broken += "$where $name: nothing changed, and nothing was said"
                } else {
                    applied.merge(name, 1, Int::plus)
                    val error = PsiTreeUtil.findChildOfType(myFixture.file, PsiErrorElement::class.java)
                    if (error != null) {
                        val now = myFixture.editor.document.text
                        val at = error.textRange.startOffset
                        val around = now.substring((at - 70).coerceAtLeast(0), (at + 50).coerceAtMost(now.length)).replace("\n", "⏎")
                        broken += "$where $name: no longer read: ${error.errorDescription} at …$around…"
                    }
                }
            } catch (refusal: CommonRefactoringUtil.RefactoringErrorHintException) {
                refused.merge(name, 1, Int::plus)
                reasons.merge("$name: " + refusal.message.orEmpty().replace(Regex("'[^']*'"), "'…'").take(70), 1, Int::plus)
                if (myFixture.editor.document.text != text) broken += "$where $name: refused, but the text changed"
            } catch (failure: Throwable) {
                broken += "$where $name: ${failure.javaClass.simpleName} ${failure.message?.take(120)}"
            }
            restore(text)
        }

        for ((index, source) in sources.withIndex()) {
            val text = source.readText()
            myFixture.configureByText("c$index.rt", text)
            if (errors() > 0) continue
            val relative = Corpus.relative(source)
            fun line(offset: Int) = text.substring(0, offset).count { it == '\n' } + 1

            // Expressions in the bodies of functions, a few of each kind.
            val ranges = ArrayList<TextRange>()
            val seen = HashMap<Any, Int>()
            for (node in SyntaxTraverser.astTraverser(myFixture.file.node)) {
                if (node.elementType !in kinds || PsiTreeUtil.getParentOfType(node.psi, RtFunction::class.java)?.block == null) continue
                if (seen.merge(node.elementType, 1, Int::plus)!! % 7 != 1 || ranges.size >= 10) continue
                ranges += node.textRange
            }
            // Runs of statements: the first two of a block, and all of it.
            val runs = ArrayList<TextRange>()
            for (block in SyntaxTraverser.astTraverser(myFixture.file.node).filter { it.elementType === RtElementTypes.BLOCK }) {
                val statements = block.getChildren(null).filter { it.elementType === RtElementTypes.LET_STMT || it.elementType === RtElementTypes.EXPR_STMT }
                if (statements.size < 2 || runs.size >= 8) continue
                runs += TextRange(statements[0].startOffset, statements[1].textRange.endOffset)
                runs += TextRange(statements[statements.size / 2].startOffset, statements.last().textRange.endOffset)
            }
            for ((name, handler) in handlers) {
                for (range in if (name == "Extract") ranges + runs else ranges) {
                    attempt(name, "$relative:${line(range.startOffset)}", text) {
                        myFixture.editor.selectionModel.setSelection(range.startOffset, range.endOffset)
                        handler.invoke(project, myFixture.editor, myFixture.file, DataContext.EMPTY_CONTEXT)
                    }
                }
            }
            val variables = PsiTreeUtil.findChildrenOfType(myFixture.file, RtBindingPat::class.java)
                .filter { RattleInlineVariableHandler().canInlineElement(it) }.map { it.textOffset }.filterIndexed { i, _ -> i % 5 == 0 }.take(8)
            for (offset in variables) {
                attempt("Inline", "$relative:${line(offset)}", text) {
                    val variable = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(offset), RtBindingPat::class.java)!!
                    RattleInlineVariableHandler().inlineElement(project, myFixture.editor, variable as PsiElement)
                }
            }
            val functions = PsiTreeUtil.findChildrenOfType(myFixture.file, RtFunction::class.java)
                .filter { RattleInlineFunctionHandler().canInlineElement(it) }.map { it.textOffset }.take(12)
            for (offset in functions) {
                attempt("InlineFunction", "$relative:${line(offset)}", text) {
                    val function = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(offset), RtFunction::class.java)!!
                    // No call is at the caret, so every call is replaced.
                    myFixture.editor.caretModel.moveToOffset(0)
                    RattleInlineFunctionHandler().inlineElement(project, myFixture.editor, function as PsiElement)
                }
            }
            // Change Signature: the parameters turned round, and the first of them renamed.
            val signed = PsiTreeUtil.findChildrenOfType(myFixture.file, RtFunction::class.java)
                .filter { it.valueParameters.size >= 2 }.mapNotNull { it.nameIdentifier?.textOffset }.filterIndexed { i, _ -> i % 2 == 0 }.take(10)
            for (offset in signed) {
                attempt("Signature", "$relative:${line(offset)}", text) {
                    myFixture.editor.caretModel.moveToOffset(offset)
                    RattleChangeSignatureHandler.changeInTests = { before ->
                        val turned = before.parameters.reversed()
                        RattleSignature(
                            before.name,
                            turned.mapIndexed { i, it -> if (i == 0) RattleParameterChange(it.old, "turned_round", it.type) else it },
                            before.returnType,
                        )
                    }
                    try {
                        RattleChangeSignatureHandler().invoke(project, myFixture.editor, myFixture.file, DataContext.EMPTY_CONTEXT)
                    } finally {
                        RattleChangeSignatureHandler.changeInTests = null
                    }
                }
            }
        }
        val names = handlers.map { it.first } + "Inline" + "InlineFunction" + "Signature"
        println("Refactorings over ${sources.size} files in ${System.currentTimeMillis() - started} ms: " +
            names.joinToString(" ") { "$it ${applied[it] ?: 0} done/${refused[it] ?: 0} refused" })
        reasons.entries.sortedByDescending { it.value }.take(40).forEach { println("  ${it.value} × ${it.key}") }
        println("  broken ${broken.size}")
        broken.take(40).forEach { println("  $it") }
        for (name in names) assertTrue("$name never went through", (applied[name] ?: 0) > 0)
        assertEquals(broken.take(8).toString(), 0, broken.size)
    }
}
