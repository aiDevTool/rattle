package ai.dev.tools.rattle.parser

import ai.dev.tools.rattle.lang.RattleLanguage
import ai.dev.tools.rattle.lexer.RattleLexer
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtPsiElements
import ai.dev.tools.rattle.psi.RtFile
import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet

class RattleParser : PsiParser {
    override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
        val file = builder.mark()
        val parsing = RtParsing(builder)
        parsing.isTemplate = RtParsing.isReadingTemplate
        parsing.file()
        file.done(root)
        return builder.treeBuilt
    }
}

class RattleParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = RattleLexer()

    override fun createParser(project: Project?): PsiParser = RattleParser()

    override fun getFileNodeType(): IFileElementType = FILE

    override fun getCommentTokens(): TokenSet = RtTokens.COMMENTS

    override fun getStringLiteralElements(): TokenSet = RtTokens.STRING_LITERALS

    override fun createElement(node: ASTNode): PsiElement = RtPsiElements.create(node)

    override fun createFile(viewProvider: FileViewProvider): PsiFile = RtFile(viewProvider)

    companion object {
        @JvmField val FILE = IFileElementType("RATTLE_FILE", RattleLanguage)
    }
}
