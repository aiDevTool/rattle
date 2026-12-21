package ai.dev.tools.rattle.psi

import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.lang.RattleLanguage
import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTNode
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider

class RtFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, RattleLanguage), RtItemsOwner {
    override fun getFileType(): FileType = RattleFileType

    override fun toString(): String = "Rattle File"
}

/** A node of a Rattle file's tree. */
open class RtElement(node: ASTNode) : ASTWrapperPsiElement(node) {
    override fun toString(): String = node.elementType.toString()
}
