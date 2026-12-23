package ai.dev.tools.rattle.tools

import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.formatting.service.AsyncDocumentFormattingService
import com.intellij.formatting.service.AsyncFormattingRequest
import com.intellij.formatting.service.FormattingService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiFile
import java.io.File
import java.util.EnumSet

/**
 * Reformat Code by the tools' own formatters, where Settings ask for that and the tool is found:
 * `rattle_format FILE` (Rattle's `tools/format`) for a file of Rattle and `antt fmt --stdout FILE` for
 * one of AnTT. The first writes its file in place, so each is given a copy of the editor's text, in a
 * folder of its own. A text that the tool refuses is left as it is, with the tool's words in a notification.
 */
class RattleExternalFormattingService : AsyncDocumentFormattingService() {
    override fun getFeatures(): Set<FormattingService.Feature> = EnumSet.noneOf(FormattingService.Feature::class.java)

    override fun canFormat(file: PsiFile): Boolean = commandFor(file.project, file) != null

    override fun getNotificationGroupId(): String = GROUP

    override fun getName(): String = RattleBundle.message("external.format.rattles.formatters")

    override fun createFormattingTask(request: AsyncFormattingRequest): FormattingTask? {
        val file = request.context.containingFile
        val words = commandFor(file.project, file) ?: return null
        val name = file.originalFile.virtualFile?.name ?: file.name
        val text = request.documentText
        return object : FormattingTask {
            @Volatile
            private var handler: CapturingProcessHandler? = null

            override fun run() {
                when (val result = format(words, name, text) { handler = it }) {
                    is Formatted.Text -> request.onTextReady(result.text)
                    is Formatted.Refused -> request.onError(RattleBundle.message("external.format.left.the.file.as.it.is", words.first().substringAfterLast('/')), result.words)
                }
            }

            override fun cancel(): Boolean {
                handler?.destroyProcess()
                return true
            }

            override fun isRunUnderProgress(): Boolean = true
        }
    }

    sealed class Formatted {
        class Text(val text: String) : Formatted()
        class Refused(val words: String) : Formatted()
    }

    companion object {
        const val GROUP = "Rattle"

        /** `antt fmt --stdout` prints the text and leaves the file; `rattle_format` writes the file. */
        private const val STDOUT = "--stdout"

        /** The tool's words for a file, without the file itself, or nothing where the plugin's formatter is to do it. */
        fun commandFor(project: Project, file: PsiFile): List<String>? {
            val toolchain = RattleToolchain.of(project)
            if (!toolchain.settings.formatWithTools) return null
            return when (file) {
                is RtFile -> toolchain.format()?.let { listOf(it.path) }
                is AnttFile -> toolchain.antt()?.let { listOf(it.path, "fmt", STDOUT) }
                else -> null
            }
        }

        /** Runs the tool on a copy of [text] in a folder of its own, under the file's name. */
        fun format(words: List<String>, name: String, text: String, started: (CapturingProcessHandler) -> Unit = {}): Formatted {
            val folder = FileUtil.createTempDirectory("rattle-format", null, true)
            try {
                val copy = File(folder, name)
                copy.writeText(text, Charsets.UTF_8)
                val line = GeneralCommandLine(words + copy.path).withWorkingDirectory(folder.toPath()).withCharset(Charsets.UTF_8)
                val handler = CapturingProcessHandler(line)
                started(handler)
                val output = handler.runProcess(60_000)
                if (output.isTimeout) return Formatted.Refused(RattleBundle.message("external.format.it.didnt.end.in.a.minute"))
                if (output.exitCode != 0) {
                    val said = (output.stderr.trim() + "\n" + output.stdout.trim()).trim().replace(copy.path, name)
                    return Formatted.Refused(said.ifEmpty { RattleBundle.message("external.format.it.ended.with.status", output.exitCode) })
                }
                return Formatted.Text(if (STDOUT in words) output.stdout else copy.readText(Charsets.UTF_8))
            } catch (error: com.intellij.execution.ExecutionException) {
                return Formatted.Refused(error.message ?: RattleBundle.message("external.format.it.cant.be.started"))
            } finally {
                FileUtil.delete(folder)
            }
        }
    }
}
