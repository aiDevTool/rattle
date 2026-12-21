package ai.dev.tools.rattle.antt.psi

import ai.dev.tools.rattle.lang.AnttFileType
import ai.dev.tools.rattle.lang.AnttLanguage
import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTNode
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider

class AnttFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, AnttLanguage) {
    override fun getFileType(): FileType = AnttFileType

    override fun toString(): String = "AnTT File"
}

/** A node of an AnTT file's tree. */
open class AnttElement(node: ASTNode) : ASTWrapperPsiElement(node) {
    override fun toString(): String = node.elementType.toString()
}
