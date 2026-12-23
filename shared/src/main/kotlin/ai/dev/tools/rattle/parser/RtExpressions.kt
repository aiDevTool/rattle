package ai.dev.tools.rattle.parser

import ai.dev.tools.rattle.lang.RattleSharedBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtElementTypes
import com.intellij.lang.PsiBuilder
import com.intellij.psi.tree.IElementType

// The grammar of expressions, statements and blocks, after `Grammar/Expressions.antt`.

// Levels of precedence, as in `compiler/syntax/src/operator.rt`. A higher one binds more tightly.
private const val ASSIGNMENT = 1
private const val RANGE = 2
private const val COMPARISON = 5
private const val CAST = 12

private fun precedence(operator: IElementType?): Int = when (operator) {
    RtTokens.EQ, RtTokens.PLUS_EQ, RtTokens.MINUS_EQ, RtTokens.STAR_EQ, RtTokens.SLASH_EQ, RtTokens.PERCENT_EQ,
    RtTokens.AND_EQ, RtTokens.OR_EQ, RtTokens.CARET_EQ, RtTokens.SHL_EQ, RtTokens.SHR_EQ,
    -> ASSIGNMENT
    RtTokens.DOT_DOT, RtTokens.DOT_DOT_EQ -> RANGE
    RtTokens.OR_OR -> 3
    RtTokens.AND_AND -> 4
    RtTokens.EQ_EQ, RtTokens.NE, RtTokens.LT, RtTokens.LE, RtTokens.GT, RtTokens.GE -> COMPARISON
    RtTokens.OR -> 6
    RtTokens.CARET -> 7
    RtTokens.AND -> 8
    RtTokens.SHL, RtTokens.SHR -> 9
    RtTokens.PLUS, RtTokens.MINUS -> 10
    RtTokens.STAR, RtTokens.SLASH, RtTokens.PERCENT -> 11
    RtTokens.AS -> CAST
    else -> 0
}

/**
 * The operator that starts here, and how many of the lexer's tokens spell it. The lexer gives `>>`, `>=`,
 * `<<` and `&&` as single characters, which are one operator where nothing lies between them.
 */
private fun RtParsing.operatorHere(): Pair<IElementType, Int>? {
    val first = b.tokenType ?: return null
    val second = b.rawLookup(1)
    return when (first) {
        RtTokens.LT -> when (second) {
            RtTokens.LT -> RtTokens.SHL to 2
            RtTokens.LE -> RtTokens.SHL_EQ to 2
            else -> first to 1
        }
        RtTokens.GT -> when (second) {
            RtTokens.GT -> if (b.rawLookup(2) === RtTokens.EQ) RtTokens.SHR_EQ to 3 else RtTokens.SHR to 2
            RtTokens.EQ -> RtTokens.GE to 2
            else -> first to 1
        }
        RtTokens.AND -> if (second === RtTokens.AND) RtTokens.AND_AND to 2 else first to 1
        else -> if (precedence(first) == 0) null else first to 1
    }
}

private fun RtParsing.readOperator(operator: Pair<IElementType, Int>) {
    if (operator.second == 1) {
        advance()
        return
    }
    val start = mark()
    repeat(operator.second) { advance() }
    start.collapse(operator.first)
}

/** Reads an expression, and says whether one was there. [structs] is false where a `{` starts a block. */
fun RtParsing.expression(structs: Boolean = true): Boolean = operand(ASSIGNMENT, structs) != null

private fun RtParsing.expressionOrError(lowest: Int, structs: Boolean) {
    if (operand(lowest, structs) == null) error(RattleSharedBundle.message("parser.expected.an.expression"))
}

/** An expression whose operators have at least this precedence. */
private fun RtParsing.operand(lowest: Int, structs: Boolean): PsiBuilder.Marker? {
    val first = unary(structs) ?: return null
    return operators(first, lowest, structs)
}

/** The operators after an operand. Only assignments group to the right. */
private fun RtParsing.operators(first: PsiBuilder.Marker, lowest: Int, structs: Boolean): PsiBuilder.Marker {
    var left = first
    while (true) {
        val operator = operatorHere() ?: break
        val tightness = precedence(operator.first)
        if (tightness < lowest) break
        val whole = left.precede()
        when {
            tightness == CAST -> {
                advance()
                type()
                whole.done(RtElementTypes.CAST_EXPR)
            }
            tightness == RANGE -> {
                advance()
                if (!atOperandEnd(structs)) expressionOrError(RANGE + 1, structs)
                whole.done(RtElementTypes.RANGE_EXPR)
            }
            else -> {
                readOperator(operator)
                expressionOrError(if (tightness == ASSIGNMENT) tightness else tightness + 1, structs)
                whole.done(RtElementTypes.BINARY_EXPR)
                if (tightness == COMPARISON && precedence(operatorHere()?.first) == COMPARISON) {
                    error(RattleSharedBundle.message("parser.comparison.operators.cant.be.chained.add.parentheses"))
                }
            }
        }
        left = whole
    }
    return left
}

/** Where `return`, `break` or a range has no operand. */
private fun RtParsing.atOperandEnd(structs: Boolean): Boolean = when (b.tokenType) {
    null, RtTokens.SEMICOLON, RtTokens.COMMA, RtTokens.RPAREN, RtTokens.RBRACKET, RtTokens.RBRACE, RtTokens.FAT_ARROW -> true
    RtTokens.LBRACE -> !structs
    else -> false
}

private fun RtParsing.unary(structs: Boolean): PsiBuilder.Marker? {
    when (b.tokenType) {
        RtTokens.MINUS, RtTokens.BANG, RtTokens.STAR -> {
            val start = mark()
            advance()
            if (unary(structs) == null) error(RattleSharedBundle.message("parser.expected.an.expression"))
            start.done(RtElementTypes.UNARY_EXPR)
            return start
        }
        RtTokens.AND -> {
            val start = mark()
            advance()
            if (atWord("raw") && (nth(1) === RtTokens.CONST || nth(1) === RtTokens.MUT)) {
                keyword(RtTokens.RAW)
                advance()
            } else {
                borrowAccess()
            }
            if (unary(structs) == null) error(RattleSharedBundle.message("parser.expected.an.expression"))
            start.done(RtElementTypes.REF_EXPR)
            return start
        }
        RtTokens.DOT_DOT, RtTokens.DOT_DOT_EQ -> {
            val start = mark()
            advance()
            if (!atOperandEnd(structs)) expressionOrError(RANGE + 1, structs)
            start.done(RtElementTypes.RANGE_EXPR)
            return start
        }
    }
    val first = primary(structs) ?: return null
    return suffixes(first)
}

private fun RtParsing.atSuffix(): Boolean =
    at(RtTokens.LPAREN) || at(RtTokens.LBRACKET) || at(RtTokens.QUESTION) || at(RtTokens.DOT)

/** Calls, fields, indices, `?` and `.await` after an expression. */
private fun RtParsing.suffixes(first: PsiBuilder.Marker): PsiBuilder.Marker {
    var left = first
    while (atSuffix()) {
        val whole = left.precede()
        when (b.tokenType) {
            RtTokens.DOT -> {
                advance()
                val second = nth(1)
                when {
                    eat(RtTokens.AWAIT) -> whole.done(RtElementTypes.AWAIT_EXPR)
                    eat(RtTokens.INTEGER_LITERAL) -> whole.done(RtElementTypes.FIELD_EXPR)
                    atName() && (second === RtTokens.LPAREN || (second === RtTokens.COLON_COLON && nth(2) === RtTokens.LT)) -> {
                        identifierOrKeywordName()
                        if (eat(RtTokens.COLON_COLON)) typeArguments()
                        if (at(RtTokens.LPAREN)) arguments() else error(RattleSharedBundle.message("parser.expected.paren"))
                        whole.done(RtElementTypes.METHOD_CALL_EXPR)
                    }
                    atIdentifier() -> {
                        identifier()
                        whole.done(RtElementTypes.FIELD_EXPR)
                    }
                    else -> {
                        // Left open as it is typed: `value.` is a field's access that has no name yet.
                        error(RattleSharedBundle.message("parser.expected.a.field.or.a.method"))
                        whole.done(RtElementTypes.FIELD_EXPR)
                    }
                }
            }
            RtTokens.QUESTION -> {
                advance()
                whole.done(RtElementTypes.TRY_EXPR)
            }
            RtTokens.LBRACKET -> {
                advance()
                expressionOrError(ASSIGNMENT, true)
                expect(RtTokens.RBRACKET)
                whole.done(RtElementTypes.INDEX_EXPR)
            }
            else -> {
                arguments()
                whole.done(RtElementTypes.CALL_EXPR)
            }
        }
        left = whole
    }
    return left
}

private fun RtParsing.identifierOrKeywordName() {
    if (atIdentifier()) identifier() else advance()
}

private fun RtParsing.arguments() {
    val start = mark()
    advance()
    list(RtTokens.RPAREN, "an expression") { expression() }
    start.done(RtElementTypes.VALUE_ARGUMENT_LIST)
}

private fun RtParsing.atProve(): Boolean = atWord("prove") && nth(1) === RtTokens.BANG

private fun RtParsing.atBlockLike(): Boolean = when (b.tokenType) {
    RtTokens.LBRACE, RtTokens.IF, RtTokens.MATCH, RtTokens.WHILE, RtTokens.LOOP, RtTokens.FOR, RtTokens.UNSAFE,
    RtTokens.DO, RtTokens.LIFETIME,
    -> true
    RtTokens.CONST -> nth(1) === RtTokens.LBRACE
    else -> false
}

private fun RtParsing.primary(structs: Boolean): PsiBuilder.Marker? {
    if (atProve()) return prove()
    if (atPath()) return pathExpression(structs)
    if (atBlockLike()) return blockLike()
    val start = mark()
    when (b.tokenType) {
        RtTokens.UNDERSCORE -> {
            advance()
            start.done(RtElementTypes.UNDERSCORE_EXPR)
        }
        RtTokens.LPAREN -> {
            advance()
            if (eat(RtTokens.RPAREN)) {
                start.done(RtElementTypes.UNIT_EXPR)
            } else {
                expressionOrError(ASSIGNMENT, true)
                if (eat(RtTokens.RPAREN)) {
                    start.done(RtElementTypes.PAREN_EXPR)
                } else {
                    if (!at(RtTokens.RPAREN)) expect(RtTokens.COMMA, "',' or ')'")
                    list(RtTokens.RPAREN, "an expression") { expression() }
                    start.done(RtElementTypes.TUPLE_EXPR)
                }
            }
        }
        RtTokens.LBRACKET -> {
            advance()
            if (!eat(RtTokens.RBRACKET)) {
                expressionOrError(ASSIGNMENT, true)
                if (eat(RtTokens.SEMICOLON)) {
                    expressionOrError(ASSIGNMENT, true)
                    expect(RtTokens.RBRACKET)
                } else {
                    if (!at(RtTokens.RBRACKET)) expect(RtTokens.COMMA, "',', ';' or ']'")
                    list(RtTokens.RBRACKET, "an expression") { expression() }
                }
            }
            start.done(RtElementTypes.ARRAY_EXPR)
        }
        RtTokens.OR, RtTokens.OR_OR, RtTokens.MOVE -> closure(start, structs)
        RtTokens.RETURN -> {
            advance()
            if (!atOperandEnd(true)) expressionOrError(ASSIGNMENT, true)
            start.done(RtElementTypes.RETURN_EXPR)
        }
        RtTokens.BREAK -> {
            advance()
            eat(RtTokens.LIFETIME)
            if (!atOperandEnd(structs)) expressionOrError(ASSIGNMENT, true)
            start.done(RtElementTypes.BREAK_EXPR)
        }
        RtTokens.CONTINUE -> {
            advance()
            eat(RtTokens.LIFETIME)
            start.done(RtElementTypes.CONTINUE_EXPR)
        }
        RtTokens.LET -> {
            advance()
            pattern()
            expect(RtTokens.EQ)
            expressionOrError(COMPARISON, structs)
            start.done(RtElementTypes.LET_EXPR)
        }
        RtTokens.ASYNC -> {
            advance()
            val afterMove = if (at(RtTokens.MOVE)) nth(1) else b.tokenType
            if (afterMove === RtTokens.OR || afterMove === RtTokens.OR_OR) {
                closure(start, structs)
            } else {
                eat(RtTokens.MOVE)
                clauses()
                if (at(RtTokens.LBRACE)) block() else error(RattleSharedBundle.message("parser.expected.brace"))
                start.done(RtElementTypes.BLOCK_EXPR)
            }
        }
        RtTokens.POUND -> {
            attributes()
            if (at(RtTokens.OR) || at(RtTokens.OR_OR) || at(RtTokens.MOVE)) {
                closure(start, structs)
            } else {
                error(RattleSharedBundle.message("parser.expected.a.closure"))
                start.drop()
                return null
            }
        }
        else -> {
            if (atLiteral()) {
                advance()
                start.done(RtElementTypes.LITERAL_EXPR)
            } else {
                start.drop()
                return null
            }
        }
    }
    return start
}

/** `prove! { .. }`, whose braces hold AnTT text. */
private fun RtParsing.prove(): PsiBuilder.Marker {
    val start = mark()
    advance()
    advance()
    anttBlock()
    start.done(RtElementTypes.PROVE_EXPR)
    return start
}

private fun RtParsing.pathExpression(structs: Boolean): PsiBuilder.Marker {
    val start = mark()
    path(inType = false)
    when {
        eat(RtTokens.BANG) -> {
            if (!macroArguments()) error(RattleSharedBundle.message("parser.expected.the.macros.arguments"))
            start.done(RtElementTypes.MACRO_EXPR)
        }
        structs && at(RtTokens.LBRACE) -> {
            structLiteralBody()
            start.done(RtElementTypes.STRUCT_LITERAL)
        }
        else -> start.done(RtElementTypes.PATH_EXPR)
    }
    return start
}

/**
 * A macro's arguments. Most are expressions between commas, as in `assert!(a < b, "no")` and `vec![0; n]`,
 * and are read as such, so that the names in them are found. Any others are a tree of tokens.
 */
private fun RtParsing.macroArguments(): Boolean {
    val closer = when (b.tokenType) {
        RtTokens.LPAREN -> RtTokens.RPAREN
        RtTokens.LBRACKET -> RtTokens.RBRACKET
        else -> return tokenTree()
    }
    val attempt = mark()
    val errorsBefore = errors
    advance()
    while (!at(closer) && !eof()) {
        if (!expression()) break
        if (!eat(RtTokens.COMMA) && !eat(RtTokens.SEMICOLON)) break
    }
    if (errors == errorsBefore && eat(closer)) {
        attempt.done(RtElementTypes.MACRO_ARGUMENTS)
        return true
    }
    attempt.rollbackTo()
    forgetErrorsAfter(errorsBefore)
    return tokenTree()
}

private fun RtParsing.structLiteralBody() {
    val start = mark()
    advance()
    while (!at(RtTokens.RBRACE) && !at(RtTokens.DOT_DOT) && !eof()) {
        val field = mark()
        attributes()
        if (at(RtTokens.INTEGER_LITERAL)) {
            advance()
            expect(RtTokens.COLON)
            expressionOrError(ASSIGNMENT, true)
        } else if (atIdentifier()) {
            identifier()
            if (eat(RtTokens.COLON)) expressionOrError(ASSIGNMENT, true)
        } else {
            field.drop()
            error(RattleSharedBundle.message("parser.expected.a.field"))
            break
        }
        field.done(RtElementTypes.STRUCT_LITERAL_FIELD)
        if (!eat(RtTokens.COMMA)) break
    }
    // The `..` of `S { a, .. } = s` has no base after it.
    if (eat(RtTokens.DOT_DOT) && !at(RtTokens.RBRACE)) expressionOrError(ASSIGNMENT, true)
    expect(RtTokens.RBRACE)
    start.done(RtElementTypes.STRUCT_LITERAL_BODY)
}

private fun RtParsing.closure(start: PsiBuilder.Marker, structs: Boolean) {
    eat(RtTokens.MOVE)
    if (!eat(RtTokens.OR_OR)) {
        val parameters = mark()
        if (expect(RtTokens.OR)) list(RtTokens.OR, "a parameter") { closureParameter() }
        parameters.done(RtElementTypes.VALUE_PARAMETER_LIST)
    }
    if (at(RtTokens.ARROW) || atClause()) {
        returnType()
        clauses()
        if (at(RtTokens.LBRACE)) blockExpression() else error(RattleSharedBundle.message("parser.expected.brace"))
    } else {
        expressionOrError(ASSIGNMENT, structs)
    }
    start.done(RtElementTypes.LAMBDA_EXPR)
}

private fun RtParsing.closureParameter(): Boolean {
    val start = mark()
    val before = b.currentOffset
    attributes()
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

// Blocks and statements

fun RtParsing.blockExpression(): PsiBuilder.Marker {
    val start = mark()
    block()
    start.done(RtElementTypes.BLOCK_EXPR)
    return start
}

/** `{ .. }`, which the caller has seen the brace of. */
fun RtParsing.block() {
    val start = mark()
    advance()
    while (!at(RtTokens.RBRACE) && !eof()) {
        if (!statement()) errorAdvance(RattleSharedBundle.message("parser.expected.a.statement"))
    }
    expect(RtTokens.RBRACE)
    start.done(RtElementTypes.BLOCK)
}

private fun RtParsing.blockOrError() {
    if (at(RtTokens.LBRACE)) block() else error(RattleSharedBundle.message("parser.expected.brace"))
}

private fun RtParsing.condition() = expressionOrError(ASSIGNMENT, false)

private fun RtParsing.blockLike(): PsiBuilder.Marker {
    val start = mark()
    when (b.tokenType) {
        RtTokens.LBRACE -> {
            block()
            start.done(RtElementTypes.BLOCK_EXPR)
        }
        RtTokens.IF -> {
            advance()
            condition()
            blockOrError()
            if (at(RtTokens.ELSE)) {
                val branch = mark()
                advance()
                if (at(RtTokens.IF) || at(RtTokens.LBRACE)) blockLike() else error(RattleSharedBundle.message("parser.expected.if.or.brace"))
                branch.done(RtElementTypes.ELSE_BRANCH)
            }
            start.done(RtElementTypes.IF_EXPR)
        }
        RtTokens.MATCH -> {
            advance()
            condition()
            if (at(RtTokens.LBRACE)) {
                val body = mark()
                advance()
                while (!at(RtTokens.RBRACE) && !eof()) {
                    if (!arm()) errorAdvance(RattleSharedBundle.message("parser.expected.a.pattern"))
                }
                expect(RtTokens.RBRACE)
                body.done(RtElementTypes.MATCH_BODY)
            } else {
                error(RattleSharedBundle.message("parser.expected.brace"))
            }
            start.done(RtElementTypes.MATCH_EXPR)
        }
        RtTokens.UNSAFE, RtTokens.CONST -> {
            advance()
            blockOrError()
            start.done(RtElementTypes.BLOCK_EXPR)
        }
        RtTokens.DO -> {
            advance()
            blockOrError()
            if (atWord("finally")) keyword(RtTokens.FINALLY) else error(RattleSharedBundle.message("parser.expected.finally"))
            blockOrError()
            start.done(RtElementTypes.DO_FINALLY_EXPR)
        }
        else -> {
            if (at(RtTokens.LIFETIME)) {
                val label = mark()
                advance()
                expect(RtTokens.COLON)
                label.done(RtElementTypes.LABEL_DECL)
            }
            when (b.tokenType) {
                RtTokens.LOOP -> {
                    advance()
                    blockOrError()
                    start.done(RtElementTypes.LOOP_EXPR)
                }
                RtTokens.WHILE -> {
                    advance()
                    condition()
                    blockOrError()
                    start.done(RtElementTypes.WHILE_EXPR)
                }
                RtTokens.FOR -> {
                    advance()
                    pattern()
                    expect(RtTokens.IN)
                    condition()
                    blockOrError()
                    start.done(RtElementTypes.FOR_EXPR)
                }
                else -> {
                    blockOrError()
                    start.done(RtElementTypes.BLOCK_EXPR)
                }
            }
        }
    }
    return start
}

/** A statement or an arm ends at a block's `}`, unless a `.` or a `?` follows. */
private fun RtParsing.afterBlock(block: PsiBuilder.Marker) {
    if (at(RtTokens.DOT) || at(RtTokens.QUESTION)) operators(suffixes(block), ASSIGNMENT, true)
}

private fun RtParsing.arm(): Boolean {
    val start = mark()
    val before = b.currentOffset
    attributes()
    if (!pattern(report = false)) {
        if (b.currentOffset == before) {
            start.drop()
            return false
        }
        error(RattleSharedBundle.message("parser.expected.a.pattern"))
    }
    if (at(RtTokens.IF)) {
        val guard = mark()
        advance()
        expressionOrError(ASSIGNMENT, true)
        guard.done(RtElementTypes.MATCH_GUARD)
    }
    expect(RtTokens.FAT_ARROW)
    val endsWithBlock = if (atBlockLike()) {
        afterBlock(blockLike())
        true
    } else {
        expressionOrError(ASSIGNMENT, true)
        false
    }
    if (!eat(RtTokens.COMMA) && !endsWithBlock && !at(RtTokens.RBRACE)) error(RattleSharedBundle.message("parser.expected.comma"))
    start.done(RtElementTypes.MATCH_ARM)
    return true
}

/** After the first name of `a::b! {`. */
private fun RtParsing.startsBracedCall(): Boolean {
    var steps = if (at(RtTokens.COLON_COLON)) 1 else 0
    if (!isName(nth(steps))) return false
    steps++
    while (nth(steps) === RtTokens.COLON_COLON && isName(nth(steps + 1))) steps += 2
    return nth(steps) === RtTokens.BANG && nth(steps + 1) === RtTokens.LBRACE
}

/** Reads a statement, if one starts here. */
fun RtParsing.statement(): Boolean {
    if (at(RtTokens.POUND)) {
        if (nth(1) === RtTokens.BANG || atItem(attributesLength())) return item()
    } else if (atItem()) {
        return item()
    }
    val start = mark()
    attributes()
    when {
        at(RtTokens.LET) -> {
            advance()
            pattern()
            if (eat(RtTokens.COLON)) type()
            if (eat(RtTokens.EQ)) expressionOrError(ASSIGNMENT, true)
            if (at(RtTokens.ELSE)) {
                val otherwise = mark()
                advance()
                blockOrError()
                otherwise.done(RtElementTypes.LET_ELSE)
            }
            expect(RtTokens.SEMICOLON)
            start.done(RtElementTypes.LET_STMT)
        }
        eat(RtTokens.SEMICOLON) -> start.done(RtElementTypes.EMPTY_STMT)
        atBlockLike() -> {
            afterBlock(blockLike())
            eat(RtTokens.SEMICOLON)
            start.done(RtElementTypes.EXPR_STMT)
        }
        atProve() -> {
            prove()
            eat(RtTokens.SEMICOLON)
            start.done(RtElementTypes.EXPR_STMT)
        }
        atPlainPath() && startsBracedCall() -> {
            afterBlock(pathExpression(structs = true))
            eat(RtTokens.SEMICOLON)
            start.done(RtElementTypes.EXPR_STMT)
        }
        else -> {
            if (!expression()) {
                start.drop()
                return false
            }
            if (!eat(RtTokens.SEMICOLON) && !at(RtTokens.RBRACE)) error(RattleSharedBundle.message("parser.expected.semicolon"))
            start.done(RtElementTypes.EXPR_STMT)
        }
    }
    return true
}
