package ai.dev.tools.rattle.antt.parser

import ai.dev.tools.rattle.antt.lexer.AnttLexer
import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttElement
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.lang.AnttLanguage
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

class AnttParser : PsiParser {
    override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
        val file = builder.mark()
        while (!builder.eof()) builder.advanceLexer()
        file.done(root)
        return builder.treeBuilt
    }
}

class AnttParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = AnttLexer()

    override fun createParser(project: Project?): PsiParser = AnttParser()

    override fun getFileNodeType(): IFileElementType = FILE

    override fun getCommentTokens(): TokenSet = AnttTokens.COMMENTS

    override fun getStringLiteralElements(): TokenSet = TokenSet.create(AnttTokens.TEXT)

    override fun createElement(node: ASTNode): PsiElement = AnttElement(node)

    override fun createFile(viewProvider: FileViewProvider): PsiFile = AnttFile(viewProvider)

    companion object {
        @JvmField val FILE = IFileElementType("ANTT_FILE", AnttLanguage)
    }
}
