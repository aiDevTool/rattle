package ai.dev.tools.rattle.parser

import ai.dev.tools.rattle.lang.RattleSharedBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes

// The grammar of types, bounds, generic arguments and paths, after `Grammar/Types.antt`.

/** Reads a type. If none starts here it reads nothing, and reports that unless [report] is false. */
fun RtParsing.type(report: Boolean = true): Boolean {
    val start = mark()
    val kind = when {
        atPath() -> {
            path(inType = true)
            if (eat(RtTokens.BANG)) {
                if (!tokenTree()) error(RattleSharedBundle.message("parser.expected.the.macros.arguments"))
                RtElementTypes.MACRO_TYPE
            } else {
                RtElementTypes.PATH_TYPE
            }
        }
        eat(RtTokens.AND) -> {
            eat(RtTokens.LIFETIME)
            borrowAccess()
            type()
            RtElementTypes.REF_TYPE
        }
        eat(RtTokens.STAR) -> {
            if (!eat(RtTokens.CONST) && !eat(RtTokens.MUT)) error(RattleSharedBundle.message("parser.expected.const.or.mut"))
            type()
            RtElementTypes.POINTER_TYPE
        }
        eat(RtTokens.LPAREN) -> {
            if (eat(RtTokens.RPAREN)) {
                RtElementTypes.TUPLE_TYPE
            } else {
                type()
                if (eat(RtTokens.RPAREN)) {
                    RtElementTypes.PAREN_TYPE
                } else {
                    if (!at(RtTokens.RPAREN)) expect(RtTokens.COMMA, "',' or ')'")
                    list(RtTokens.RPAREN, "a type") { type(report = false) }
                    RtElementTypes.TUPLE_TYPE
                }
            }
        }
        eat(RtTokens.LBRACKET) -> {
            type()
            if (eat(RtTokens.SEMICOLON)) {
                expression()
                expect(RtTokens.RBRACKET)
                RtElementTypes.ARRAY_TYPE
            } else {
                expect(RtTokens.RBRACKET)
                RtElementTypes.SLICE_TYPE
            }
        }
        eat(RtTokens.DYN) -> {
            bounds()
            RtElementTypes.DYN_TYPE
        }
        at(RtTokens.FN) || at(RtTokens.FOR) || at(RtTokens.UNSAFE) || at(RtTokens.EXTERN) -> {
            binder()
            eat(RtTokens.UNSAFE)
            if (at(RtTokens.EXTERN)) {
                val abi = mark()
                advance()
                if (atAny(RtTokens.STRING_LITERALS)) advance()
                abi.done(RtElementTypes.EXTERN_ABI)
            }
            expect(RtTokens.FN)
            if (at(RtTokens.LT)) typeArguments()
            if (at(RtTokens.LPAREN)) {
                val inputs = mark()
                advance()
                list(RtTokens.RPAREN, "a type") { fnInput() }
                inputs.done(RtElementTypes.VALUE_PARAMETER_LIST)
            } else {
                error(RattleSharedBundle.message("parser.expected.paren"))
            }
            returnType()
            RtElementTypes.FN_POINTER_TYPE
        }
        eat(RtTokens.BANG) -> RtElementTypes.NEVER_TYPE
        eat(RtTokens.UNDERSCORE) -> RtElementTypes.INFERRED_TYPE
        eat(RtTokens.IMPL) -> {
            bounds()
            RtElementTypes.IMPL_TRAIT_TYPE
        }
        else -> {
            start.drop()
            if (report) error(RattleSharedBundle.message("parser.expected.a.type"))
            return false
        }
    }
    start.done(kind)
    return true
}

/** An input of a function pointer's type. Its name means nothing. */
private fun RtParsing.fnInput(): Boolean {
    val start = mark()
    if ((atIdentifier() || at(RtTokens.UNDERSCORE)) && nth(1) === RtTokens.COLON) {
        advance()
        advance()
    }
    if (!type(report = false)) {
        start.drop()
        return false
    }
    start.done(RtElementTypes.VALUE_PARAMETER)
    return true
}

/**
 * A path. Each `::` nests the path so far in a new one, so `a::b::c` is `((a)::b)::c`.
 * Outside a type, generic arguments follow a `::`.
 */
fun RtParsing.path(inType: Boolean) {
    var whole = mark()
    if (at(RtTokens.LT)) {
        val qualifier = mark()
        advance()
        type()
        if (eat(RtTokens.AS)) traitRef()
        expect(RtTokens.GT)
        qualifier.done(RtElementTypes.TYPE_QUALIFIER)
        expect(RtTokens.COLON_COLON)
        segment(inType)
    } else {
        eat(RtTokens.COLON_COLON)
        segment(inType)
    }
    whole.done(RtElementTypes.PATH)
    while (at(RtTokens.COLON_COLON)) {
        val longer = whole.precede()
        advance()
        segment(inType)
        longer.done(RtElementTypes.PATH)
        whole = longer
    }
}

fun RtParsing.traitRef() {
    val start = mark()
    if (atPlainPath()) path(inType = true) else error(RattleSharedBundle.message("parser.expected.a.trait"))
    start.done(RtElementTypes.TRAIT_REF)
}

private fun RtParsing.segment(inType: Boolean) {
    if (!atName()) {
        error(RattleSharedBundle.message("parser.expected.a.name"))
        return
    }
    if (RtTokens.CONTEXTUAL_CLAUSE_KEYWORDS.contains(b.tokenType)) b.remapCurrentToken(RtTokens.IDENTIFIER)
    advance()
    if (inType && at(RtTokens.LPAREN)) {
        fnSugar()
    } else if (at(RtTokens.COLON_COLON) && nth(1) === RtTokens.LT) {
        advance()
        typeArguments()
    } else if (inType && at(RtTokens.LT)) {
        typeArguments()
        if (at(RtTokens.LPAREN)) fnSugar()
    }
}

/** The `(A, B) -> C` of `Fn(A, B) -> C`. */
private fun RtParsing.fnSugar() {
    val start = mark()
    advance()
    list(RtTokens.RPAREN, "a type") { type(report = false) }
    returnType()
    start.done(RtElementTypes.FN_SUGAR_ARGUMENTS)
}

fun RtParsing.typeArguments() {
    val start = mark()
    advance()
    while (!at(RtTokens.GT) && !eof()) {
        if (!argument()) {
            error(RattleSharedBundle.message("parser.expected.a.generic.argument"))
            break
        }
        if (!eat(RtTokens.COMMA)) break
    }
    expect(RtTokens.GT)
    start.done(RtElementTypes.TYPE_ARGUMENT_LIST)
}

private fun RtParsing.argument(): Boolean {
    when {
        at(RtTokens.LIFETIME) -> advance()
        atLiteral() -> literal()
        at(RtTokens.MINUS) && RtTokens.NUMBERS.contains(nth(1)) -> {
            val start = mark()
            advance()
            literal()
            start.done(RtElementTypes.UNARY_EXPR)
        }
        atIdentifier() && nth(1) === RtTokens.EQ -> {
            val start = mark()
            identifier()
            advance()
            type()
            start.done(RtElementTypes.ASSOC_TYPE_BINDING)
        }
        at(RtTokens.LBRACE) -> blockExpression()
        else -> {
            val start = mark()
            if (!type(report = false)) {
                start.drop()
                return false
            }
            if (eat(RtTokens.EQ)) {
                type()
                start.done(RtElementTypes.ASSOC_TYPE_BINDING)
            } else if (eat(RtTokens.COLON)) {
                bounds()
                start.done(RtElementTypes.ASSOC_TYPE_BINDING)
            } else {
                start.drop()
            }
        }
    }
    return true
}

fun RtParsing.literal() {
    val start = mark()
    advance()
    start.done(RtElementTypes.LITERAL_EXPR)
}

// Generic parameters and predicates

private fun RtParsing.atLevel(): Boolean = atWord("level") && isIdentifier(nth(1))

private fun RtParsing.atLogic(): Boolean = atWord("logic") && isIdentifier(nth(1))

fun RtParsing.generics() {
    if (!at(RtTokens.LT)) return
    val start = mark()
    advance()
    while (!at(RtTokens.GT) && !eof()) {
        if (!generic()) {
            error(RattleSharedBundle.message("parser.expected.a.generic.parameter"))
            break
        }
        if (!eat(RtTokens.COMMA)) break
    }
    expect(RtTokens.GT)
    start.done(RtElementTypes.TYPE_PARAMETER_LIST)
}

private fun RtParsing.generic(): Boolean {
    val start = mark()
    attributes()
    when {
        eat(RtTokens.LIFETIME) -> {
            if (eat(RtTokens.COLON)) bounds()
            start.done(RtElementTypes.LIFETIME_PARAMETER)
        }
        eat(RtTokens.CONST) -> {
            identifier()
            if (expect(RtTokens.COLON)) type()
            if (eat(RtTokens.EQ) && !argument()) error(RattleSharedBundle.message("parser.expected.the.default.value"))
            start.done(RtElementTypes.CONST_PARAMETER)
        }
        atLevel() -> {
            keyword(RtTokens.LEVEL)
            identifier()
            start.done(RtElementTypes.LEVEL_PARAMETER)
        }
        atIdentifier() -> {
            identifier()
            if (eat(RtTokens.COLON)) bounds()
            if (eat(RtTokens.EQ)) type()
            start.done(RtElementTypes.TYPE_PARAMETER)
        }
        else -> {
            start.drop()
            return false
        }
    }
    return true
}

private fun RtParsing.atWhereEnd(): Boolean =
    at(RtTokens.LBRACE) || eof() || at(RtTokens.SEMICOLON) || at(RtTokens.EQ) || atClause()

/** The predicates after `where`. A `logic` level needs no `where` before it. */
fun RtParsing.predicates() {
    if (!at(RtTokens.WHERE) && !atLogic()) return
    val start = mark()
    eat(RtTokens.WHERE)
    while (!atWhereEnd()) {
        if (!predicate()) {
            error(RattleSharedBundle.message("parser.expected.a.predicate"))
            break
        }
        if (atWhereEnd() || atLogic()) continue
        if (!eat(RtTokens.COMMA)) {
            error(RattleSharedBundle.message("parser.expected.comma"))
            break
        }
    }
    start.done(RtElementTypes.WHERE_CLAUSE)
}

private fun RtParsing.predicate(): Boolean {
    val start = mark()
    when {
        atLogic() -> {
            keyword(RtTokens.LOGIC)
            identifier()
        }
        atIdentifier() && nth(1) === RtTokens.GT && nth(2) === RtTokens.EQ -> {
            advance()
            advance()
            advance()
            expression(structs = false)
        }
        else -> {
            binder()
            if (!eat(RtTokens.LIFETIME) && !type(report = false)) {
                start.drop()
                return false
            }
            if (expect(RtTokens.COLON)) bounds()
        }
    }
    start.done(RtElementTypes.WHERE_PREDICATE)
    return true
}

/** `for<'a, 'b>` */
private fun RtParsing.binder() {
    if (!at(RtTokens.FOR) || nth(1) !== RtTokens.LT) return
    val start = mark()
    advance()
    advance()
    while (at(RtTokens.LIFETIME)) {
        val lifetime = mark()
        advance()
        lifetime.done(RtElementTypes.LIFETIME_PARAMETER)
        if (!eat(RtTokens.COMMA)) break
    }
    expect(RtTokens.GT)
    start.done(RtElementTypes.FOR_LIFETIMES)
}

private fun RtParsing.atBound(): Boolean = when (b.tokenType) {
    RtTokens.LIFETIME, RtTokens.LPAREN, RtTokens.QUESTION -> true
    RtTokens.FOR -> !atClause()
    RtTokens.USE -> nth(1) === RtTokens.LT
    else -> atPlainPath() && !atClause() && !atLogic()
}

fun RtParsing.bounds() {
    val start = mark()
    while (atBound()) {
        bound()
        if (!eat(RtTokens.PLUS)) break
    }
    start.done(RtElementTypes.BOUNDS)
}

private fun RtParsing.bound() {
    val start = mark()
    when {
        eat(RtTokens.LIFETIME) -> {}
        at(RtTokens.USE) -> {
            val captures = mark()
            advance()
            advance()
            while (at(RtTokens.LIFETIME) || atName()) {
                advance()
                if (!eat(RtTokens.COMMA)) break
            }
            expect(RtTokens.GT)
            captures.done(RtElementTypes.USE_BOUND)
        }
        eat(RtTokens.LPAREN) -> {
            traitBound()
            expect(RtTokens.RPAREN)
        }
        else -> traitBound()
    }
    start.done(RtElementTypes.BOUND)
}

private fun RtParsing.traitBound() {
    eat(RtTokens.QUESTION)
    binder()
    traitRef()
}
