package ai.dev.tools.rattle.macros

import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.testutil.Corpus
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

/** The calls of macros in Rattle's own library, from a checkout of its repository: how many the plugin can run. */
class RtMacroCorpusTest : BasePlatformTestCase() {
    private val crates = listOf("core", "alloc", "std", "heap", "os", "access", "global")

    private val library: File? = Corpus.root?.resolve("rattle/library")?.takeIf { it.isDirectory }

    private fun addLibrary(): List<PsiFile> {
        val library = library ?: return emptyList()
        val added = ArrayList<PsiFile>()
        for (crate in crates) {
            val folder = library.resolve(crate)
            myFixture.addFileToProject("library/$crate/BUILD.bazel", folder.resolve("BUILD.bazel").readText())
            folder.resolve("src").walkTopDown().filter { it.isFile && it.extension == "rt" }.sortedBy { it.path }.forEach {
                added += myFixture.addFileToProject("library/$crate/src/${it.relativeTo(folder.resolve("src")).path}", it.readText())
            }
        }
        return added
    }

    fun `test the library's calls of its macros expand to code that parses`() {
        if (library == null) return println("no corpus")
        val files = addLibrary()
        var calls = 0
        var known = 0
        var expanded = 0
        var clean = 0
        val unmatched = HashMap<String, Int>()
        val broken = HashMap<String, String>()
        val started = System.currentTimeMillis()
        for (file in files) {
            for (call in PsiTreeUtil.collectElements(file, RtMacroExpansions::isCall)) {
                calls++
                val name = PsiTreeUtil.getChildOfType(call, RtPath::class.java)?.referenceName ?: "?"
                if (RtMacroExpansions.macroOf(call) == null) continue
                known++
                val expansion = RtMacroExpansions.of(call)
                if (expansion == null) {
                    if (unmatched.merge(name, 1, Int::plus) == 1) broken[name] = "no rule fits: " + call.text.take(160).replace('\n', ' ')
                    continue
                }
                expanded++
                val error = PsiTreeUtil.findChildOfType(expansion.file, PsiErrorElement::class.java)
                if (error == null) {
                    clean++
                } else if (name !in broken) {
                    val text = expansion.file.text
                    broken[name] = "${error.errorDescription} at: " + text.substring(maxOf(0, error.textOffset - 60), minOf(text.length, error.textOffset + 40)).replace('\n', ' ')
                }
            }
        }
        fun share(part: Int, whole: Int) = if (whole == 0) 0 else part * 100 / whole
        println("calls: $calls, of the code's own macros: $known")
        println("expanded: $expanded of $known (${share(expanded, known)}%), and parsed cleanly: $clean (${share(clean, known)}%)")
        println("in ${System.currentTimeMillis() - started} ms")
        println("no rule fits: " + unmatched.entries.sortedByDescending { it.value }.take(40).joinToString { "${it.key}×${it.value}" })
        println("don't parse:\n" + broken.entries.take(40).joinToString("\n") { "  ${it.key}: ${it.value}" })
        assertTrue("expanded: ${share(expanded, known)}%", share(expanded, known) >= EXPANDED)
        assertTrue("parsed: ${share(clean, known)}%", share(clean, known) >= CLEAN)
    }

    private companion object {
        /** The least shares, in percent, of the calls of the library's own macros that expand, and that parse then. */
        const val EXPANDED = 97
        const val CLEAN = 97
    }
}
