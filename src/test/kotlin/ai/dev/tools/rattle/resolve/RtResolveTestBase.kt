package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.testutil.Marked
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase

abstract class RtResolveTestBase : BasePlatformTestCase() {
    /** Where a declaration is, as the tests mark it: at its name, or for a file at its start. */
    protected fun place(target: PsiElement): Marked.Place {
        val file = target.containingFile
        val path = file.virtualFile.path.removePrefix("/src/")
        if (target is PsiFile) return Marked.Place(path, 0)
        val offset = (target as? PsiNameIdentifierOwner)?.nameIdentifier?.textOffset
            ?: target.node.findChildByType(ai.dev.tools.rattle.lexer.RtTokens.SELF_VALUE)?.startOffset
            ?: target.textOffset
        return Marked.Place(path, offset)
    }

    protected fun addFiles(marked: Marked): Map<String, PsiFile> =
        marked.texts.associate { (path, text) -> path to myFixture.addFileToProject(path, text) }

    protected fun targets(file: PsiFile, offset: Int): List<PsiElement> {
        val reference = file.findReferenceAt(offset) ?: return emptyList()
        return if (reference is PsiPolyVariantReference) {
            reference.multiResolve(false).mapNotNull { it.element }
        } else {
            listOfNotNull(reference.resolve())
        }
    }

    /**
     * Each `⟦name⟧` of the files has to name the `⟪name⟫`, or nothing if no declaration is marked. A lone file
     * is `lib.rt`.
     */
    protected fun check(vararg files: Pair<String, String>) {
        val marked = Marked(files.toList())
        assertTrue("no ⟦reference⟧ is marked", marked.references.isNotEmpty())
        val psi = addFiles(marked)
        for (reference in marked.references) {
            val found = targets(psi.getValue(reference.path), reference.offset).map(::place)
            val text = marked.texts.first { it.first == reference.path }.second
            val line = text.substring(0, reference.offset).count { it == '\n' } + 1
            assertEquals("the reference at ${reference.path}:$line", marked.declarations.toSet(), found.toSet())
        }
    }

    protected fun check(text: String) = check("lib.rt" to text.trimIndent())
}
