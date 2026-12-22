package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * Formats the files of Rattle's own repository, which its own formatter has laid out, and counts the lines
 * whose indent changes. None should.
 */
class RattleFormatterCorpusTest : BasePlatformTestCase() {
    private val folders = listOf("rattle")

    private fun describe(file: PsiFile, offset: Int): String {
        var element: PsiElement? = file.findElementAt(offset)
        while (element is PsiWhiteSpace) element = element.nextSibling ?: element.parent
        val leaf = element ?: return "?"
        // The highest node that begins at this token, under the one that holds it.
        var top: PsiElement = leaf
        while (top.parent != null && top.parent !is PsiFile && top.parent.textRange.startOffset == top.textRange.startOffset) top = top.parent
        return "${top.parent?.node?.elementType}>${top.node.elementType}(${leaf.node.elementType})"
    }

    private fun sources(): List<File> {
        val root = Corpus.root ?: return emptyList()
        return folders.flatMap { folder ->
            root.resolve(folder).walkTopDown()
                // The programs of the language's reference are written by hand, not laid out by the formatter.
                .onEnter { it.path.removePrefix(root.path) != "/rattle/reference" }
                .filter { it.isFile && it.extension == "rt" }.sortedBy(File::getPath).toList()
        }
    }

    /** The text with no indent on the lines that begin between tokens. A line inside a comment, a text or a clause stays. */
    private fun flattened(file: PsiFile): String {
        val text = file.text
        val result = StringBuilder()
        var offset = 0
        for (line in text.split('\n')) {
            val start = file.findElementAt(offset)
            val inMacro = generateSequence(start) { it.parent }.any { it.node?.elementType === RtElementTypes.TOKEN_TREE }
            val between = !inMacro && (offset == 0 || start is PsiWhiteSpace || start?.textRange?.startOffset == offset)
            if (offset > 0) result.append('\n')
            result.append(if (between) line.trimStart(' ') else line)
            offset += line.length + 1
        }
        return result.toString()
    }

    private fun run(flatten: Boolean) {
        val sources = sources()
        if (sources.isEmpty()) {
            println("no corpus")
            return
        }
        var lines = 0
        var changedLines = 0
        var changedFiles = 0
        val kinds = HashMap<String, Int>()
        val samples = HashMap<String, String>()
        val started = System.currentTimeMillis()
        for ((index, source) in sources.withIndex()) {
            val before = source.readText()
            if ('\t' in before || '\r' in before) continue
            val file = myFixture.addFileToProject("c$index/${source.name}", before)
            // What each line begins with, before the tree is changed.
            val was = before.lines()
            val starts = was.runningFold(0) { offset, line -> offset + line.length + 1 }
            val kindOf = was.indices.map { line -> if (was[line].isBlank()) "" else describe(file, starts[line] + (was[line].length - was[line].trimStart().length)) }
            if (flatten) {
                val flat = flattened(file)
                WriteCommandAction.runWriteCommandAction(project) {
                    val document = com.intellij.psi.PsiDocumentManager.getInstance(project).getDocument(file)!!
                    document.setText(flat)
                    com.intellij.psi.PsiDocumentManager.getInstance(project).commitDocument(document)
                }
            }
            // As Reformat Code does it: by the text's range.
            WriteCommandAction.runWriteCommandAction(project) { CodeStyleManager.getInstance(project).reformatText(file, 0, file.textLength) }
            val now = file.text.lines()
            lines += was.size
            if (was.size != now.size) {
                changedFiles++
                kinds.merge("LINES ${source.name} ${was.size}→${now.size}", 1, Int::plus)
                continue
            }
            var changed = false
            for (line in was.indices) {
                if (was[line] == now[line]) continue
                changed = true
                changedLines++
                val delta = (now[line].length - now[line].trimStart().length) - (was[line].length - was[line].trimStart().length)
                val key = "${kindOf[line]} ${if (delta > 0) "+" else ""}$delta"
                kinds.merge(key, 1, Int::plus)
                samples.putIfAbsent(key, "${source.path.substringAfter("rattle-lang/")}:${line + 1}: ${was.getOrNull(line - 1)?.trim()?.take(60)} ⏎ ${was[line].trim().take(70)}")
            }
            if (changed) changedFiles++
            WriteCommandAction.runWriteCommandAction(project) { file.delete() }
        }
        val what = if (flatten) "from no indent" else "as written"
        println("Formatter $what: ${sources.size} files, $lines lines, $changedLines lines changed in $changedFiles files, ${System.currentTimeMillis() - started} ms")
        for ((key, count) in kinds.entries.sortedByDescending { it.value }.take(30)) println("  $count × $key   e.g. ${samples[key]}")
        assertTrue(sources.size > 50)
        assertTrue("changed $changedLines of $lines lines", changedLines * 10000 <= lines * TOLERANCE)
    }

    fun `test formatting leaves the corpus as it is`() = run(flatten = false)

    fun `test formatting gives the corpus its indents back`() = run(flatten = true)

    private companion object {
        /** How many lines of ten thousand may differ. */
        const val TOLERANCE = 1
    }
}
