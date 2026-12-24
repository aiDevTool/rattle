package ai.dev.tools.rattle.parser

import ai.dev.tools.rattle.lang.RattleSharedBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/**
 * Rattle's parser, after the grammar in `compiler/syntax/specs/Grammar`.
 *
 * The grammar describes only valid input. This parser reads the same language, and goes on after an error:
 * each rule that finds nothing says so and reads nothing, and each loop either reads a token or stops.
 *
 * The compiler skips a function's body and parses it apart. Here a file is one tree.
 */
class RtParsing(val b: PsiBuilder) {
    /**
     * Whether the text is a template of Structural Search, where a variable such as `_____members` may
     * stand alone in the place of a member or of a field. In code such a lone name is an error.
     */
    var isTemplate = false

    private fun atTemplateVariable(): Boolean =
        isTemplate && at(RtTokens.IDENTIFIER) && b.tokenText?.startsWith(TEMPLATE_VARIABLE_PREFIX) == true

    /** A variable that is all of a member: any member, or several of them. */
    private fun templateMember(): Boolean {
        if (!atTemplateVariable() || nth(1) === RtTokens.BANG || nth(1) === RtTokens.COLON_COLON) return false
        val start = mark()
        advance()
        start.done(RtElementTypes.TEMPLATE_MEMBER)
        return true
    }
    /** How many errors were reported, so that a rule can tell whether a part was read cleanly. */
    var errors = 0
        private set

    // Looking ahead

    fun at(type: IElementType): Boolean = b.tokenType === type

    fun atAny(types: TokenSet): Boolean = types.contains(b.tokenType)

    fun nth(steps: Int): IElementType? = b.lookAhead(steps)

    fun eof(): Boolean = b.eof()

    fun nthText(steps: Int): String? {
        if (steps == 0) return b.tokenText
        val start = b.mark()
        repeat(steps) { b.advanceLexer() }
        val text = b.tokenText
        start.rollbackTo()
        return text
    }

    /** For a word that is a keyword only in some places. */
    fun atWord(word: String): Boolean = b.tokenType === RtTokens.IDENTIFIER && b.tokenText == word

    fun nthWord(steps: Int, word: String): Boolean = nth(steps) === RtTokens.IDENTIFIER && nthText(steps) == word

    /** A clause's word, such as `spec`, is a name wherever the grammar asks for one. */
    fun isIdentifier(type: IElementType?): Boolean =
        type === RtTokens.IDENTIFIER || RtTokens.CONTEXTUAL_CLAUSE_KEYWORDS.contains(type)

    fun atIdentifier(): Boolean = isIdentifier(b.tokenType)

    fun isName(type: IElementType?): Boolean =
        isIdentifier(type) || type === RtTokens.SELF_VALUE || type === RtTokens.SELF_TYPE ||
            type === RtTokens.CRATE || type === RtTokens.SUPER

    fun atName(): Boolean = isName(b.tokenType)

    fun atPlainPath(): Boolean = atName() || at(RtTokens.COLON_COLON)

    fun atPath(): Boolean = atPlainPath() || at(RtTokens.LT)

    fun atLiteral(): Boolean = atAny(RtTokens.LITERALS)

    /** `pin`, before what it pins. */
    fun atPin(steps: Int = 0): Boolean {
        if (!nthWord(steps, "pin")) return false
        val second = nth(steps + 1)
        return second === RtTokens.MUT || second === RtTokens.CONST || second === RtTokens.IDENTIFIER ||
            second === RtTokens.SELF_VALUE
    }

    fun atClause(): Boolean = when (b.tokenType) {
        RtTokens.REQUIRES, RtTokens.ENSURES, RtTokens.GHOST -> true
        RtTokens.FOR -> RtTokens.STRING_LITERALS.contains(nth(1))
        else -> atAny(RtTokens.CONTEXTUAL_CLAUSE_KEYWORDS)
    }

    // Reading

    fun mark(): PsiBuilder.Marker = b.mark()

    fun advance() = b.advanceLexer()

    fun eat(type: IElementType): Boolean {
        if (b.tokenType !== type) return false
        b.advanceLexer()
        return true
    }

    /** Forgets the errors of a part that was rolled back. */
    fun forgetErrorsAfter(count: Int) {
        errors = count
    }

    fun error(message: String) {
        errors++
        b.error(message)
    }

    fun expect(type: IElementType, what: String = "'$type'".replace("Rt:", "")): Boolean {
        if (eat(type)) return true
        error(RattleSharedBundle.message("parser.expected.what", what))
        return false
    }

    /** Reads one token as an error. */
    fun errorAdvance(message: String) {
        errors++
        val start = b.mark()
        b.advanceLexer()
        start.error(message)
    }

    /** Reads a word that is a keyword only here, such as `pin`. */
    fun keyword(type: IElementType) {
        b.remapCurrentToken(type)
        b.advanceLexer()
    }

    /** Reads a name, whatever word spells it. */
    fun identifier(what: String = "a name"): Boolean {
        if (atIdentifier()) {
            if (!at(RtTokens.IDENTIFIER)) b.remapCurrentToken(RtTokens.IDENTIFIER)
            advance()
            return true
        }
        error(RattleSharedBundle.message("parser.expected.what", what))
        return false
    }

    /**
     * `a, b)` or `a, b,)`. [element] says whether it read anything. The closer is read too.
     */
    inline fun list(closer: IElementType, what: String, element: () -> Boolean) {
        while (!at(closer) && !eof()) {
            if (!element()) {
                if (atAny(LIST_STOPS)) break
                errorAdvance(RattleSharedBundle.message("parser.expected.what", what))
                continue
            }
            if (!eat(RtTokens.COMMA) && !at(closer)) {
                error(RattleSharedBundle.message("parser.expected.comma.or.closer", closer.toString().removePrefix("Rt:")))
                if (atAny(LIST_STOPS)) break
            }
        }
        expect(closer)
    }

    // Files and items

    fun file() {
        while (!eof()) {
            if (!item()) errorAdvance(RattleSharedBundle.message("parser.expected.an.item"))
        }
    }

    private fun atMacroRules(steps: Int = 0): Boolean = nthWord(steps, "macro_rules") && nth(steps + 1) === RtTokens.BANG

    private fun atModifierWord(): Boolean =
        (atWord("safe") && (nth(1) === RtTokens.FN || nth(1) === RtTokens.STATIC)) ||
            (atWord("asm") && nth(1) === RtTokens.FN)

    /** Where an item starts among a block's statements, [steps] tokens from here. */
    fun atItem(steps: Int = 0): Boolean = when (nth(steps)) {
        RtTokens.PUB, RtTokens.FINAL, RtTokens.FN, RtTokens.STRUCT, RtTokens.ENUM, RtTokens.TRAIT, RtTokens.IMPL,
        RtTokens.TYPE, RtTokens.STATIC, RtTokens.MOD, RtTokens.GHOST, RtTokens.USE, RtTokens.EXTERN,
        -> true
        RtTokens.ASYNC -> nth(steps + 1) === RtTokens.FN || nth(steps + 1) === RtTokens.UNSAFE
        RtTokens.CONST -> nth(steps + 1) !== RtTokens.LBRACE
        RtTokens.UNSAFE -> nth(steps + 1) !== RtTokens.LBRACE
        RtTokens.IDENTIFIER -> atMacroRules(steps) || (nthWord(steps, "asm") && nth(steps + 1) === RtTokens.FN) ||
            (nthWord(steps, "safe") && (nth(steps + 1) === RtTokens.FN || nth(steps + 1) === RtTokens.STATIC))
        else -> false
    }

    /** How many tokens the attributes that start here take. */
    fun attributesLength(): Int {
        var steps = 0
        while (nth(steps) === RtTokens.POUND) {
            var end = steps + 1
            if (nth(end) === RtTokens.BANG) end++
            if (nth(end) !== RtTokens.LBRACKET) break
            var depth = 0
            while (true) {
                when (nth(end)) {
                    null -> return end
                    RtTokens.LBRACKET -> depth++
                    RtTokens.RBRACKET -> depth--
                }
                end++
                if (depth == 0) break
            }
            steps = end
        }
        return steps
    }

    /** Reads an item, if one starts here. */
    fun item(): Boolean {
        if (at(RtTokens.POUND) && nth(1) === RtTokens.BANG) {
            attribute()
            return true
        }
        val start = mark()
        val before = b.currentOffset
        attributes()
        if (atName() && !atModifierWord() && !atMacroRules() && (nth(1) === RtTokens.BANG || nth(1) === RtTokens.COLON_COLON) ||
            at(RtTokens.COLON_COLON)
        ) {
            path(inType = false)
            expect(RtTokens.BANG)
            itemGroup()
            start.done(RtElementTypes.MACRO_CALL)
            return true
        }
        visibility()
        eat(RtTokens.FINAL)
        if (at(RtTokens.CONST)) {
            val second = nth(1)
            if (second === RtTokens.ASYNC || second === RtTokens.UNSAFE || second === RtTokens.EXTERN || second === RtTokens.FN) {
                advance()
            }
        }
        eat(RtTokens.ASYNC)
        eat(RtTokens.UNSAFE)
        if (atModifierWord()) keyword(if (atWord("asm")) RtTokens.ASM else RtTokens.SAFE)
        val type = declaration()
        if (type != null) {
            start.done(type)
            return true
        }
        if (b.currentOffset == before) {
            start.drop()
            return false
        }
        error(RattleSharedBundle.message("parser.expected.an.item"))
        start.drop()
        return true
    }

    private fun declaration(): IElementType? {
        when (b.tokenType) {
            RtTokens.FN -> {
                function()
                return RtElementTypes.FUNCTION
            }
            RtTokens.STRUCT -> {
                advance()
                identifier()
                generics()
                if (at(RtTokens.LPAREN)) {
                    fields()
                    predicates()
                    expect(RtTokens.SEMICOLON)
                } else {
                    predicates()
                    if (at(RtTokens.LBRACE)) fields() else expect(RtTokens.SEMICOLON, "'{', '(' or ';'")
                }
                return RtElementTypes.STRUCT_ITEM
            }
            RtTokens.ENUM -> {
                advance()
                identifier()
                generics()
                predicates()
                if (at(RtTokens.LBRACE)) {
                    val body = mark()
                    advance()
                    list(RtTokens.RBRACE, "a variant") { variant() }
                    body.done(RtElementTypes.ENUM_BODY)
                } else {
                    error(RattleSharedBundle.message("parser.expected.brace"))
                }
                return RtElementTypes.ENUM_ITEM
            }
            RtTokens.TRAIT -> {
                advance()
                identifier()
                generics()
                if (eat(RtTokens.COLON)) bounds()
                predicates()
                members()
                return RtElementTypes.TRAIT_ITEM
            }
            RtTokens.IMPL -> {
                impl()
                return RtElementTypes.IMPL_ITEM
            }
            RtTokens.TYPE -> {
                advance()
                identifier()
                generics()
                if (eat(RtTokens.COLON)) bounds()
                predicates()
                if (eat(RtTokens.EQ)) type()
                predicates()
                expect(RtTokens.SEMICOLON)
                return RtElementTypes.TYPE_ALIAS
            }
            RtTokens.CONST -> {
                advance()
                valueName()
                if (expect(RtTokens.COLON)) type()
                if (eat(RtTokens.EQ)) expression()
                expect(RtTokens.SEMICOLON)
                return RtElementTypes.CONSTANT
            }
            RtTokens.STATIC -> {
                advance()
                eat(RtTokens.MUT)
                valueName()
                if (expect(RtTokens.COLON)) type()
                if (eat(RtTokens.EQ)) expression()
                expect(RtTokens.SEMICOLON)
                return RtElementTypes.STATIC_ITEM
            }
            RtTokens.MOD -> {
                advance()
                identifier()
                if (eat(RtTokens.SEMICOLON)) return RtElementTypes.MOD_DECL
                members()
                return RtElementTypes.MOD_ITEM
            }
            RtTokens.GHOST -> {
                advance()
                if (at(RtTokens.LBRACE)) {
                    anttBlock()
                    expect(RtTokens.SEMICOLON)
                    return RtElementTypes.GHOST_USE
                }
                identifier()
                if (eat(RtTokens.COLON)) anttBlock()
                if (eat(RtTokens.EQ)) anttBlock()
                expect(RtTokens.SEMICOLON)
                return RtElementTypes.GHOST_ITEM
            }
            RtTokens.USE -> {
                advance()
                if (!useTree()) error(RattleSharedBundle.message("parser.expected.a.path"))
                expect(RtTokens.SEMICOLON)
                return RtElementTypes.USE_ITEM
            }
            RtTokens.EXTERN -> {
                if (nth(1) === RtTokens.CRATE) {
                    advance()
                    advance()
                    if (atName()) advance() else error(RattleSharedBundle.message("parser.expected.a.crates.name"))
                    if (at(RtTokens.AS)) {
                        val alias = mark()
                        advance()
                        valueName()
                        alias.done(RtElementTypes.ALIAS)
                    }
                    expect(RtTokens.SEMICOLON)
                    return RtElementTypes.EXTERN_CRATE
                }
                val abi = mark()
                advance()
                if (atAny(RtTokens.STRING_LITERALS)) advance()
                abi.done(RtElementTypes.EXTERN_ABI)
                if (at(RtTokens.FN)) {
                    function()
                    return RtElementTypes.FUNCTION
                }
                members()
                return RtElementTypes.EXTERN_BLOCK
            }
            else -> {
                if (!atMacroRules()) return null
                keyword(RtTokens.MACRO_RULES)
                advance()
                identifier(RattleSharedBundle.message("parser.the.macros.name"))
                itemGroup()
                return RtElementTypes.MACRO_RULES
            }
        }
    }

    private fun valueName() {
        if (!eat(RtTokens.UNDERSCORE)) identifier()
    }

    /** A macro's arguments as an item: braces, or other brackets and a `;`. */
    private fun itemGroup() {
        if (at(RtTokens.LBRACE)) {
            tokenTree()
        } else if (tokenTree()) {
            expect(RtTokens.SEMICOLON)
        } else {
            error(RattleSharedBundle.message("parser.expected.the.macros.arguments"))
        }
    }

    /** All from any bracket to the one that closes it. */
    fun tokenTree(): Boolean {
        val closer = when (b.tokenType) {
            RtTokens.LPAREN -> RtTokens.RPAREN
            RtTokens.LBRACKET -> RtTokens.RBRACKET
            RtTokens.LBRACE -> RtTokens.RBRACE
            else -> return false
        }
        val start = mark()
        advance()
        while (!eof() && !at(closer)) {
            when (b.tokenType) {
                RtTokens.LPAREN, RtTokens.LBRACKET, RtTokens.LBRACE -> tokenTree()
                RtTokens.RPAREN, RtTokens.RBRACKET, RtTokens.RBRACE -> errorAdvance(RattleSharedBundle.message("parser.unmatched.bracket"))
                else -> advance()
            }
        }
        expect(closer)
        start.done(RtElementTypes.TOKEN_TREE)
        return true
    }

    /** The `{ .. }` of a trait, an impl, a module or an `extern` block. */
    private fun members() {
        if (!at(RtTokens.LBRACE)) {
            error(RattleSharedBundle.message("parser.expected.brace"))
            return
        }
        val start = mark()
        advance()
        while (!eof() && !at(RtTokens.RBRACE)) {
            if (templateMember()) continue
            if (!item()) errorAdvance(RattleSharedBundle.message("parser.expected.an.item"))
        }
        expect(RtTokens.RBRACE)
        start.done(RtElementTypes.MEMBERS)
    }

    private fun impl() {
        advance()
        generics()
        if (at(RtTokens.BANG) || at(RtTokens.QUESTION)) advance()
        if (atPlainPath()) {
            val first = mark()
            path(inType = true)
            when {
                at(RtTokens.BANG) -> {
                    advance()
                    if (!tokenTree()) error(RattleSharedBundle.message("parser.expected.the.macros.arguments"))
                    first.done(RtElementTypes.MACRO_TYPE)
                }
                at(RtTokens.FOR) -> {
                    first.done(RtElementTypes.TRAIT_REF)
                    advance()
                    type()
                }
                else -> first.done(RtElementTypes.PATH_TYPE)
            }
        } else {
            type()
        }
        if (at(RtTokens.AS)) {
            val name = mark()
            advance()
            identifier(RattleSharedBundle.message("parser.the.impls.name"))
            name.done(RtElementTypes.IMPL_NAME)
        }
        predicates()
        members()
    }

    private fun function() {
        advance()
        identifier(RattleSharedBundle.message("parser.the.functions.name"))
        generics()
        if (at(RtTokens.LPAREN)) {
            val parameters = mark()
            advance()
            list(RtTokens.RPAREN, "a parameter") { parameter() }
            parameters.done(RtElementTypes.VALUE_PARAMETER_LIST)
        } else {
            error(RattleSharedBundle.message("parser.expected.paren"))
        }
        returnType()
        predicates()
        clauses()
        if (!eat(RtTokens.SEMICOLON)) {
            if (at(RtTokens.LBRACE)) block() else error(RattleSharedBundle.message("parser.expected.brace.or.semicolon"))
        }
    }

    fun returnType() {
        if (!at(RtTokens.ARROW)) return
        val start = mark()
        advance()
        type()
        start.done(RtElementTypes.RET_TYPE)
    }

    private fun parameter(): Boolean {
        val start = mark()
        val before = b.currentOffset
        attributes()
        val isReceiver = when (b.tokenType) {
            RtTokens.AND -> {
                val second = nth(1)
                second === RtTokens.LIFETIME || second === RtTokens.SELF_VALUE || atPin(1) ||
                    (second === RtTokens.MUT && nth(2) === RtTokens.SELF_VALUE)
            }
            RtTokens.SELF_VALUE -> nth(1) !== RtTokens.COLON_COLON
            RtTokens.MUT -> nth(1) === RtTokens.SELF_VALUE
            else -> false
        }
        if (isReceiver) {
            if (eat(RtTokens.AND)) {
                eat(RtTokens.LIFETIME)
                access()
            } else {
                eat(RtTokens.MUT)
            }
            expect(RtTokens.SELF_VALUE)
            if (eat(RtTokens.COLON)) type()
            start.done(RtElementTypes.SELF_PARAMETER)
            return true
        }
        if (!alternative()) {
            if (b.currentOffset == before) {
                start.drop()
                return false
            }
            error(RattleSharedBundle.message("parser.expected.a.parameter"))
        }
        if (eat(RtTokens.COLON)) type()
        start.done(RtElementTypes.VALUE_PARAMETER)
        return true
    }

    /** `pin mut`, `pin const`, `mut` or nothing. */
    fun access() {
        if (atPin()) {
            keyword(RtTokens.PIN)
            if (!eat(RtTokens.CONST)) eat(RtTokens.MUT)
        } else {
            eat(RtTokens.MUT)
        }
    }

    /** After a `&`, `pin` needs `const` or `mut`. */
    fun borrowAccess() {
        if (atWord("pin") && (nth(1) === RtTokens.CONST || nth(1) === RtTokens.MUT)) {
            keyword(RtTokens.PIN)
            advance()
        } else {
            eat(RtTokens.MUT)
        }
    }

    // Contracts

    fun clauses() {
        while (atClause()) clause()
    }

    private fun clause() {
        val start = mark()
        when (b.tokenType) {
            RtTokens.GHOST -> {
                advance()
                identifier(RattleSharedBundle.message("parser.the.ghost.parameters.name"))
                expect(RtTokens.COLON)
            }
            RtTokens.FOR -> {
                advance()
                advance()
            }
            else -> {
                advance()
                eat(RtTokens.STAR)
                if (atIdentifier()) identifier()
            }
        }
        anttBlock()
        start.done(RtElementTypes.CLAUSE)
    }

    /** The braces of AnTT text. The lexer has read the text between them as one token. */
    fun anttBlock(): Boolean {
        if (at(RtTokens.LBRACE)) {
            val isClosed = nth(1) === RtTokens.ANTT_CODE || b.rawLookup(1) === RtTokens.RBRACE
            if (isClosed) {
                val start = mark()
                advance()
                eat(RtTokens.ANTT_CODE)
                expect(RtTokens.RBRACE)
                start.done(RtElementTypes.ANTT_BLOCK)
                return true
            }
            error(RattleSharedBundle.message("parser.the.antt.text.is.never.closed"))
            return false
        }
        error(RattleSharedBundle.message("parser.expected.brace.and.antt.text"))
        return false
    }

    // Attributes and visibility

    /** Any attributes, and any hints such as `#[allow(unused)]`, which may stand in more places. */
    fun attributes() {
        while (at(RtTokens.POUND)) attribute()
    }

    private fun attribute() {
        val start = mark()
        advance()
        val isInner = eat(RtTokens.BANG)
        if (expect(RtTokens.LBRACKET)) {
            meta()
            expect(RtTokens.RBRACKET)
        }
        start.done(if (isInner) RtElementTypes.INNER_ATTR else RtElementTypes.OUTER_ATTR)
    }

    private fun meta() {
        val start = mark()
        if (at(RtTokens.UNSAFE)) {
            advance()
        } else if (atPlainPath()) {
            path(inType = false)
        } else {
            error(RattleSharedBundle.message("parser.expected.the.attributes.name"))
        }
        if (eat(RtTokens.EQ)) expression()
        if (at(RtTokens.LPAREN)) {
            // Most arguments are expressions, as in `derive(Clone)` and `cfg(feature = "std")`. A hint may hold
            // any tokens.
            val arguments = mark()
            val errorsBefore = errors
            advance()
            list(RtTokens.RPAREN, "an argument") { expression() }
            if (errors == errorsBefore) {
                arguments.done(RtElementTypes.META_ARGS)
            } else {
                arguments.rollbackTo()
                forgetErrorsAfter(errorsBefore)
                val tree = mark()
                tokenTree()
                tree.done(RtElementTypes.META_ARGS)
            }
        }
        start.done(RtElementTypes.META)
    }

    /** `pub`, `pub(crate)` or `pub(in path)`. The `(` after `pub` may also start a field's tuple type. */
    fun visibility() {
        if (!at(RtTokens.PUB)) return
        val start = mark()
        advance()
        if (at(RtTokens.LPAREN)) {
            val second = nth(1)
            val isShort = (second === RtTokens.CRATE || second === RtTokens.SELF_VALUE || second === RtTokens.SUPER) &&
                nth(2) === RtTokens.RPAREN
            if (second === RtTokens.IN || isShort) {
                advance()
                eat(RtTokens.IN)
                path(inType = false)
                expect(RtTokens.RPAREN)
            }
        }
        start.done(RtElementTypes.VISIBILITY)
    }

    // Fields and variants

    private fun fields() {
        val start = mark()
        if (eat(RtTokens.LBRACE)) {
            list(RtTokens.RBRACE, "a field") { namedField() }
            start.done(RtElementTypes.NAMED_FIELDS)
        } else {
            advance()
            list(RtTokens.RPAREN, "a field's type") { tupleField() }
            start.done(RtElementTypes.TUPLE_FIELDS)
        }
    }

    private fun namedField(): Boolean {
        val start = mark()
        val before = b.currentOffset
        attributes()
        visibility()
        if (eat(RtTokens.GHOST)) {
            identifier(RattleSharedBundle.message("parser.the.invariants.name"))
            expect(RtTokens.COLON)
            anttBlock()
            start.done(RtElementTypes.GHOST_FIELD)
            return true
        }
        if (atPin()) keyword(RtTokens.PIN)
        if (!atIdentifier()) {
            if (b.currentOffset == before) {
                start.drop()
                return false
            }
            error(RattleSharedBundle.message("parser.expected.a.fields.name"))
            start.drop()
            return true
        }
        val isVariable = atTemplateVariable()
        identifier()
        // A template's variable alone is any field, or several of them.
        if (!(isVariable && !at(RtTokens.COLON)) && expect(RtTokens.COLON)) type()
        start.done(RtElementTypes.NAMED_FIELD)
        return true
    }

    private fun tupleField(): Boolean {
        val start = mark()
        val before = b.currentOffset
        attributes()
        visibility()
        if (atPin()) keyword(RtTokens.PIN)
        if (!type()) {
            if (b.currentOffset == before) {
                start.drop()
                return false
            }
            start.drop()
            return true
        }
        start.done(RtElementTypes.TUPLE_FIELD)
        return true
    }

    private fun variant(): Boolean {
        if (!at(RtTokens.POUND) && !atIdentifier()) return false
        val start = mark()
        attributes()
        identifier("a variant's name")
        if (at(RtTokens.LBRACE) || at(RtTokens.LPAREN)) fields()
        if (eat(RtTokens.EQ)) expression()
        start.done(RtElementTypes.ENUM_VARIANT)
        return true
    }

    // Imports

    private fun useTree(): Boolean {
        val start = mark()
        when {
            eat(RtTokens.STAR) -> {}
            at(RtTokens.LBRACE) -> useGroup()
            at(RtTokens.COLON_COLON) -> {
                advance()
                if (!useTree()) error(RattleSharedBundle.message("parser.expected.a.path"))
            }
            atName() -> {
                advance()
                if (eat(RtTokens.COLON_COLON)) {
                    if (!useTree()) error(RattleSharedBundle.message("parser.expected.a.name.star.or.brace"))
                } else if (at(RtTokens.AS)) {
                    val alias = mark()
                    advance()
                    valueName()
                    alias.done(RtElementTypes.ALIAS)
                }
            }
            else -> {
                start.drop()
                return false
            }
        }
        start.done(RtElementTypes.USE_TREE)
        return true
    }

    private fun useGroup() {
        val start = mark()
        advance()
        list(RtTokens.RBRACE, "a path") { useTree() }
        start.done(RtElementTypes.USE_GROUP)
    }

    companion object {
        private val readingTemplate = ThreadLocal<Boolean>()

        /** Whether what is parsed now, on this thread, is a template of Structural Search: see [isTemplate]. */
        val isReadingTemplate: Boolean get() = readingTemplate.get() == true

        /** Runs [read], which has to parse its text before it ends, with that text taken for a template. */
        fun <T> asTemplate(read: () -> T): T {
            readingTemplate.set(true)
            try {
                return read()
            } finally {
                readingTemplate.remove()
            }
        }

        /** A template's variable `$x$` is read as the name `_____x`, so that the template parses as code. */
        const val TEMPLATE_VARIABLE_PREFIX: String = "_____"

        /** A list that has gone wrong ends at one of these, so that one mistake doesn't take the rest of the file. */
        @JvmField
        val LIST_STOPS: TokenSet = TokenSet.create(
            RtTokens.RPAREN, RtTokens.RBRACKET, RtTokens.LBRACE, RtTokens.RBRACE, RtTokens.SEMICOLON, RtTokens.FN, RtTokens.STRUCT,
            RtTokens.ENUM, RtTokens.TRAIT, RtTokens.IMPL, RtTokens.MOD, RtTokens.USE, RtTokens.LET,
        )
    }
}
