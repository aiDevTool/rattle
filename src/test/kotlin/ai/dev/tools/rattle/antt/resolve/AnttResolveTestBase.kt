package ai.dev.tools.rattle.antt.resolve

import ai.dev.tools.rattle.testutil.Marked
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase

abstract class AnttResolveTestBase : BasePlatformTestCase() {
    protected fun place(target: PsiElement): Marked.Place {
        val path = target.containingFile.virtualFile.path.removePrefix("/src/")
        if (target is PsiFile) return Marked.Place(path, 0)
        return Marked.Place(path, (target as? PsiNameIdentifierOwner)?.nameIdentifier?.textOffset ?: target.textOffset)
    }

    protected fun targets(file: PsiFile, offset: Int): List<PsiElement> {
        val reference = file.findReferenceAt(offset) ?: return emptyList()
        return if (reference is PsiPolyVariantReference) {
            reference.multiResolve(false).mapNotNull { it.element }
        } else {
            listOfNotNull(reference.resolve())
        }
    }

    /** The project file of a library `name` with its sources in `src/`. */
    protected fun library(folder: String, name: String, mounts: Map<String, String> = emptyMap(), src: String? = null) {
        val entries = mounts.entries.joinToString(", ") { "\"${it.key}\": \"${it.value}\"" }
        val source = src?.let { ", \"src\": \"$it\"" }.orEmpty()
        myFixture.addFileToProject("$folder/antt-project.json", "{\"name\": \"$name\"$source, \"mounts\": {$entries}}")
    }

    /**
     * Each `⟦name⟧` of the files has to name the `⟪name⟫`, or nothing if no declaration is marked. A `⟪` at
     * the start of a file marks the file. A lone file is `demo/src/Lib.antt` of the library `demo`.
     */
    protected fun check(vararg files: Pair<String, String>) {
        val marked = Marked(files.map { it.first to it.second.trimIndent() })
        assertTrue("no ⟦reference⟧ is marked", marked.references.isNotEmpty())
        val psi = marked.texts.associate { (path, text) -> path to myFixture.addFileToProject(path, text) }
        for (reference in marked.references) {
            val found = targets(psi.getValue(reference.path), reference.offset).map(::place)
            val text = marked.texts.first { it.first == reference.path }.second
            val line = text.substring(0, reference.offset).count { it == '\n' } + 1
            assertEquals("the reference at ${reference.path}:$line", marked.declarations.toSet(), found.toSet())
        }
    }

    protected fun check(text: String) {
        library("demo", "demo")
        check("demo/src/Lib.antt" to text)
    }
}
