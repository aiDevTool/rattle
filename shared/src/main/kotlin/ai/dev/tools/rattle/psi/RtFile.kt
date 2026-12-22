package ai.dev.tools.rattle.psi

import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.lang.RattleLanguage
import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTNode
import com.intellij.openapi.fileTypes.FileType
import ai.dev.tools.rattle.resolve.RtReferences
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiReference

class RtFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, RattleLanguage), RtItemsOwner {
    override fun getFileType(): FileType = RattleFileType

    override fun toString(): String = "Rattle File"
}

/** A node of a Rattle file's tree. */
open class RtElement(node: ASTNode) : ASTWrapperPsiElement(node) {
    /** The names in it that refer to something: a path's last name, a field's, a label's or a lifetime's. */
    override fun getReferences(): Array<PsiReference> = RtReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    override fun toString(): String = node.elementType.toString()
}
