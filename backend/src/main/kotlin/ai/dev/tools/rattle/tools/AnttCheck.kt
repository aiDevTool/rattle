package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.antt.project.AnttProjects
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.ide.RattleBundle
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.codeInsight.hint.HintManager
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import java.io.File

/**
 * What `antt report --allow-holes FILE` says of a file, which is the check as one JSON document: each
 * declaration's errors and the goals of its holes, and what stopped the file as a whole, each with the
 * lines and columns that it spans. Both count from 1, a column counts characters, and an end is exclusive.
 */
object AnttReport {
    enum class Kind { ERROR, GOAL, NOTE }

    data class Finding(
        val kind: Kind,
        /** AnTT's word for it: `TypeMismatch`, `Scope`, `Parse`, or `Goal` for a hole's. */
        val label: String,
        val message: String,
        /** The message with what belongs to it: a goal's context, above its `⊢` line. */
        val detail: String,
        val startLine: Int,
        val startColumn: Int,
        val endLine: Int,
        val endColumn: Int,
    )

    fun parse(json: String, fileName: String): List<Finding> {
        val root = try {
            JsonParser.parseString(json) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val found = ArrayList<Finding>()
        (root.get("stopped") as? JsonObject)?.let { error(it, fileName)?.let(found::add) }
        for (declaration in root.array("declarations")) {
            if (declaration !is JsonObject) continue
            for (item in declaration.array("errors")) (item as? JsonObject)?.let { error(it, fileName) }?.let(found::add)
            for (item in declaration.array("goals")) (item as? JsonObject)?.let { goal(it, fileName) }?.let(found::add)
            for (item in declaration.array("notes")) {
                val note = item as? JsonObject ?: continue
                val message = note.string("message") ?: note.string("summary") ?: continue
                finding(Kind.NOTE, note.string("kind") ?: RattleBundle.message("antt.check.note"), message, message, note, fileName)?.let(found::add)
            }
        }
        return found
    }

    private fun error(error: JsonObject, fileName: String): Finding? {
        val message = error.string("message") ?: error.string("summary") ?: return null
        return finding(Kind.ERROR, error.string("kind") ?: RattleBundle.message("antt.check.error"), message, message, error, fileName)
    }

    private fun goal(goal: JsonObject, fileName: String): Finding? {
        val claim = goal.text("goal") ?: return null
        val detail = StringBuilder()
        for (entry in goal.array("context")) {
            val binder = entry as? JsonObject ?: continue
            detail.append(binder.string("name") ?: "_")
            binder.text("value")?.let { detail.append(" ≔ ").append(it) }
            binder.text("type")?.let { detail.append(" : ").append(it) }
            binder.string("note")?.let { detail.append("  (").append(it).append(")") }
            detail.append('\n')
        }
        detail.append("⊢ ").append(claim)
        goal.text("computed")?.let { detail.append("\n  (computed: ").append(it).append(")") }
        val probe = goal.get("probe") as? JsonObject
        val refusal = probe?.string("error")
        if (refusal != null) detail.append(RattleBundle.message("antt.check.the.term.in.the.hole.does.not")).append(refusal)
        if (probe?.get("fits")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) detail.append(RattleBundle.message("antt.check.the.term.in.the.hole.fits"))
        val name = goal.string("name")?.let { "?$it" } ?: "?"
        return finding(Kind.GOAL, RattleBundle.message("antt.check.goal"), "$name : $claim", detail.toString(), goal, fileName)
    }

    private fun finding(kind: Kind, label: String, message: String, detail: String, item: JsonObject, fileName: String): Finding? {
        val span = item.get("span") as? JsonObject ?: return null
        // An error of another module is that module's to show.
        val file = span.string("file")
        if (file != null && File(file).name != fileName) return null
        val start = span.array("start").mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asInt }
        val end = span.array("end").mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asInt }
        if (start.size != 2 || end.size != 2) return null
        return Finding(kind, label, message, detail, start[0], start[1], end[0], end[1])
    }

    private fun JsonObject.array(key: String): JsonArray = get(key) as? JsonArray ?: JsonArray()

    private fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    /** A term as AnTT prints it: `{"glued": "Nat"}`. */
    private fun JsonObject.text(key: String): String? = when (val value = get(key)) {
        is JsonObject -> value.string("glued") ?: value.string("normal")
        else -> string(key)
    }

    fun range(document: Document, finding: Finding): TextRange? {
        if (finding.startLine < 1 || finding.startLine > document.lineCount) return null
        val text = document.charsSequence
        val start = RattlePlaces.offset(text, finding.startLine, finding.startColumn)
        var end = if (finding.endLine <= document.lineCount) RattlePlaces.offset(text, finding.endLine, finding.endColumn) else text.length
        // What stands at the end of the text or of a line still needs something to underline.
        if (end <= start) end = (start + 1).coerceAtMost(text.length)
        if (end <= start) return if (start > 0) TextRange(start - 1, start) else null
        return TextRange(start, end)
    }
}

/** Runs `antt` on a file of a library, with its lines as they are and no progress line. */
object AnttTool {
    class Result(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean)

    fun isChecked(project: Project, file: VirtualFile): Boolean =
        file.isInLocalFileSystem && AnttProjects.libraryOf(file) != null && RattleToolchain.of(project).antt() != null

    fun run(antt: File, folder: File, arguments: List<String>, seconds: Int, indicator: ProgressIndicator? = null): Result? {
        val line = GeneralCommandLine(listOf(antt.path) + arguments)
            .withWorkingDirectory(folder.toPath())
            .withCharset(Charsets.UTF_8)
            .withEnvironment("TERM", "dumb")
        return try {
            val handler = CapturingProcessHandler(line)
            val output = if (indicator != null) handler.runProcessWithProgressIndicator(indicator, seconds * 1000) else handler.runProcess(seconds * 1000)
            Result(output.exitCode, output.stdout, output.stderr, output.isTimeout)
        } catch (_: com.intellij.execution.ExecutionException) {
            null
        }
    }
}

/**
 * Shows AnTT's own verdict on a file of a library that has an `antt-project.json`: its errors, and at each
 * hole the goal with its context. AnTT reads the file from disk, with all that it imports, so a file is
 * checked as it was last saved. A crate's `specs/` and `proofs/` are no such library: the build checks those.
 */
class AnttCheckAnnotator : ExternalAnnotator<AnttCheckAnnotator.Asked, List<AnttReport.Finding>>() {
    class Asked(val antt: File, val file: File)

    override fun collectInformation(file: PsiFile): Asked? {
        if (file !is AnttFile) return null
        val project = file.project
        val toolchain = RattleToolchain.of(project)
        if (!toolchain.settings.checkAntt) return null
        val virtual = file.originalFile.virtualFile ?: return null
        if (!AnttTool.isChecked(project, virtual)) return null
        val document = file.viewProvider.document ?: return null
        if (FileDocumentManager.getInstance().isDocumentUnsaved(document)) return null
        return Asked(toolchain.antt() ?: return null, File(virtual.path))
    }

    override fun doAnnotate(asked: Asked?): List<AnttReport.Finding>? {
        asked ?: return null
        // The pass's own indicator ends the tool with the pass, as when the file is edited again.
        val indicator = ProgressManager.getInstance().progressIndicator
        val result = AnttTool.run(asked.antt, asked.file.parentFile, listOf("report", "--allow-holes", asked.file.name), 120, indicator) ?: return null
        if (result.timedOut) return null
        return AnttReport.parse(result.stdout, asked.file.name)
    }

    override fun apply(file: PsiFile, findings: List<AnttReport.Finding>?, holder: AnnotationHolder) {
        val document = file.viewProvider.document ?: return
        for (finding in findings.orEmpty()) {
            val range = AnttReport.range(document, finding) ?: continue
            val severity = when (finding.kind) {
                AnttReport.Kind.ERROR -> HighlightSeverity.ERROR
                AnttReport.Kind.GOAL -> HighlightSeverity.WEAK_WARNING
                AnttReport.Kind.NOTE -> HighlightSeverity.WEAK_WARNING
            }
            val message = if (finding.kind == AnttReport.Kind.GOAL) RattleBundle.message("antt.check.goal.with.claim", finding.message) else "${finding.label}: ${finding.message}"
            val tooltip = "<html><b>" + StringUtil.escapeXmlEntities(if (finding.kind == AnttReport.Kind.GOAL) RattleBundle.message("antt.check.goal") else finding.label) +
                "</b><pre>" + StringUtil.escapeXmlEntities(finding.detail) + "</pre></html>"
            holder.newAnnotation(severity, message).range(range).tooltip(tooltip).create()
        }
    }
}

/**
 * What `antt info --json FILE:LINE:COL` says stands at a place: the token, its type as declared and as
 * it is used there, and at a hole the goal and its context. With a second place it is the term between.
 */
object AnttInfo {
    fun parse(json: String): String? {
        val root = try {
            JsonParser.parseString(json) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        root.string("refused")?.let { return it }
        val hover = root.get("hover") as? JsonObject
        val token = root.get("token") as? JsonObject
        val lines = ArrayList<String>()
        token?.string("text")?.let { lines += "${token.string("kind") ?: "token"} `$it`" }
        if (hover != null) {
            hover.string("context")?.let { lines += it }
            val declared = hover.string("declared")
            val used = hover.string("instantiated")
            declared?.let { lines += it }
            if (used != null && used != declared) lines += "here: $used"
            hover.string("doc")?.let { lines += it.trim() }
        }
        return lines.joinToString("\n").ifBlank { null }
    }

    /** The place of a caret or a selection as AnTT takes it: lines and columns from 1, columns in characters. */
    fun place(document: Document, start: Int, end: Int): String {
        fun at(offset: Int): String {
            val line = document.getLineNumber(offset)
            val before = document.charsSequence.subSequence(document.getLineStartOffset(line), offset)
            return "${line + 1}:${Character.codePointCount(before, 0, before.length) + 1}"
        }
        return if (end > start) at(start) + "-" + at(end) else at(start)
    }
}

/** Asks AnTT for the type of the term at the caret or in the selection, or the goal of the hole there. */
class AnttInfoAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val file = event.getData(CommonDataKeys.PSI_FILE)
        val project = event.project
        val virtual = file?.originalFile?.virtualFile
        event.presentation.isEnabledAndVisible = project != null && file is AnttFile && virtual != null &&
            event.getData(CommonDataKeys.EDITOR) != null && AnttTool.isChecked(project, virtual)
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val editor = event.getData(CommonDataKeys.EDITOR) ?: return
        val virtual = event.getData(CommonDataKeys.PSI_FILE)?.originalFile?.virtualFile ?: return
        val antt = RattleToolchain.of(project).antt() ?: return
        FileDocumentManager.getInstance().saveDocument(editor.document)
        val selection = editor.selectionModel
        val place = AnttInfo.place(editor.document, if (selection.hasSelection()) selection.selectionStart else editor.caretModel.offset, if (selection.hasSelection()) selection.selectionEnd else 0)
        val stamp = editor.document.modificationStamp
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, RattleBundle.message("antt.check.asking.antt"), true) {
            override fun run(indicator: ProgressIndicator) {
                val file = File(virtual.path)
                val result = AnttTool.run(antt, file.parentFile, listOf("info", "--json", "${file.name}:$place"), 120, indicator)
                val text = when {
                    result == null -> RattleBundle.message("antt.check.antt.cant.be.started")
                    result.timedOut -> RattleBundle.message("antt.check.antt.didnt.answer.in.two.minutes")
                    else -> AnttInfo.parse(result.stdout) ?: result.stderr.lines().lastOrNull { it.isNotBlank() && !it.startsWith("antt: cache:") } ?: RattleBundle.message("antt.check.antt.has.nothing.to.say.of.this")
                }
                ApplicationManager.getApplication().invokeLater {
                    if (!editor.isDisposed && editor.document.modificationStamp == stamp) show(editor, text)
                }
            }
        })
    }

    private fun show(editor: Editor, text: String) {
        val html = "<html><pre>" + StringUtil.escapeXmlEntities(text) + "</pre></html>"
        HintManager.getInstance().showInformationHint(editor, html)
    }
}
