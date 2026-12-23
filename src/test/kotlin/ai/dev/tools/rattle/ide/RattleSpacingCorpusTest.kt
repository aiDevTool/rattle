package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.ide.formatter.RattleSpacingTable
import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/**
 * The spaces between the tokens of a line, in the files of Rattle's own repository, which its own formatter
 * has laid out. The formatter's table is what they show. With `-Drattle.spacing.write=FILE` the table is
 * written anew; otherwise the one in the plugin has to be the same.
 */
class RattleSpacingCorpusTest : BasePlatformTestCase() {
    private fun table(): String? {
        val root = Corpus.root ?: return null
        val sources = root.resolve("rattle").walkTopDown()
            // The programs of the language's reference are written by hand, not laid out by the formatter.
            .onEnter { it.path.removePrefix(root.path) != "/rattle/reference" }
            .filter { it.isFile && it.extension == "rt" }.sortedBy(File::getPath).toList()
        if (sources.size < 50) return null
        // By the key that says most: how often no space is written, and how often one.
        val counts = HashMap<List<String>, IntArray>()
        for (source in sources) {
            val text = source.readText()
            if ('\t' in text || '\r' in text) continue
            val file = PsiFileFactory.getInstance(project).createFileFromText("a.rt", RattleLanguage, text, false, false)
            var left: PsiElement? = PsiTreeUtil.firstChild(file)
            while (left != null) {
                val between = PsiTreeUtil.nextLeaf(left)
                val right = (if (between is PsiWhiteSpace) PsiTreeUtil.nextLeaf(between) else between) ?: break
                val gap = if (between is PsiWhiteSpace) between.text else ""
                if (left !is PsiWhiteSpace && '\n' !in gap && gap.length < 2 && left.textLength > 0 && right.textLength > 0 &&
                    !RattleSpacingTable.isKept(left.node) && !RattleSpacingTable.isKept(right.node)
                ) {
                    counts.getOrPut(RattleSpacingTable.keys(left.node, right.node)) { IntArray(2) }[gap.length]++
                }
                left = right
            }
        }
        // A few files of the tests are written by hand, so the most frequent gap is the formatter's.
        val spaces = counts.mapValues { (_, count) -> if (count[1] >= count[0]) 1 else 0 }
        val lines = ArrayList<String>()
        for ((_, sameTokens) in spaces.entries.groupBy { it.key[2] }) {
            if (sameTokens.map { it.value }.distinct().size == 1) {
                lines += "${sameTokens.first().value}\t${sameTokens.first().key[2]}"
                continue
            }
            for ((_, sameHolder) in sameTokens.groupBy { it.key[1] }) {
                if (sameHolder.map { it.value }.distinct().size == 1) {
                    lines += "${sameHolder.first().value}\t${sameHolder.first().key[1]}"
                } else {
                    for (entry in sameHolder) lines += "${entry.value}\t${entry.key[0]}"
                }
            }
        }
        return lines.sortedBy { it.substring(2) }.joinToString("\n", postfix = "\n")
    }

    fun `test the formatter's table is what the corpus shows`() {
        val table = table()
        if (table == null) {
            println("no corpus")
            return
        }
        val target = System.getProperty("rattle.spacing.write")
        if (target != null) {
            File(target).writeText(table)
            println("Spacing table: ${table.lines().size - 1} lines written to $target")
            return
        }
        val shipped = RattleSpacingTable::class.java.getResourceAsStream(RattleSpacingTable.RESOURCE)!!.bufferedReader(Charsets.UTF_8).readText()
        assertEquals(shipped, table)
    }
}
