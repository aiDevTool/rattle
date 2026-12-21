package ai.dev.tools.rattle.psi

import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.lexer.RtTokens
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil

/** Makes pieces of Rattle's tree from text. */
object RtPsiFactory {
    fun createFile(project: Project, text: String): RtFile =
        PsiFileFactory.getInstance(project).createFileFromText("dummy.rt", RattleFileType, text) as RtFile

    /** A name's token. A keyword is written as a raw name, such as `r#type`, where the language has one. */
    fun createIdentifier(project: Project, name: String): PsiElement {
        val spelled = if (name in RtTokens.KEYWORDS && name !in RtTokens.NEVER_RAW) "r#$name" else name
        val function = PsiTreeUtil.findChildOfType(createFile(project, "fn $spelled() {}"), RtFunction::class.java)
        return function?.nameIdentifier ?: error("'$name' is no name")
    }
}
