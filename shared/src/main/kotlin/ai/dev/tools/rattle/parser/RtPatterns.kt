package ai.dev.tools.rattle.parser

import ai.dev.tools.rattle.lang.RattleSharedBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import com.intellij.lang.PsiBuilder

// The grammar of patterns, after `Grammar/Patterns.antt`.

/** A pattern with its alternatives: `A | B`. */
fun RtParsing.pattern(report: Boolean = true): Boolean {
    val start = mark()
    val hasLeadingBar = eat(RtTokens.OR)
    if (!alternative()) {
        if (hasLeadingBar) {
            error(RattleSharedBundle.message("parser.expected.a.pattern"))
            start.drop()
            return true
        }
        start.drop()
        if (report) error(RattleSharedBundle.message("parser.expected.a.pattern"))
        return false
    }
    if (!at(RtTokens.OR) && !hasLeadingBar) {
        start.drop()
        return true
    }
    while (eat(RtTokens.OR)) {
        if (!alternative()) error(RattleSharedBundle.message("parser.expected.a.pattern"))
    }
    start.done(RtElementTypes.OR_PAT)
    return true
}

private fun RtParsing.atRange(): Boolean = at(RtTokens.DOT_DOT) || at(RtTokens.DOT_DOT_EQ)

/** Any other `..` starts a range. */
private fun RtParsing.atRest(): Boolean {
    if (!at(RtTokens.DOT_DOT)) return false
    val second = nth(1)
    return second == null || second === RtTokens.COMMA || second === RtTokens.RPAREN || second === RtTokens.RBRACKET
}

private fun RtParsing.atConstant(): Boolean = atPath() || atLiteral() || at(RtTokens.MINUS)

/** One alternative of a pattern. It reads nothing, and says so, if none starts here. */
fun RtParsing.alternative(): Boolean {
    val start = mark()
    when {
        at(RtTokens.REF) || at(RtTokens.MUT) || atPin() -> {
            eat(RtTokens.REF)
            access()
            if (atName()) advance() else error(RattleSharedBundle.message("parser.expected.a.name"))
            if (eat(RtTokens.AT) && !alternative()) error(RattleSharedBundle.message("parser.expected.a.pattern"))
            start.done(RtElementTypes.BINDING_PAT)
        }
        atPath() -> pathPattern(start)
        eat(RtTokens.UNDERSCORE) -> start.done(RtElementTypes.WILDCARD_PAT)
        atRest() -> {
            advance()
            start.done(RtElementTypes.REST_PAT)
        }
        atRange() -> rangeEnd(start)
        eat(RtTokens.LPAREN) -> {
            if (at(RtTokens.RPAREN) || atRest()) {
                list(RtTokens.RPAREN, "a pattern") { pattern(report = false) }
                start.done(RtElementTypes.TUPLE_PAT)
            } else {
                pattern()
                if (eat(RtTokens.RPAREN)) {
                    start.done(RtElementTypes.PAREN_PAT)
                } else {
                    if (!at(RtTokens.RPAREN)) expect(RtTokens.COMMA, "',' or ')'")
                    list(RtTokens.RPAREN, "a pattern") { pattern(report = false) }
                    start.done(RtElementTypes.TUPLE_PAT)
                }
            }
        }
        eat(RtTokens.LBRACKET) -> {
            list(RtTokens.RBRACKET, "a pattern") { pattern(report = false) }
            start.done(RtElementTypes.SLICE_PAT)
        }
        eat(RtTokens.AND) -> {
            eat(RtTokens.MUT)
            if (!alternative()) error(RattleSharedBundle.message("parser.expected.a.pattern"))
            start.done(RtElementTypes.REF_PAT)
        }
        atLiteral() || (at(RtTokens.MINUS) && RtTokens.NUMBERS.contains(nth(1))) -> {
            eat(RtTokens.MINUS)
            advance()
            start.done(RtElementTypes.LITERAL_PAT)
            if (atRange()) rangeEnd(start.precede())
        }
        else -> {
            start.drop()
            return false
        }
    }
    return true
}

/** The `..= end` of a range, after its start if it has one. */
private fun RtParsing.rangeEnd(whole: PsiBuilder.Marker) {
    advance()
    if (atConstant()) constantPattern()
    whole.done(RtElementTypes.RANGE_PAT)
}

private fun RtParsing.constantPattern() {
    val start = mark()
    if (atPath()) {
        path(inType = false)
        start.done(RtElementTypes.PATH_PAT)
    } else {
        eat(RtTokens.MINUS)
        if (atLiteral()) advance() else error(RattleSharedBundle.message("parser.expected.a.literal"))
        start.done(RtElementTypes.LITERAL_PAT)
    }
}

private fun RtParsing.pathPattern(start: PsiBuilder.Marker) {
    if (atIdentifier()) {
        val second = nth(1)
        if (second === RtTokens.AT) {
            identifier()
            advance()
            if (!alternative()) error(RattleSharedBundle.message("parser.expected.a.pattern"))
            start.done(RtElementTypes.BINDING_PAT)
            return
        }
        // A lone name binds a variable, unless it names a constant or a variant. Only resolving it can tell,
        // so it is read as a binding, as `x` is in `let x = 1`.
        val continues = second === RtTokens.COLON_COLON || second === RtTokens.LPAREN || second === RtTokens.LBRACE ||
            second === RtTokens.BANG || second === RtTokens.DOT_DOT || second === RtTokens.DOT_DOT_EQ
        if (!continues) {
            identifier()
            start.done(RtElementTypes.BINDING_PAT)
            return
        }
    }
    path(inType = false)
    when {
        eat(RtTokens.LPAREN) -> {
            list(RtTokens.RPAREN, "a pattern") { pattern(report = false) }
            start.done(RtElementTypes.TUPLE_STRUCT_PAT)
        }
        at(RtTokens.LBRACE) -> {
            advance()
            while (!at(RtTokens.RBRACE) && !at(RtTokens.DOT_DOT) && !eof()) {
                if (!fieldPattern()) {
                    error(RattleSharedBundle.message("parser.expected.a.field"))
                    break
                }
                if (!eat(RtTokens.COMMA)) break
            }
            eat(RtTokens.DOT_DOT)
            expect(RtTokens.RBRACE)
            start.done(RtElementTypes.STRUCT_PAT)
        }
        eat(RtTokens.BANG) -> {
            if (!tokenTree()) error(RattleSharedBundle.message("parser.expected.the.macros.arguments"))
            start.done(RtElementTypes.MACRO_PAT)
        }
        else -> {
            start.done(RtElementTypes.PATH_PAT)
            if (atRange()) rangeEnd(start.precede())
        }
    }
}

private fun RtParsing.fieldPattern(): Boolean {
    val start = mark()
    attributes()
    if (nth(1) === RtTokens.COLON && (atIdentifier() || at(RtTokens.INTEGER_LITERAL))) {
        advance()
        advance()
        pattern()
    } else if (at(RtTokens.REF) || at(RtTokens.MUT) || atPin() || atIdentifier()) {
        val binding = mark()
        eat(RtTokens.REF)
        access()
        identifier()
        binding.done(RtElementTypes.BINDING_PAT)
    } else {
        start.drop()
        return false
    }
    start.done(RtElementTypes.FIELD_PAT)
    return true
}
