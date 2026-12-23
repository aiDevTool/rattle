package ai.dev.tools.rattle.antt

import ai.dev.tools.rattle.antt.index.AnttNamesIndex
import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.lang.AnttLanguage
import ai.dev.tools.rattle.testutil.Corpus
import ai.dev.tools.rattle.testutil.lexemes
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** How long the AnTT of Rattle's repository takes to read: a sample of its forty thousand files, and its largest. */
class AnttPerformanceCorpusTest : BasePlatformTestCase() {
    fun `test reading the corpus`() {
        if (Corpus.anttFiles.isEmpty()) return println("No corpus: skipped")
        val sample = Corpus.anttFiles.filterIndexed { index, file -> index % 40 == 0 && file.length() < 4_000_000 }
        val largest = Corpus.anttFiles.filter { it.length() < 4_000_000 }.sortedByDescending { it.length() }.take(3)
        for ((title, files) in listOf("sample" to sample, "largest" to largest, "sample again" to sample)) {
            var bytes = 0L
            var lexing = 0L
            var parsing = 0L
            var naming = 0L
            var names = 0
            for (file in files) {
                val text = file.readText()
                bytes += text.length
                var at = System.nanoTime()
                AnttLexer().lexemes(text)
                lexing += System.nanoTime() - at
                at = System.nanoTime()
                val psi = PsiFileFactory.getInstance(project).createFileFromText(file.name, AnttLanguage, text, false, false)
                psi.node.firstChildNode
                parsing += System.nanoTime() - at
                at = System.nanoTime()
                names += PsiTreeUtil.findChildrenOfType(psi, AnttDefinedName::class.java).count(AnttNamesIndex::declares)
                naming += System.nanoTime() - at
            }
            val mb = bytes / 1e6
            // A file of the corpus is read once to be indexed: all of it has to take a minute or two, and no hour.
            if (title != "sample") assertTrue("$title is read at ${"%.2f".format(mb * 1e9 / (lexing + parsing + naming))} MB/s", mb * 1e9 / (lexing + parsing + naming) > 1.0)
            println(
                "AnTT $title: ${files.size} files, ${"%.1f".format(mb)} MB, $names names; lexing ${lexing / 1_000_000} ms, " +
                    "tree ${parsing / 1_000_000} ms, names ${naming / 1_000_000} ms; ${"%.1f".format(mb * 1e9 / (lexing + parsing + naming))} MB/s",
            )
        }
    }

    fun `test highlighting the largest file of a library`() {
        val library = Corpus.root?.resolve("antt/third_party/cubical")?.takeIf { it.isDirectory } ?: return println("No corpus: skipped")
        val files = library.walkTopDown().filter { it.isFile && (it.extension == "antt" || it.name == "antt-project.json") }.sortedBy { it.path }.toList()
        var at = System.currentTimeMillis()
        val added = files.associateWith { myFixture.addFileToProject("cubical/" + it.relativeTo(library).path, it.readText()) }
        val loading = System.currentTimeMillis() - at
        val largest = files.maxBy { it.length() }
        val file = added.getValue(largest)
        at = System.currentTimeMillis()
        myFixture.openFileInEditor(file.virtualFile)
        val found = myFixture.doHighlighting()
        val first = System.currentTimeMillis() - at
        val references = PsiTreeUtil.findChildrenOfType(file, ai.dev.tools.rattle.antt.psi.AnttNameRef::class.java)
        at = System.currentTimeMillis()
        val resolved = references.count { (it.reference as com.intellij.psi.PsiPolyVariantReference).multiResolve(false).isNotEmpty() }
        val resolving = System.currentTimeMillis() - at
        // A letter typed at the end: what the editor does again.
        at = System.currentTimeMillis()
        myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.textLength)
        myFixture.type("\n-- more\n")
        myFixture.doHighlighting()
        val again = System.currentTimeMillis() - at
        println(
            "AnTT ${largest.name}: ${largest.length() / 1000} kB among ${files.size} files (added in $loading ms); highlighted in $first ms " +
                "(${found.size} marks), ${references.size} names of which $resolved resolve in $resolving ms more, after typing $again ms",
        )
        // Past 2.5 MB the platform gives a file no code insight at all: nothing larger than that is ever highlighted.
        assertTrue("few names resolve: $resolved of ${references.size}", resolved * 4 > references.size)
        assertTrue("highlighting took $first ms", first < 60_000)
    }
}
