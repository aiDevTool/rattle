package ai.dev.tools.rattle.editor

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.lexer.RtTokens
import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

class RattleBraceMatcher : PairedBraceMatcher {
    override fun getPairs(): Array<BracePair> = PAIRS

    override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean =
        contextType == null || ALLOWED_AFTER.contains(contextType)

    override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset

    companion object {
        private val PAIRS = arrayOf(
            BracePair(RtTokens.LBRACE, RtTokens.RBRACE, true),
            BracePair(RtTokens.LPAREN, RtTokens.RPAREN, false),
            BracePair(RtTokens.LBRACKET, RtTokens.RBRACKET, false),
        )
        private val ALLOWED_AFTER = TokenSet.orSet(
            RtTokens.COMMENTS,
            TokenSet.create(
                TokenType.WHITE_SPACE, RtTokens.SEMICOLON, RtTokens.COMMA, RtTokens.RPAREN, RtTokens.RBRACKET,
                RtTokens.RBRACE, RtTokens.LBRACE, RtTokens.ANTT_CODE,
            ),
        )
    }
}

class AnttBraceMatcher : PairedBraceMatcher {
    override fun getPairs(): Array<BracePair> = PAIRS

    override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean =
        contextType == null || contextType === TokenType.WHITE_SPACE || AnttTokens.COMMENTS.contains(contextType) ||
            contextType === AnttTokens.RPAREN || contextType === AnttTokens.RBRACE ||
            contextType === AnttTokens.RINSTANCE || contextType === AnttTokens.COMMA ||
            contextType === AnttTokens.SEMICOLON

    override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset

    companion object {
        private val PAIRS = arrayOf(
            BracePair(AnttTokens.LPAREN, AnttTokens.RPAREN, false),
            BracePair(AnttTokens.LBRACE, AnttTokens.RBRACE, false),
            BracePair(AnttTokens.LINSTANCE, AnttTokens.RINSTANCE, false),
            BracePair(AnttTokens.LBRACK, AnttTokens.RBRACK, false),
            BracePair(AnttTokens.HOLE_OPEN, AnttTokens.HOLE_CLOSE, false),
        )
    }
}
