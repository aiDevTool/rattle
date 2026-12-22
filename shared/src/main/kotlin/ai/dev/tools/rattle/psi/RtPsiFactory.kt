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

    /** How a name is written: a keyword as a raw name, such as `r#type`, where the language has one. */
    fun spell(name: String): String = if (name in RtTokens.KEYWORDS && name !in RtTokens.NEVER_RAW) "r#$name" else name

    /** A name's token. */
    fun createIdentifier(project: Project, name: String): PsiElement {
        val function = PsiTreeUtil.findChildOfType(createFile(project, "fn ${spell(name)}() {}"), RtFunction::class.java)
        return function?.nameIdentifier ?: error("'$name' is no name")
    }

    /** The token of a lifetime or a label, such as `'a`. */
    fun createLifetime(project: Project, name: String): PsiElement {
        val spelled = if (name.startsWith("'")) name else "'$name"
        val parameter = PsiTreeUtil.findChildOfType(createFile(project, "fn f<$spelled>() {}"), RtLifetimeParameter::class.java)
        return parameter?.nameIdentifier ?: error("'$name' is no lifetime")
    }

    /** A field of a struct's pattern, such as `x: a`. */
    fun createFieldPattern(project: Project, text: String): PsiElement {
        val file = createFile(project, "fn f() { let S { $text } = s; }")
        return PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.FIELD_PAT }.firstOrNull()
            ?: error("'$text' is no field's pattern")
    }

    /** A field of a struct's literal, such as `x: a`. */
    fun createLiteralField(project: Project, text: String): PsiElement {
        val file = createFile(project, "fn f() { S { $text }; }")
        return PsiTreeUtil.collectElements(file) { it.node.elementType === RtElementTypes.STRUCT_LITERAL_FIELD }.firstOrNull()
            ?: error("'$text' is no field")
    }
}
