package ai.dev.tools.rattle.ide.macros

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.ide.intentions.Change
import ai.dev.tools.rattle.ide.intentions.RattleIntention
import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.macros.RtExpansion
import ai.dev.tools.rattle.macros.RtExpansionKind
import ai.dev.tools.rattle.macros.RtMacroExpansions
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtPsiFactory
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.ui.EditorTextField
import java.awt.Dimension

/** The text that a macro's call turns into, for a person to read. */
object RattleMacroText {
    private const val MAX_DEPTH = 16

    /** The innermost call of a macro around the offset, if the plugin can run it. */
    fun callAt(file: PsiFile, offset: Int): PsiElement? {
        var element = file.findElementAt(offset) ?: if (offset > 0) file.findElementAt(offset - 1) else null
        while (element != null && element !is PsiFile) {
            if (RtMacroExpansions.isCall(element) && RtMacroExpansions.of(element) != null) return element
            element = element.parent
        }
        return null
    }

    /** What the call writes. With [recursive], the calls in that are replaced by what they write, and so on. */
    fun of(call: PsiElement, recursive: Boolean): String? {
        val expansion = RtMacroExpansions.of(call) ?: return null
        return if (recursive) deep(expansion, 0) else expansion.text
    }

    private fun deep(expansion: RtExpansion, depth: Int): String {
        if (depth >= MAX_DEPTH) return expansion.text
        val text = StringBuilder(expansion.text)
        // The outermost calls, from the last to the first, so that the offsets before a change stay true.
        val calls = PsiTreeUtil.collectElements(expansion.file) { RtMacroExpansions.isCall(it) }
            .filter { call -> generateSequence(call.parent) { it.parent }.none { RtMacroExpansions.isCall(it) } }
            .sortedByDescending { it.textOffset }
        for (call in calls) {
            val inner = RtMacroExpansions.of(call) ?: continue
            val start = call.textRange.startOffset - expansion.prefix
            val end = call.textRange.endOffset - expansion.prefix
            if (start < 0 || end > text.length) continue
            text.replace(start, end, inPlace(inner, deep(inner, depth + 1)))
        }
        return text.toString()
    }

    /** Statements stand in for an expression only inside braces. */
    fun inPlace(expansion: RtExpansion, text: String): String {
        if (expansion.kind != RtExpansionKind.EXPRESSION) return text
        val statements = expansion.block?.children.orEmpty()
        val single = statements.singleOrNull()
        val isOneValue = single != null && single.node.elementType === RtElementTypes.EXPR_STMT && !single.text.trimEnd().endsWith(";")
        return if (isOneValue || statements.isEmpty()) text else "{ $text }"
    }

    /** The text with its lines indented, as Reformat Code would have them. */
    fun indented(project: Project, kind: RtExpansionKind, text: String): String {
        val wrapped = if (kind == RtExpansionKind.ITEMS) text else "fn expansion() {\n$text\n}"
        val file = RtPsiFactory.createFile(project, wrapped)
        val formatted = try {
            CodeStyleManager.getInstance(project).reformat(file).text
        } catch (e: com.intellij.util.IncorrectOperationException) {
            wrapped
        }
        if (kind == RtExpansionKind.ITEMS) return formatted
        val lines = formatted.lines()
        if (lines.size < 3) return text
        val inside = lines.subList(1, lines.size - 1)
        val indent = inside.filter { it.isNotBlank() }.minOfOrNull { line -> line.length - line.trimStart().length } ?: 0
        return inside.joinToString("\n") { if (it.length >= indent) it.substring(indent) else it.trim() }
    }
}

/** Shows what the macro's call at the caret turns into, with every macro in that run too. */
class RattleShowMacroExpansionAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val file = event.getData(CommonDataKeys.PSI_FILE)
        val editor = event.getData(CommonDataKeys.EDITOR)
        event.presentation.isEnabledAndVisible = file is RtFile && editor != null && RattleMacroText.callAt(file, editor.caretModel.offset) != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val file = event.getData(CommonDataKeys.PSI_FILE) ?: return
        val editor = event.getData(CommonDataKeys.EDITOR) ?: return
        val call = RattleMacroText.callAt(file, editor.caretModel.offset) ?: return
        val expansion = RtMacroExpansions.of(call) ?: return
        val text = RattleMacroText.indented(project, expansion.kind, RattleMacroText.of(call, recursive = true) ?: return)
        show(project, editor, RattleBundle.message("macro.expansion.expansion.of", expansion.definition.name), text)
    }

    private fun show(project: Project, editor: Editor, title: String, text: String) {
        val document = EditorFactory.getInstance().createDocument(text)
        val field = object : EditorTextField(document, project, RattleFileType, true, false) {
            override fun createEditor(): EditorEx {
                val created = super.createEditor()
                created.setVerticalScrollbarVisible(true)
                created.setHorizontalScrollbarVisible(true)
                return created
            }
        }
        val lines = text.count { it == '\n' } + 1
        val widest = text.lines().maxOfOrNull { it.length } ?: 0
        field.preferredSize = Dimension((widest * 8 + 40).coerceIn(320, 900), (lines * 20 + 16).coerceIn(60, 600))
        JBPopupFactory.getInstance().createComponentPopupBuilder(field, field)
            .setTitle(title)
            .setResizable(true)
            .setMovable(true)
            .setRequestFocus(true)
            .createPopup()
            .showInBestPositionFor(editor)
    }
}

/** `twice!(a)` becomes `a + a`: the call is replaced by what the macro writes for it. */
class ExpandMacroIntention : RattleIntention(RattleBundle.message("macro.expansion.replace.a.macros.call.with.its.expansion")) {
    override fun change(file: RtFile, leaf: PsiElement): Change? {
        // Only at the macro's name or its `!`, since the arguments have intentions of their own.
        var call: PsiElement? = leaf.parent
        var steps = 0
        while (call != null && call !is PsiFile && !RtMacroExpansions.isCall(call)) {
            if (++steps > 3) return null
            call = call.parent
        }
        if (call == null || call is PsiFile) return null
        val bang = call.node.findChildByType(ai.dev.tools.rattle.lexer.RtTokens.BANG) ?: return null
        if (leaf.textRange.startOffset > bang.startOffset) return null
        val expansion = RtMacroExpansions.of(call) ?: return null
        val text = RattleMacroText.inPlace(expansion, expansion.text)
        if (text.isBlank()) return null
        return Change(RattleBundle.message("macro.expansion.expand", expansion.definition.name), call.textRange, text, reindent = true)
    }
}
