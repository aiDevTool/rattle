package ai.dev.tools.rattle.antt.parser

import ai.dev.tools.rattle.antt.lexer.AnttTokens
import ai.dev.tools.rattle.antt.psi.AnttElementTypes
import ai.dev.tools.rattle.lang.RattleSharedBundle
import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/**
 * AnTT's parser for an editor: declarations, the blocks of the offside rule, and brackets.
 *
 * Layout is as in `antt/crates/antt-elab/src/layout.rs`. A `where` or a `mutual` opens a block at the
 * column of the token after it, unless that token starts a line no further right than the block around it.
 * A line that starts at a block's column starts a new declaration there, and one further left closes it.
 * Any other line continues the declaration above it.
 */
class AnttParsing(private val b: PsiBuilder) {
    private val text: CharSequence = b.originalText

    /** Where the last token that was read ends, or -1 before the first. */
    private var previousEnd = -1

    private fun at(type: IElementType): Boolean = b.tokenType === type

    private fun advance() {
        previousEnd = b.currentOffset + (b.tokenText?.length ?: 0)
        b.advanceLexer()
    }

    private fun eat(type: IElementType): Boolean {
        if (b.tokenType !== type) return false
        advance()
        return true
    }

    private fun column(): Int {
        val offset = b.currentOffset
        var start = offset
        while (start > 0 && text[start - 1] != '\n') start--
        return Character.codePointCount(text, start, offset)
    }

    /** Whether the token here is the first of its line. */
    private fun headsALine(): Boolean {
        if (previousEnd < 0) return true
        for (i in previousEnd until b.currentOffset) if (text[i] == '\n') return true
        return false
    }

    /** Whether the declaration that started at [start] in a block at [indent] ends before the token here. */
    private fun endsDeclaration(indent: Int, start: Int): Boolean =
        b.eof() || (b.currentOffset != start && headsALine() && column() <= indent)

    fun file() {
        block(0)
        // What stands left of the first declaration's column, or after an unmatched closer.
        while (!b.eof()) {
            val stray = b.mark()
            advance()
            stray.error(RattleSharedBundle.message("antt.parser.unexpected.token"))
        }
    }

    /** The text of one clause of a Rattle file: a term, or the `from .. use ..` of a `ghost` block. */
    fun fragment() {
        if (b.eof()) return
        if (at(AnttTokens.FROM) || at(AnttTokens.USE)) {
            block(0)
        } else {
            val term = b.mark()
            while (!b.eof()) item(Int.MIN_VALUE, -1)
            term.done(AnttElementTypes.TERM)
        }
    }

    private fun block(indent: Int) {
        while (!b.eof() && column() >= indent) {
            val before = b.currentOffset
            declaration(indent)
            if (b.currentOffset == before) break
        }
    }

    private fun declaration(indent: Int) {
        val start = b.currentOffset
        val whole = b.mark()
        while (MARKS.contains(b.tokenType)) advance()
        val kind = when (b.tokenType) {
            AnttTokens.USE, AnttTokens.FROM -> {
                use(indent, start)
                AnttElementTypes.USE_DECL
            }
            AnttTokens.MOD, AnttTokens.MODULE -> {
                val kind = if (at(AnttTokens.MOD)) AnttElementTypes.MOD_DECL else AnttElementTypes.MODULE_DECL
                advance()
                if (!eat(AnttTokens.UNDERSCORE)) definedName()
                rest(indent, start)
                kind
            }
            AnttTokens.DATA, AnttTokens.RECORD -> {
                // `record { a = 1 }` at the start of a line is a term.
                if (at(AnttTokens.RECORD) && b.lookAhead(1) !== AnttTokens.NAME) {
                    rest(indent, start)
                    AnttElementTypes.CLAUSE
                } else {
                    val kind = if (at(AnttTokens.DATA)) AnttElementTypes.DATA_DECL else AnttElementTypes.RECORD_DECL
                    advance()
                    definedName()
                    rest(indent, start)
                    kind
                }
            }
            AnttTokens.MUTUAL -> {
                advance()
                innerBlock(indent)
                AnttElementTypes.MUTUAL_DECL
            }
            AnttTokens.OPEN -> {
                advance()
                rest(indent, start)
                AnttElementTypes.OPEN_DECL
            }
            AnttTokens.INFIX, AnttTokens.INFIXL, AnttTokens.INFIXR -> {
                advance()
                rest(indent, start)
                AnttElementTypes.FIXITY_DECL
            }
            AnttTokens.UNFOLDING -> {
                advance()
                rest(indent, start)
                AnttElementTypes.UNFOLDING_DECL
            }
            AnttTokens.RULESET -> {
                advance()
                definedName()
                rest(indent, start)
                AnttElementTypes.RULESET_DECL
            }
            else -> {
                if (atSignature()) {
                    signature(indent, start)
                    AnttElementTypes.SIGNATURE
                } else {
                    rest(indent, start)
                    AnttElementTypes.CLAUSE
                }
            }
        }
        whole.done(kind)
    }

    /** A name where it is declared. */
    private fun definedName() {
        if (!at(AnttTokens.NAME)) return
        val name = b.mark()
        advance()
        name.done(AnttElementTypes.DEFINED_NAME)
    }

    /** `names [as alias] [{levels}] :` */
    private fun atSignature(): Boolean {
        var steps = 0
        while (b.lookAhead(steps) === AnttTokens.NAME || b.lookAhead(steps) === AnttTokens.NUMERAL) steps++
        if (steps == 0) return false
        if (b.lookAhead(steps) === AnttTokens.AS && b.lookAhead(steps + 1) === AnttTokens.NAME) steps += 2
        if (b.lookAhead(steps) === AnttTokens.LBRACE) {
            steps++
            while (true) {
                val type = b.lookAhead(steps) ?: return false
                steps++
                if (type === AnttTokens.RBRACE) break
                if (type === AnttTokens.LBRACE || type === AnttTokens.COLON || type === AnttTokens.EQ) return false
            }
        }
        return b.lookAhead(steps) === AnttTokens.COLON
    }

    private fun signature(indent: Int, start: Int) {
        while (at(AnttTokens.NAME) || at(AnttTokens.NUMERAL)) {
            if (at(AnttTokens.NAME)) definedName() else advance()
        }
        if (eat(AnttTokens.AS)) definedName()
        if (at(AnttTokens.LBRACE)) item(indent, start)
        eat(AnttTokens.COLON)
        if (!endsDeclaration(indent, start)) {
            val type = b.mark()
            while (!endsDeclaration(indent, start) && !at(AnttTokens.WHERE)) item(indent, start)
            type.done(AnttElementTypes.TERM)
        }
        rest(indent, start)
    }

    /** `from a.b {𝓁} use c, d as e`, `use a.b {𝓁} as c` or `use a.b.{c, d}` */
    private fun use(indent: Int, start: Int) {
        val isFrom = at(AnttTokens.FROM)
        advance()
        if (at(AnttTokens.NAME) || at(AnttTokens.PACKAGE)) {
            val path = b.mark()
            pathSegment()
            while (at(AnttTokens.DOT) && (b.lookAhead(1) === AnttTokens.NAME)) {
                advance()
                pathSegment()
            }
            path.done(AnttElementTypes.MODULE_PATH)
        }
        if (at(AnttTokens.LBRACE)) item(indent, start)
        if (isFrom) {
            if (eat(AnttTokens.USE)) {
                while (!endsDeclaration(indent, start)) {
                    if (at(AnttTokens.NAME)) importItem() else item(indent, start)
                }
            }
        } else if (at(AnttTokens.AS) && b.lookAhead(1) === AnttTokens.NAME) {
            advance()
            definedName()
        }
        rest(indent, start)
    }

    private fun pathSegment() {
        if (at(AnttTokens.NAME)) {
            val name = b.mark()
            advance()
            name.done(AnttElementTypes.NAME_REF)
        } else {
            advance()
        }
    }

    private fun importItem() {
        val whole = b.mark()
        val name = b.mark()
        advance()
        name.done(AnttElementTypes.NAME_REF)
        if (at(AnttTokens.AS) && b.lookAhead(1) === AnttTokens.NAME) {
            advance()
            definedName()
        }
        whole.done(AnttElementTypes.IMPORT_ITEM)
    }

    /** The rest of a declaration, with the block of its `where` if it has one. */
    private fun rest(indent: Int, start: Int) {
        while (!endsDeclaration(indent, start)) {
            if (at(AnttTokens.WHERE)) {
                advance()
                innerBlock(indent)
                return
            }
            item(indent, start)
        }
    }

    /** The block after a `where` or a `mutual`, if what follows opens one. */
    private fun innerBlock(indent: Int) {
        if (b.eof()) return
        val column = column()
        if (headsALine() && column <= indent) return
        val whole = b.mark()
        block(column)
        whole.done(AnttElementTypes.BLOCK)
    }

    /** A token, or a bracket with all up to the one that closes it. */
    private fun item(indent: Int, start: Int) {
        when (val type = b.tokenType) {
            AnttTokens.LPAREN -> group(AnttTokens.RPAREN, AnttElementTypes.PARENTHESES, indent, start)
            AnttTokens.LBRACE -> group(AnttTokens.RBRACE, AnttElementTypes.BRACES, indent, start)
            AnttTokens.LBRACK -> group(AnttTokens.RBRACK, AnttElementTypes.BRACKETS, indent, start)
            AnttTokens.LINSTANCE -> group(AnttTokens.RINSTANCE, AnttElementTypes.INSTANCE_BRACES, indent, start)
            AnttTokens.HOLE_OPEN -> group(AnttTokens.HOLE_CLOSE, AnttElementTypes.HOLE_BRACES, indent, start)
            AnttTokens.NAME -> {
                val name = b.mark()
                advance()
                name.done(AnttElementTypes.NAME_REF)
            }
            AnttTokens.RPAREN, AnttTokens.RBRACE, AnttTokens.RBRACK, AnttTokens.RINSTANCE, AnttTokens.HOLE_CLOSE -> {
                val stray = b.mark()
                advance()
                stray.error(RattleSharedBundle.message("antt.parser.unmatched", (type as? ai.dev.tools.rattle.antt.lexer.AnttTokenType)?.spelling))
            }
            else -> advance()
        }
    }

    private fun group(closer: IElementType, kind: IElementType, indent: Int, start: Int) {
        val whole = b.mark()
        advance()
        while (!b.eof() && !at(closer)) {
            // Only a closer may stand this far left inside a bracket. Any other line ends the declaration, so
            // that an error in half-written text stops there.
            if (endsDeclaration(indent, start) && !CLOSERS.contains(b.tokenType)) break
            // `{! a }` is closed by a plain brace too.
            if (kind === AnttElementTypes.HOLE_BRACES && at(AnttTokens.RBRACE)) break
            if (CLOSERS.contains(b.tokenType)) break
            item(indent, start)
        }
        if (!eat(closer) && !(kind === AnttElementTypes.HOLE_BRACES && eat(AnttTokens.RBRACE))) {
            b.error(RattleSharedBundle.message("antt.parser.expected", (closer as ai.dev.tools.rattle.antt.lexer.AnttTokenType).spelling))
        }
        whole.done(kind)
    }

    companion object {
        private val MARKS = TokenSet.create(
            AnttTokens.INSTANCE, AnttTokens.PATTERN, AnttTokens.UNFOLDABLE, AnttTokens.ABBREV, AnttTokens.AXIOM,
            AnttTokens.PUB,
        )
        private val CLOSERS = TokenSet.create(
            AnttTokens.RPAREN, AnttTokens.RBRACE, AnttTokens.RBRACK, AnttTokens.RINSTANCE, AnttTokens.HOLE_CLOSE,
        )
    }
}
