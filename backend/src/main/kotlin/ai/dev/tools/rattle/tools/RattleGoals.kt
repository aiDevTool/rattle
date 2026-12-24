package ai.dev.tools.rattle.tools

import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooser
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.ide.intentions.AnttFileWriter
import ai.dev.tools.rattle.lang.RattleIcons
import ai.dev.tools.rattle.resolve.RtCrates
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.icons.AllIcons
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.psi.PsiFile
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.JBSplitter
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.tree.TreeUtil
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseEvent
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

/**
 * What the last check of a crate said: its errors, and for each function the goals that are left open
 * with what each may use. The Rattle Goals window lists them, and the editor marks them in the code until
 * the file is edited.
 */
@Service(Service.Level.PROJECT)
class RattleGoals(private val project: Project) {
    /** A message at its place in a file, as the editor shows it. */
    class Mark(val file: VirtualFile, val line: Int, val column: Int, val width: Int, val message: String, val tooltip: String, val stamp: Long)

    class Report(val title: String, val root: String, val diagnostics: List<RattleOutput.Diagnostic>, val exitCode: Int, val marks: List<Mark>)

    @Volatile
    var current: Report? = null
        private set

    fun report(title: String, root: String, diagnostics: List<RattleOutput.Diagnostic>, exitCode: Int) {
        val marks = ArrayList<Mark>()
        for (diagnostic in diagnostics) {
            val place = diagnostic.place ?: continue
            val file = RattlePlaces.file(project, place.path, root) ?: continue
            val stamp = stampOf(file)
            val goals = diagnostic.goals
            marks += Mark(file, place.line, place.column, if (goals != null) 0 else diagnostic.width, diagnostic.message, tooltip(diagnostic.message, diagnostic.details.takeIf { goals == null }.orEmpty()), stamp)
            for (goal in goals?.goals.orEmpty()) {
                val line = goal.line ?: continue
                marks += Mark(file, line, 0, 0, RattleBundle.message("goals.open.goal", goal.name, StringUtil.shortenTextWithEllipsis(goal.claim, 200, 0)), tooltip("goal ${goal.name} : ${goal.claim}", goal.hints.map { "-- $it" }), stamp)
            }
        }
        current = Report(title, root, diagnostics, exitCode, marks)
        val application = ApplicationManager.getApplication()
        application.invokeLater({
            if (project.isDisposed) return@invokeLater
            DaemonCodeAnalyzer.getInstance(project).restart("Rattle goals changed")
            if (!application.isUnitTestMode) RattleGoalsWindow.show(project, current ?: return@invokeLater)
        }, project.disposed)
    }

    fun clear() {
        current = null
        DaemonCodeAnalyzer.getInstance(project).restart("Rattle goals changed")
    }

    fun marksOf(file: VirtualFile): List<Mark> = current?.marks.orEmpty().filter { it.file == file && it.stamp == stampOf(file) }

    private fun stampOf(file: VirtualFile): Long =
        FileDocumentManager.getInstance().getCachedDocument(file)?.modificationStamp ?: file.modificationStamp

    private fun tooltip(message: String, details: List<String>): String {
        val text = StringBuilder("<html><b>").append(StringUtil.escapeXmlEntities(message)).append("</b>")
        if (details.isNotEmpty()) {
            text.append("<pre>").append(StringUtil.escapeXmlEntities(details.take(40).joinToString("\n"))).append("</pre>")
        }
        return text.append("</html>").toString()
    }

    companion object {
        fun of(project: Project): RattleGoals = project.service()
    }
}

/** Shows in a file what the last check said of it, until the file changes. */
class RattleGoalsAnnotator : ExternalAnnotator<List<RattleGoals.Mark>, List<RattleGoals.Mark>>() {
    override fun collectInformation(file: PsiFile): List<RattleGoals.Mark>? {
        val virtual = file.originalFile.virtualFile ?: return null
        return RattleGoals.of(file.project).marksOf(virtual).takeIf { it.isNotEmpty() }
    }

    override fun doAnnotate(collected: List<RattleGoals.Mark>?): List<RattleGoals.Mark>? = collected

    override fun apply(file: PsiFile, marks: List<RattleGoals.Mark>?, holder: AnnotationHolder) {
        val document = file.viewProvider.document ?: return
        for (mark in marks.orEmpty()) {
            val range = rangeOf(document, mark) ?: continue
            holder.newAnnotation(HighlightSeverity.ERROR, mark.message).range(range).tooltip(mark.tooltip).create()
        }
    }

    companion object {
        /** The underlined stretch, or for a mark with no width the code of its line. */
        fun rangeOf(document: Document, mark: RattleGoals.Mark): TextRange? {
            if (mark.line < 1 || mark.line > document.lineCount) return null
            val text = document.charsSequence
            val lineStart = document.getLineStartOffset(mark.line - 1)
            val lineEnd = document.getLineEndOffset(mark.line - 1)
            if (mark.width > 0 && mark.column > 0) {
                val start = RattlePlaces.offset(text, mark.line, mark.column)
                var end = start
                repeat(mark.width) { if (end < lineEnd) end += Character.charCount(Character.codePointAt(text, end)) }
                if (end > start) return TextRange(start, end)
            }
            var start = if (mark.column > 0) RattlePlaces.offset(text, mark.line, mark.column) else lineStart
            while (start < lineEnd && text[start].isWhitespace()) start++
            var end = lineEnd
            while (end > start && text[end - 1].isWhitespace()) end--
            // An item's place is its first line, of which the header says the most: up to its brace.
            return if (end > start) TextRange(start, end) else null
        }
    }
}

/** The Rattle Goals window: the errors and the open goals of the last check, as a tree, with a goal's facts beside it. */
object RattleGoalsWindow {
    const val ID = "Rattle Goals"

    sealed class Row(val text: String, val detail: String, val place: RattleOutput.Place?)
    class ErrorRow(val diagnostic: RattleOutput.Diagnostic) : Row(diagnostic.message, diagnostic.text, diagnostic.place)
    class FunctionRow(val diagnostic: RattleOutput.Diagnostic, val report: RattleOutput.GoalReport) :
        Row(report.function, (report.givens.map { "given $it" } + report.notes).joinToString("\n"), diagnostic.place)
    class GoalRow(val function: FunctionRow, val goal: RattleOutput.Goal) :
        Row(goal.name, detailOf(goal), function.place?.let { place -> goal.line?.let { RattleOutput.Place(place.path, it, 1) } ?: place })
    /** What to paste, under the function or the error whose message offers it. */
    class PasteRow(val owner: Row, val paste: RattleOutput.Paste) : Row(paste.title.removeSuffix(":"), paste.text, null)

    private fun detailOf(goal: RattleOutput.Goal): String {
        val text = StringBuilder("goal ${goal.name} : ${goal.claim}\n")
        goal.hints.forEach { text.append("  -- ").append(it).append('\n') }
        if (goal.known.isNotEmpty()) {
            text.append("\nknown:\n")
            goal.known.forEach { text.append("  ").append(it.text.replace("\n", "\n  ")).append('\n') }
        }
        return text.toString()
    }

    /** The rows of a report: each error, and under a function its goals and what to paste for them. */
    fun rows(report: RattleGoals.Report): List<Pair<Row, List<Row>>> = report.diagnostics.map { diagnostic ->
        val goals = diagnostic.goals
        if (goals == null) {
            val error = ErrorRow(diagnostic)
            error to diagnostic.pastes.map { PasteRow(error, it) }
        } else {
            val function = FunctionRow(diagnostic, goals)
            function to (goals.goals.map { GoalRow(function, it) } + goals.pastes.map { PasteRow(function, it) })
        }
    }

    /** Writes what the compiler offers into the file of `proofs/` that it names, and opens it there. */
    fun paste(project: Project, root: String, row: PasteRow) {
        val place = row.owner.place ?: return
        val file = RattlePlaces.file(project, place.path, root) ?: return
        val folder = RtCrates.crateFolder(file) ?: return
        val (head, imports, text) = split(row.paste.text)
        WriteCommandAction.runWriteCommandAction(project, RattleBundle.message("goals.paste.into.proofs"), null, {
            AnttFileWriter.append(project, folder, row.paste.path, head, imports, text)
        })
    }

    /**
     * What a paste is made of: the lines that a new file starts with (the target's import and the `mod`
     * line), its other imports, which go among the file's own, and the declarations, which go at its end.
     */
    fun split(paste: String): Triple<String, List<String>, String> {
        val head = ArrayList<String>()
        val imports = ArrayList<String>()
        val text = ArrayList<String>()
        var inImport = false
        for (line in paste.lines()) {
            val isHead = line.startsWith("from RattleGenerated.Prelude use ThisTarget") || (line.startsWith("mod ") && line.trimEnd().endsWith("where"))
            when {
                isHead -> {
                    head += line
                    inImport = false
                }
                text.isEmpty() && (line.startsWith("from ") || line.startsWith("use ") || line.startsWith("pub from ") || line.startsWith("pub use ")) -> {
                    imports += line
                    inImport = true
                }
                inImport && line.startsWith(" ") && line.isNotBlank() -> imports[imports.size - 1] = imports.last() + "\n" + line
                else -> {
                    inImport = false
                    if (text.isNotEmpty() || line.isNotBlank()) text += line
                }
            }
        }
        val start = if (head.isEmpty()) "" else head.joinToString("\n") + "\n"
        return Triple(start, imports, text.joinToString("\n").trimEnd() + "\n")
    }

    fun show(project: Project, report: RattleGoals.Report) {
        val manager = ToolWindowManager.getInstance(project)
        // The window is declared in the plugin's descriptor, and stays out of sight until a check reports.
        val window = manager.getToolWindow(ID) ?: return
        window.isAvailable = true
        fill(project, window, report)
        if (report.diagnostics.isNotEmpty()) window.show()
    }

    @JvmStatic
    fun fill(project: Project, window: ToolWindow, report: RattleGoals.Report) {
        val panel = Panel(project, report)
        val content = ContentFactory.getInstance().createContent(panel, report.title, false)
        window.contentManager.removeAllContents(true)
        window.contentManager.addContent(content)
    }

    private class Panel(private val project: Project, private val report: RattleGoals.Report) : SimpleToolWindowPanel(false, true) {
        private val detail = JBTextArea().apply {
            isEditable = false
            font = JBUI.Fonts.create(com.intellij.openapi.editor.colors.EditorColorsManager.getInstance().globalScheme.editorFontName, JBUI.Fonts.label().size)
            border = JBUI.Borders.empty(6)
        }
        private val tree: Tree

        init {
            val root = DefaultMutableTreeNode()
            for ((row, children) in rows(report)) {
                val node = DefaultMutableTreeNode(row)
                children.forEach { node.add(DefaultMutableTreeNode(it)) }
                root.add(node)
            }
            if (report.diagnostics.isEmpty()) {
                val words = if (report.exitCode == 0) RattleBundle.message("goals.no.error.and.no.open.goal") else RattleBundle.message("goals.the.command.ended.with.status.see.its", report.exitCode)
                root.add(DefaultMutableTreeNode(words))
            }
            tree = Tree(DefaultTreeModel(root))
            tree.isRootVisible = false
            tree.cellRenderer = object : ColoredTreeCellRenderer() {
                override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
                    when (val item = (value as? DefaultMutableTreeNode)?.userObject) {
                        is ErrorRow -> {
                            icon = AllIcons.General.Error
                            append(item.text)
                            item.place?.let { append("  ${it.path}:${it.line}", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                        }
                        is FunctionRow -> {
                            icon = AllIcons.Nodes.Function
                            append(item.text, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                            val count = item.report.goals.size
                            val why = if (item.report.tacticFailed) RattleBundle.message("goals.left.by.the.tactic") else "unanswered"
                            append("  $count ${if (count == 1) "goal" else "goals"} $why", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                        }
                        is GoalRow -> {
                            icon = AllIcons.General.TodoQuestion
                            append(item.text)
                            item.goal.line?.let { append(RattleBundle.message("goals.line", it), SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                            append(" : " + StringUtil.shortenTextWithEllipsis(item.goal.claim, 160, 0), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                        }
                        is PasteRow -> {
                            icon = AllIcons.Actions.MenuPaste
                            append(item.text, SimpleTextAttributes.REGULAR_ITALIC_ATTRIBUTES)
                        }
                        else -> append(item?.toString().orEmpty(), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    }
                }
            }
            TreeUtil.expandAll(tree)
            tree.addTreeSelectionListener {
                detail.text = selected()?.detail.orEmpty()
                detail.caretPosition = 0
            }
            object : DoubleClickListener() {
                override fun onDoubleClick(event: MouseEvent): Boolean {
                    val row = selected() ?: return false
                    if (row is PasteRow) paste(project, report.root, row) else navigate(row)
                    return true
                }
            }.installOn(tree)

            val splitter = JBSplitter(false, 0.45f)
            splitter.firstComponent = ScrollPaneFactory.createScrollPane(tree)
            splitter.secondComponent = ScrollPaneFactory.createScrollPane(detail)
            setContent(splitter)

            val group = DefaultActionGroup(
                action(RattleBundle.message("goals.jump.to.source"), AllIcons.Actions.EditSource, { selected()?.place != null }) { selected()?.let(::navigate) },
                action(RattleBundle.message("goals.copy"), AllIcons.Actions.Copy, { selected() != null }) {
                    selected()?.let { CopyPasteManager.getInstance().setContents(StringSelection(it.detail)) }
                },
                action(RattleBundle.message("goals.paste.into.proofs"), AllIcons.Actions.MenuPaste, { selected() is PasteRow }) {
                    (selected() as? PasteRow)?.let { paste(project, report.root, it) }
                },
                action(RattleBundle.message("goals.clear"), AllIcons.Actions.GC, { true }) {
                    RattleGoals.of(project).clear()
                    ToolWindowManager.getInstance(project).getToolWindow(ID)?.contentManager?.removeAllContents(true)
                },
            )
            val bar = ActionManager.getInstance().createActionToolbar("RattleGoals", group, false)
            bar.targetComponent = this
            toolbar = bar.component
            if (tree.rowCount > 0) tree.setSelectionRow(0)
        }

        private fun selected(): Row? = (tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? Row

        private fun navigate(row: Row) {
            val place = row.place ?: return
            val file = RattlePlaces.file(project, place.path, report.root) ?: return
            OpenFileDescriptor(project, file, place.line - 1, (place.column - 1).coerceAtLeast(0)).navigate(true)
        }

        private fun action(text: String, icon: javax.swing.Icon, enabled: () -> Boolean, run: () -> Unit): AnAction = object : AnAction(text, null, icon) {
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

            override fun update(event: AnActionEvent) {
                event.presentation.isEnabled = enabled()
            }

            override fun actionPerformed(event: AnActionEvent) = run()
        }
    }
}

/**
 * Reads what `rattle` or Bazel printed from a file, and shows it as a check that has just ended would be: in
 * the Rattle Goals window and in the code. The compiler runs on x86-64 Linux alone, so its output often
 * comes from another machine. `-Drattle.output.file=FILE` names the file with no question, for a check
 * that nobody attends.
 */
class RattleReadOutputAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = event.project != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val given = System.getProperty("rattle.output.file")?.let { LocalFileSystem.getInstance().refreshAndFindFileByPath(it) }
        val file = given ?: FileChooser.chooseFile(FileChooserDescriptorFactory.createSingleFileDescriptor(), project, null) ?: return
        read(project, file)
    }

    companion object {
        fun read(project: Project, file: VirtualFile) {
            val text = VfsUtilCore.loadText(file)
            val diagnostics = RattleOutput.parse(text)
            val root = RattleLabels.workspaceOf(project.guessProjectDir())?.path ?: project.basePath.orEmpty()
            RattleGoals.of(project).report(file.name, root, diagnostics, if (diagnostics.isEmpty()) 0 else 1)
        }
    }
}
