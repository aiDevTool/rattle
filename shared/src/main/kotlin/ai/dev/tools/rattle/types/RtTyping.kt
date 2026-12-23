package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.macros.RtMacroExpansions
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtBlock
import ai.dev.tools.rattle.psi.RtConstParameter
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtMeta
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtSelfParameter
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtValueParameter
import ai.dev.tools.rattle.resolve.RtCrates
import ai.dev.tools.rattle.resolve.RtImpls
import ai.dev.tools.rattle.resolve.RtLexicalScope
import ai.dev.tools.rattle.resolve.RtNamespace
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import java.util.concurrent.ConcurrentHashMap

/** A method or another item that a type has, with what its impl's parameters stand for in that type. */
class RtMember(val element: RtNamedElement, val substitution: RtSubstitution, val owner: PsiElement)

/** A field that a type has: one with a name, or the `0` of a tuple. */
class RtField(val name: String, val element: RtNamedElement?, val type: RtTy)

/**
 * The types of expressions and variables.
 *
 * It follows what the code says: a literal, a written type, a call's result with the type arguments that
 * the call's own arguments decide, a field, a method of an impl or of a bound, a pattern's parts. It has no
 * solver, so a type that only later code decides stays unknown.
 */
object RtTyping {
    private val FN_TRAITS = setOf("Fn", "FnMut", "FnOnce")

    private fun expressions(element: PsiElement): List<PsiElement> = element.node.getChildren(RtElementTypes.EXPRESSIONS).map { it.psi }

    private fun firstExpression(element: PsiElement): PsiElement? = element.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi

    private fun firstType(element: PsiElement?): PsiElement? = element?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.psi

    private fun cache(element: PsiElement): MutableMap<PsiElement, RtTy>? {
        val file = element.containingFile ?: return null
        return CachedValuesManager.getCachedValue(file) {
            CachedValueProvider.Result.create(ConcurrentHashMap<PsiElement, RtTy>(), PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    private inline fun cached(element: PsiElement, context: RtResolveContext, compute: () -> RtTy): RtTy {
        val cache = cache(element)
        cache?.get(element)?.let { return it }
        val before = context.trips
        val type = context.guarded("type" to element, RtTy.Unknown) { compute() }
        // An answer that was cut short where it met itself is not kept.
        if (context.trips == before) cache?.put(element, type)
        return type
    }

    // Expressions

    fun typeOf(expression: PsiElement?, context: RtResolveContext = RtResolveContext()): RtTy {
        expression ?: return RtTy.Unknown
        return cached(expression, context) { normalize(compute(expression, context), expression, context) }
    }

    private fun compute(expression: PsiElement, context: RtResolveContext): RtTy {
        val node = expression.node
        return when (node.elementType) {
            RtElementTypes.PAREN_EXPR -> typeOf(firstExpression(expression), context)
            RtElementTypes.LITERAL_EXPR -> settled(literal(expression), expression, context)
            RtElementTypes.UNIT_EXPR, RtElementTypes.PROVE_EXPR, RtElementTypes.WHILE_EXPR, RtElementTypes.FOR_EXPR -> RtTy.UNIT
            RtElementTypes.TUPLE_EXPR -> RtTy.Tuple(expressions(expression).map { typeOf(it, context) })
            RtElementTypes.ARRAY_EXPR -> {
                val parts = expressions(expression)
                val element = typeOf(parts.firstOrNull(), context)
                if (node.findChildByType(RtTokens.SEMICOLON) != null) RtTy.Array(element, parts.getOrNull(1)?.text) else RtTy.Array(element, parts.size.toString())
            }
            RtElementTypes.PATH_EXPR -> {
                val path = PsiTreeUtil.getChildOfType(expression, RtPath::class.java) ?: return RtTy.Unknown
                valueOf(RtPathResolver.resolve(path, context).firstOrNull(), path, context)
            }
            RtElementTypes.STRUCT_LITERAL -> structLiteral(expression, context)
            RtElementTypes.CALL_EXPR -> call(expression, context, awaited = false)
            RtElementTypes.METHOD_CALL_EXPR -> methodCall(expression, context, awaited = false)
            RtElementTypes.FIELD_EXPR -> fieldOf(expression, context)?.type ?: RtTy.Unknown
            RtElementTypes.INDEX_EXPR -> index(expression, context)
            RtElementTypes.TRY_EXPR -> {
                val inner = typeOf(firstExpression(expression), context)
                if (inner is RtTy.Adt && inner.item.name in TRIED) inner.arguments.firstOrNull() ?: RtTy.Unknown else RtTy.Unknown
            }
            RtElementTypes.AWAIT_EXPR -> {
                val future = firstExpression(expression) ?: return RtTy.Unknown
                when (future.node.elementType) {
                    RtElementTypes.CALL_EXPR -> call(future, context, awaited = true)
                    RtElementTypes.METHOD_CALL_EXPR -> methodCall(future, context, awaited = true)
                    else -> projection(RtTy.Projection(typeOf(future, context), null, "Output"), expression, context) ?: RtTy.Unknown
                }
            }
            RtElementTypes.REF_EXPR -> {
                val inner = typeOf(firstExpression(expression), context)
                val isMutable = node.findChildByType(RtTokens.MUT) != null
                if (node.findChildByType(RtTokens.RAW) != null) {
                    RtTy.Pointer(inner, isMutable)
                } else {
                    RtTy.Ref(inner, isMutable, node.findChildByType(RtTokens.PIN) != null)
                }
            }
            RtElementTypes.UNARY_EXPR -> {
                val inner = typeOf(firstExpression(expression), context)
                if (node.firstChildNode.elementType === RtTokens.STAR) dereferenced(inner, expression, context) else inner
            }
            RtElementTypes.CAST_EXPR -> RtLowering.lower(firstType(expression), context)
            RtElementTypes.BINARY_EXPR -> binary(expression, context)
            RtElementTypes.RANGE_EXPR -> range(expression, context)
            RtElementTypes.BLOCK_EXPR -> {
                if (node.findChildByType(RtTokens.ASYNC) != null) return RtTy.Unknown
                block(PsiTreeUtil.getChildOfType(expression, RtBlock::class.java), context)
            }
            RtElementTypes.DO_FINALLY_EXPR -> block(PsiTreeUtil.getChildOfType(expression, RtBlock::class.java), context)
            RtElementTypes.IF_EXPR -> {
                val otherwise = node.findChildByType(RtElementTypes.ELSE_BRANCH)?.psi ?: return RtTy.UNIT
                val first = block(PsiTreeUtil.getChildOfType(expression, RtBlock::class.java), context)
                if (first.isKnown && first !== RtTy.Never) first else typeOf(firstExpression(otherwise), context)
            }
            RtElementTypes.MATCH_EXPR -> {
                val arms = node.findChildByType(RtElementTypes.MATCH_BODY)?.psi?.children.orEmpty()
                    .filter { it.node.elementType === RtElementTypes.MATCH_ARM }
                var found: RtTy = if (arms.isEmpty()) RtTy.Never else RtTy.Unknown
                for (arm in arms) {
                    val type = typeOf(expressions(arm).lastOrNull(), context)
                    if (type === RtTy.Never && !found.isKnown) found = type
                    if (type.isKnown && type !== RtTy.Never) {
                        found = type
                        break
                    }
                }
                found
            }
            RtElementTypes.LET_EXPR -> RtTy.BOOL
            RtElementTypes.LAMBDA_EXPR -> lambda(expression, context)
            RtElementTypes.RETURN_EXPR, RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR -> RtTy.Never
            RtElementTypes.MACRO_EXPR -> macro(expression, context)
            else -> RtTy.Unknown
        }
    }

    private val TRIED = setOf("Option", "Result")

    // What the code around an expression asks of it

    private fun isOpen(type: RtTy): Boolean = type === RtTy.Integer || type === RtTy.Float

    /** Whether a number with no suffix can be of the type: a whole number of an integer type, one with a point of a float. */
    private fun fits(open: RtTy, wanted: RtTy?): Boolean =
        wanted is RtTy.Primitive && wanted.name in (if (open === RtTy.Integer) RtTy.INTEGERS else RtTy.FLOATS)

    /**
     * A number with no suffix has the type that is expected where it stands, if that is a type of its kind
     * (`compiler/typeck/src/checker/literals.rt`). Where nothing is expected it stays open.
     */
    private fun settled(open: RtTy, expression: PsiElement, context: RtResolveContext): RtTy {
        if (!isOpen(open)) return open
        val wanted = expectedOf(expression, context)
        return if (fits(open, wanted)) wanted!! else open
    }

    private val SHIFTS = setOf(RtTokens.SHL, RtTokens.SHR, RtTokens.SHL_EQ, RtTokens.SHR_EQ)

    private val LOOPS = setOf(RtElementTypes.WHILE_EXPR, RtElementTypes.FOR_EXPR, RtElementTypes.LOOP_EXPR)

    /**
     * The type that the code around an expression asks of it, where the code says so outright: a written
     * type, a parameter, a field, what the function returns, the other side of an operator. There is no
     * solver here, so what only later code decides is not known.
     */
    fun expectedOf(expression: PsiElement, context: RtResolveContext = RtResolveContext()): RtTy? {
        val parent = expression.parent ?: return null
        val type = parent.node.elementType
        return when {
            type === RtElementTypes.PAREN_EXPR -> expectedOf(parent, context)
            // An `else` has what its `if` has.
            type === RtElementTypes.ELSE_BRANCH -> parent.parent?.let { expectedOf(it, context) }
            // The length of `[T; 4]`.
            type === RtElementTypes.ARRAY_TYPE -> RtTy.Primitive("usize")
            type === RtElementTypes.UNARY_EXPR ->
                if (operator(parent) === RtTokens.MINUS || operator(parent) === RtTokens.BANG) expectedOf(parent, context) else null
            type === RtElementTypes.LET_STMT || type === RtElementTypes.LET_EXPR || parent is RtConstant || parent is RtStaticItem ->
                firstType(parent)?.takeIf { firstExpression(parent) === expression }?.let { RtLowering.lower(it, context) }
            type === RtElementTypes.VALUE_ARGUMENT_LIST -> parameterFor(parent, expression, context)
            type === RtElementTypes.STRUCT_LITERAL_FIELD -> {
                val field = parent.references.firstNotNullOfOrNull { it.resolve() as? RtNamedField }
                field?.typeElement?.let { RtLowering.lower(it, context) }?.takeIf { it !is RtTy.Param }
            }
            type === RtElementTypes.RETURN_EXPR -> returned(parent, context)
            type === RtElementTypes.EXPR_STMT -> {
                val block = parent.parent as? RtBlock ?: return null
                val isValue = parent.node.findChildByType(RtTokens.SEMICOLON) == null && block.children.lastOrNull { it.node.elementType in STATEMENTS } === parent
                if (isValue) expectedOfBlock(block, context) else null
            }
            type === RtElementTypes.MATCH_ARM -> {
                // The value of an arm, and not its guard.
                val match = parent.parent?.parent?.takeIf { it.node.elementType === RtElementTypes.MATCH_EXPR } ?: return null
                if (expressions(parent).lastOrNull() === expression) expectedOf(match, context) else null
            }
            type === RtElementTypes.BINARY_EXPR -> {
                val sign = operator(parent)
                val sides = expressions(parent)
                val isLeft = sides.firstOrNull() === expression
                val other = (if (isLeft) sides.getOrNull(1) else sides.firstOrNull()) ?: return null
                when {
                    sign === RtTokens.AND_AND || sign === RtTokens.OR_OR -> null
                    sign in SHIFTS -> if (isLeft && sign !in ASSIGNMENTS) expectedOf(parent, context) else null
                    sign in ASSIGNMENTS -> if (isLeft) null else typeOf(other, context).let { if (it is RtTy.Ref) it.inner else it }
                    else -> {
                        val beside = typeOf(other, context).let { if (it is RtTy.Ref) it.inner else it }
                        if (beside is RtTy.Primitive && beside.isNumber) beside else if (sign in COMPARISONS) null else expectedOf(parent, context)
                    }
                }
            }
            type === RtElementTypes.RANGE_EXPR -> {
                val other = expressions(parent).firstOrNull { it !== expression } ?: return null
                typeOf(other, context).takeIf { it is RtTy.Primitive && it.isNumber }
            }
            type === RtElementTypes.ARRAY_EXPR -> {
                val parts = expressions(parent)
                // The count of `[value; count]` is a `usize`.
                if (parent.node.findChildByType(RtTokens.SEMICOLON) != null && parts.getOrNull(1) === expression) return RtTy.Primitive("usize")
                (expectedOf(parent, context) as? RtTy.Array)?.element
                    ?: parts.firstOrNull { it !== expression && it.node.elementType !== RtElementTypes.LITERAL_EXPR }?.let { typeOf(it, context) }
            }
            type === RtElementTypes.TUPLE_EXPR -> (expectedOf(parent, context) as? RtTy.Tuple)?.elements?.getOrNull(expressions(parent).indexOf(expression))
            type === RtElementTypes.INDEX_EXPR -> {
                val sides = expressions(parent)
                if (sides.firstOrNull() === expression) return null
                var base = typeOf(sides.firstOrNull(), context)
                while (base is RtTy.Ref) base = base.inner
                if (base is RtTy.Array || base is RtTy.Slice || (base is RtTy.Adt && base.item.name == "Vec")) RtTy.Primitive("usize") else null
            }
            else -> null
        }
    }

    /** What the function that a `return` leaves gives. A closure's is not written. */
    private fun returned(place: PsiElement, context: RtResolveContext): RtTy? {
        var holder: PsiElement? = place.parent
        while (holder != null && holder !is RtFunction) {
            if (holder.node.elementType === RtElementTypes.LAMBDA_EXPR) return null
            holder = holder.parent
        }
        val function = holder as? RtFunction ?: return null
        val written = function.returnType?.let(::firstType) ?: return RtTy.UNIT
        return RtLowering.lower(written, context)
    }

    /** What is asked of a block's value: the function's result for its body, and else what is asked of the expression that the block is of. */
    private fun expectedOfBlock(block: RtBlock, context: RtResolveContext): RtTy? {
        var holder: PsiElement = block.parent ?: return null
        if (holder is RtFunction) return returned(block, context)
        // An `else` and the like stand between a block and its expression.
        while (holder.node.elementType !in RtElementTypes.EXPRESSIONS) holder = holder.parent?.takeIf { it !is RtBlock && it !is PsiFile } ?: return null
        val type = holder.node.elementType
        if (type in LOOPS || type === RtElementTypes.LAMBDA_EXPR) return null
        return expectedOf(holder, context)
    }

    /** The type of the parameter that an argument is given for, where the call's own arguments don't decide it. */
    private fun parameterFor(list: PsiElement, argument: PsiElement, context: RtResolveContext): RtTy? {
        val call = list.parent ?: return null
        var index = expressions(list).indexOf(argument)
        val function: RtFunction
        val substitution: RtSubstitution
        when (call.node.elementType) {
            RtElementTypes.METHOD_CALL_EXPR -> {
                val member = methodOf(call, context).firstOrNull() ?: return null
                function = member.element as? RtFunction ?: return null
                substitution = member.substitution
            }
            RtElementTypes.CALL_EXPR -> {
                val callee = firstExpression(call)?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: return null
                val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return null
                when (val target = RtPathResolver.resolve(path, context).firstOrNull()) {
                    is RtFunction -> {
                        function = target
                        substitution = ownerSubstitution(function, path, context)
                        // `Type::method(value, ..)` gives `self` first.
                        if (function.isMethod) index--
                    }
                    is RtStructItem, is RtEnumVariant -> {
                        val field = tupleFields(target)?.getOrNull(index) ?: return null
                        return RtLowering.lower(field, context).takeIf { it is RtTy.Primitive }
                    }
                    else -> return null
                }
            }
            else -> return null
        }
        val parameter = function.valueParameters.getOrNull(index) ?: return null
        val bindable = (RtLowering.generics(function) + RtLowering.generics(function.owner)).toSet<PsiElement>()
        return when (val written = RtLowering.lower(parameter.typeElement, context)) {
            is RtTy.Param -> substitution.types[written.parameter] ?: if (written.parameter in bindable) null else written
            is RtTy.SelfOf -> substitution.self
            else -> written
        }
    }

    /** A variable that holds a number with no suffix has the type that the first of its uses asks for. */
    private fun settledByUses(binding: RtBindingPat, open: RtTy, context: RtResolveContext): RtTy {
        if (!isOpen(open)) return open
        val name = binding.name ?: return open
        val scope = PsiTreeUtil.getParentOfType(binding, RtFunction::class.java)?.block ?: return open
        for (path in PsiTreeUtil.findChildrenOfType(scope, RtPath::class.java)) {
            if (path.referenceName != name || path.qualifier != null) continue
            val use = path.parent?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: continue
            if (path.reference?.resolve() !== binding) continue
            val wanted = expectedOf(use, context)
            if (fits(open, wanted)) return wanted!!
        }
        return open
    }

    private fun literal(expression: PsiElement): RtTy {
        val token = expression.node.firstChildNode ?: return RtTy.Unknown
        val text = token.text
        return when (token.elementType) {
            RtTokens.INTEGER_LITERAL -> {
                val isHex = text.startsWith("0x") || text.startsWith("0X")
                RtTy.INTEGERS.firstOrNull { text.endsWith(it) }?.let { RtTy.Primitive(it) }
                    ?: RtTy.FLOATS.firstOrNull { !isHex && text.endsWith(it) }?.let { RtTy.Primitive(it) }
                    ?: RtTy.Integer
            }
            RtTokens.FLOAT_LITERAL -> RtTy.FLOATS.firstOrNull { text.endsWith(it) }?.let { RtTy.Primitive(it) } ?: RtTy.Float
            RtTokens.STRING_LITERAL, RtTokens.RAW_STRING_LITERAL -> RtTy.Ref(RtTy.STR)
            RtTokens.BYTE_STRING_LITERAL, RtTokens.RAW_BYTE_STRING_LITERAL -> RtTy.Ref(RtTy.Array(RtTy.Primitive("u8")))
            RtTokens.CHAR_LITERAL -> RtTy.Primitive("char")
            RtTokens.BYTE_LITERAL -> RtTy.Primitive("u8")
            RtTokens.TRUE, RtTokens.FALSE -> RtTy.BOOL
            else -> RtTy.Unknown
        }
    }

    /** The type of a block's last expression, or `()` if a `;` ends it. */
    private fun block(block: RtBlock?, context: RtResolveContext): RtTy {
        block ?: return RtTy.Unknown
        val last = block.children.lastOrNull { it.node.elementType in STATEMENTS } ?: return RtTy.UNIT
        if (last.node.elementType !== RtElementTypes.EXPR_STMT) return RtTy.UNIT
        val expression = firstExpression(last) ?: return RtTy.UNIT
        if (expression.node.elementType in JUMPS) return RtTy.Never
        if (last.node.findChildByType(RtTokens.SEMICOLON) != null) {
            return if (typeOf(expression, context) === RtTy.Never) RtTy.Never else RtTy.UNIT
        }
        return typeOf(expression, context)
    }

    private val STATEMENTS = setOf(RtElementTypes.LET_STMT, RtElementTypes.EXPR_STMT)

    private val JUMPS = setOf(RtElementTypes.RETURN_EXPR, RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR)

    private fun operator(expression: PsiElement): IElementType? {
        var child = expression.node.firstChildNode
        while (child != null) {
            val type = child.elementType
            if (type !== TokenType.WHITE_SPACE && !RtTokens.COMMENTS.contains(type) && !RtElementTypes.EXPRESSIONS.contains(type)) return type
            child = child.treeNext
        }
        return null
    }

    private fun binary(expression: PsiElement, context: RtResolveContext): RtTy {
        val sign = operator(expression)
        if (sign in COMPARISONS) return RtTy.BOOL
        if (sign in ASSIGNMENTS) return RtTy.UNIT
        val sides = expressions(expression)
        val left = typeOf(sides.getOrNull(0), context).let { if (it is RtTy.Ref && it.inner.isNumber) it.inner else it }
        if (left is RtTy.Primitive) return left
        if (left === RtTy.Integer || left === RtTy.Float) {
            val right = typeOf(sides.getOrNull(1), context).let { if (it is RtTy.Ref) it.inner else it }
            return if (right is RtTy.Primitive && right.isNumber) right else left
        }
        val trait = OPERATOR_TRAITS[sign] ?: return RtTy.Unknown
        return associatedType(left, trait, "Output", expression, context) ?: RtTy.Unknown
    }

    private val RtTy.isNumber: Boolean
        get() = this === RtTy.Integer || this === RtTy.Float || (this is RtTy.Primitive && (name in RtTy.INTEGERS || name in RtTy.FLOATS))

    private val COMPARISONS = setOf(
        RtTokens.EQ_EQ, RtTokens.NE, RtTokens.LT, RtTokens.LE, RtTokens.GT, RtTokens.GE, RtTokens.AND_AND, RtTokens.OR_OR,
    )

    private val ASSIGNMENTS = setOf(
        RtTokens.EQ, RtTokens.PLUS_EQ, RtTokens.MINUS_EQ, RtTokens.STAR_EQ, RtTokens.SLASH_EQ, RtTokens.PERCENT_EQ,
        RtTokens.AND_EQ, RtTokens.OR_EQ, RtTokens.CARET_EQ, RtTokens.SHL_EQ, RtTokens.SHR_EQ,
    )

    private val OPERATOR_TRAITS = mapOf(
        RtTokens.PLUS to "Add", RtTokens.MINUS to "Sub", RtTokens.STAR to "Mul", RtTokens.SLASH to "Div",
        RtTokens.PERCENT to "Rem", RtTokens.AND to "BitAnd", RtTokens.OR to "BitOr", RtTokens.CARET to "BitXor",
        RtTokens.SHL to "Shl", RtTokens.SHR to "Shr",
    )

    private fun range(expression: PsiElement, context: RtResolveContext): RtTy {
        val node = expression.node
        val sides = expressions(expression)
        val isInclusive = node.findChildByType(RtTokens.DOT_DOT_EQ) != null
        val startsWithDots = node.firstChildNode.elementType.let { it === RtTokens.DOT_DOT || it === RtTokens.DOT_DOT_EQ }
        val name = when {
            sides.isEmpty() -> "range_full"
            startsWithDots -> if (isInclusive) "range_to_inclusive" else "range_to"
            sides.size == 1 -> "range_from"
            else -> if (isInclusive) "range_inclusive" else "range"
        }
        val item = RtLang.item(expression.project, name) ?: return RtTy.Unknown
        val bound = sides.map { typeOf(it, context) }.firstOrNull { it is RtTy.Primitive } ?: typeOf(sides.firstOrNull(), context)
        return RtTy.Adt(item, RtLowering.generics(item).map { bound })
    }

    private fun macro(expression: PsiElement, context: RtResolveContext): RtTy {
        val name = PsiTreeUtil.getChildOfType(expression, RtPath::class.java)?.referenceName ?: return RtTy.Unknown
        return when (name) {
            "vec" -> {
                val arguments = expression.node.findChildByType(RtElementTypes.MACRO_ARGUMENTS)?.psi
                val element = typeOf(arguments?.let(::firstExpression), context)
                val vec = prelude(expression, "Vec", context) ?: return RtTy.Unknown
                val parameters = RtLowering.generics(vec)
                RtTy.Adt(vec, parameters.mapIndexed { index, parameter -> if (index == 0) element else RtLowering.lower(firstType(parameter), context) })
            }
            "format" -> prelude(expression, "String", context)?.let { RtTy.Adt(it) } ?: RtTy.Unknown
            "matches", "cfg" -> RtTy.BOOL
            "panic", "todo", "unreachable", "unimplemented" -> RtTy.Never
            "assert", "assert_eq", "assert_ne", "debug_assert", "debug_assert_eq", "debug_assert_ne", "println", "print",
            "eprintln", "eprint",
            -> RtTy.UNIT
            "line", "column" -> RtTy.Primitive("u32")
            "file", "stringify", "concat", "module_path", "include_str" -> RtTy.Ref(RtTy.STR)
            else -> RtMacroExpansions.of(expression)?.block?.let { block(it, context) } ?: RtTy.Unknown
        }
    }

    private fun prelude(place: PsiElement, name: String, context: RtResolveContext): RtNamedElement? =
        RtCrates.prelude(place, name, RtNamespace.TYPES_ONLY, context).firstOrNull { it is RtStructItem || it is RtEnumItem } as? RtNamedElement

    // Names

    /** The type of what a path names as a value. */
    private fun valueOf(target: PsiElement?, path: RtPath?, context: RtResolveContext): RtTy = when (target) {
        is RtBindingPat -> typeOfBinding(target, context)
        is RtSelfParameter -> selfParameter(target, context)
        is RtConstant, is RtStaticItem, is RtConstParameter -> RtLowering.lower(firstType(target), context)
        is RtFunction -> {
            val base = path?.let { ownerSubstitution(target, it, context) } ?: RtSubstitution.EMPTY
            RtTy.Function(target.valueParameters.map { RtLowering.lower(it.typeElement, context) }, RtLowering.result(target, context))
                .substitute(base)
        }
        is RtStructItem -> constructorType(RtTy.Adt(target, RtLowering.arguments(path, target, context)), target, context)
        is RtEnumVariant -> target.enum?.let { enum ->
            constructorType(RtTy.Adt(enum, RtLowering.arguments(path?.qualifier, enum, context)), target, context)
        } ?: RtTy.Unknown
        is RtImplItem -> {
            // `Self` as a value: the struct of the impl.
            val self = RtLowering.lower(target.selfType, context)
            if (self is RtTy.Adt) constructorType(self, self.item, context) else self
        }
        else -> RtTy.Unknown
    }

    /** The type of the name of a struct or a variant: the type itself, or a function that takes its fields. */
    private fun constructorType(type: RtTy.Adt, owner: PsiElement, context: RtResolveContext): RtTy {
        val fields = tupleFields(owner) ?: return type
        val substitution = RtLowering.substitutionOf(type)
        return RtTy.Function(fields.map { RtLowering.lower(it, context).substitute(substitution) }, type)
    }

    /** The types of the fields of `struct Pair(u8, u8)` or of a variant like it, as they are written. */
    private fun tupleFields(owner: PsiElement): List<PsiElement>? {
        val fields = owner.node.findChildByType(RtElementTypes.TUPLE_FIELDS)?.psi ?: return null
        return fields.children.filter { it.node.elementType === RtElementTypes.TUPLE_FIELD }.mapNotNull { firstType(it) }
    }

    private fun selfParameter(parameter: RtSelfParameter, context: RtResolveContext): RtTy {
        parameter.typeElement?.let { return RtLowering.lower(it, context) }
        val self = RtLowering.selfType(parameter, context)
        if (!parameter.isReference) return self
        return RtTy.Ref(self, parameter.isMutable, parameter.node.findChildByType(RtTokens.PIN) != null)
    }

    /** The type of a declaration that has one: a variable, a field, a constant, a function's result. */
    fun typeOfDeclaration(element: PsiElement, context: RtResolveContext = RtResolveContext()): RtTy = when (element) {
        is RtNamedField -> RtLowering.lower(element.typeElement, context)
        is RtFunction -> RtLowering.result(element, context)
        is RtEnumVariant -> element.enum?.let { RtLowering.identity(it) } ?: RtTy.Unknown
        else -> normalize(valueOf(element, null, context), element, context)
    }

    // Calls

    private fun arguments(call: PsiElement): List<PsiElement> =
        call.node.findChildByType(RtElementTypes.VALUE_ARGUMENT_LIST)?.psi?.let(::expressions).orEmpty()

    private fun call(expression: PsiElement, context: RtResolveContext, awaited: Boolean): RtTy {
        val callee = firstExpression(expression) ?: return RtTy.Unknown
        val arguments = arguments(expression)
        if (callee.node.elementType === RtElementTypes.PATH_EXPR) {
            val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return RtTy.Unknown
            when (val target = RtPathResolver.resolve(path, context).firstOrNull()) {
                is RtFunction -> return invoke(target, ownerSubstitution(target, path, context), path.typeArguments, arguments, context, awaited)
                is RtStructItem -> return construct(RtTy.Adt(target, RtLowering.arguments(path, target, context)), target, arguments, context)
                is RtEnumVariant -> {
                    val enum = target.enum ?: return RtTy.Unknown
                    return construct(RtTy.Adt(enum, RtLowering.arguments(path.qualifier, enum, context)), target, arguments, context)
                }
                is RtImplItem -> {
                    val self = RtLowering.lower(target.selfType, context)
                    return if (self is RtTy.Adt) construct(self, self.item, arguments, context) else RtTy.Unknown
                }
            }
        }
        return when (val type = typeOf(callee, context)) {
            is RtTy.Function -> type.result
            else -> projection(RtTy.Projection(type, null, "Output"), expression, context) ?: RtTy.Unknown
        }
    }

    /** `Some(1)` is an `Option<{integer}>`: the fields' types say what the arguments give for each parameter. */
    private fun construct(type: RtTy.Adt, owner: PsiElement, arguments: List<PsiElement>, context: RtResolveContext): RtTy {
        if (type.isComplete) return type
        val fields = tupleFields(owner) ?: return type
        val parameters = RtLowering.generics(type.item)
        val bindings = HashMap<PsiElement, RtTy>()
        for ((parameter, given) in parameters.zip(type.arguments)) if (given.isKnown) bindings[parameter] = given
        val bindable = parameters.toSet<PsiElement>()
        for ((field, argument) in fields.zip(arguments)) {
            RtUnifier.unify(RtLowering.lower(field, context), typeOf(argument, context), bindings, bindable)
        }
        return RtTy.Adt(type.item, parameters.map { bindings[it] ?: RtTy.Unknown })
    }

    private fun structLiteral(expression: PsiElement, context: RtResolveContext): RtTy {
        val path = PsiTreeUtil.getChildOfType(expression, RtPath::class.java) ?: return RtTy.Unknown
        val type = RtLowering.ofPath(path, context)
        if (type !is RtTy.Adt || type.isComplete) return type
        val target = RtPathResolver.resolve(path, context).firstOrNull()
        val declared = when {
            target is RtEnumVariant -> target.namedFields
            else -> (type.item as? RtStructItem)?.namedFields.orEmpty()
        }
        val parameters = RtLowering.generics(type.item)
        val bindings = HashMap<PsiElement, RtTy>()
        for ((parameter, given) in parameters.zip(type.arguments)) if (given.isKnown) bindings[parameter] = given
        val bindable = parameters.toSet<PsiElement>()
        val body = expression.node.findChildByType(RtElementTypes.STRUCT_LITERAL_BODY)?.psi
        for (given in body?.children.orEmpty()) {
            if (given.node.elementType !== RtElementTypes.STRUCT_LITERAL_FIELD) continue
            val name = given.node.findChildByType(RtTokens.IDENTIFIER)?.text?.removePrefix("r#") ?: continue
            val field = declared.firstOrNull { it.name == name } as? RtNamedField ?: continue
            val value = firstExpression(given)
            val actual = if (value != null) {
                typeOf(value, context)
            } else {
                RtLexicalScope.resolve(given, name, RtNamespace.VALUES_ONLY, context).firstOrNull()?.let { valueOf(it, null, context) } ?: RtTy.Unknown
            }
            RtUnifier.unify(RtLowering.lower(field.typeElement, context), actual, bindings, bindable)
        }
        return RtTy.Adt(type.item, parameters.map { bindings[it] ?: RtTy.Unknown })
    }

    /** What the path of `Type::function` says of the parameters of the function's impl, and of its `Self`. */
    private fun ownerSubstitution(function: RtFunction, path: RtPath, context: RtResolveContext): RtSubstitution {
        val qualifier = RtLowering.qualifierType(path, context)
        return when (val owner = function.owner) {
            is RtImplItem -> {
                val self = RtLowering.lower(owner.selfType, context)
                val bindings = HashMap<PsiElement, RtTy>()
                if (qualifier != null) RtUnifier.unify(self, qualifier, bindings, RtLowering.generics(owner).toSet())
                RtSubstitution(bindings, self.substitute(RtSubstitution(bindings)))
            }
            is RtTraitItem -> {
                // `Default::default()` names the trait, and says nothing of the type.
                val self = qualifier?.takeUnless { it is RtTy.Bounded && it.isDyn && it.bounds.any { bound -> bound.trait == owner } }
                RtSubstitution(emptyMap(), self)
            }
            else -> RtSubstitution.EMPTY
        }
    }

    /** The result of a call of [function], where [base] already says what some of its parameters stand for. */
    private fun invoke(
        function: RtFunction,
        base: RtSubstitution,
        turbofish: PsiElement?,
        arguments: List<PsiElement>,
        context: RtResolveContext,
        awaited: Boolean,
    ): RtTy {
        if (function.isAsync && !awaited) return RtTy.Unknown
        val own = RtLowering.generics(function)
        val bindable = (own + RtLowering.generics(function.owner)).toSet<PsiElement>()
        val bindings = HashMap(base.types)
        val written = turbofish?.children.orEmpty().filter { RtElementTypes.TYPES.contains(it.node.elementType) }
        for ((parameter, type) in own.zip(written)) bindings[parameter] = RtLowering.lower(type, context)
        val result = RtLowering.result(function, context)
        // The arguments are asked only if the result needs what they decide.
        var needed = false
        result.visit { if (it is RtTy.Param && it.parameter in bindable && bindings[it.parameter]?.isComplete != true) needed = true }
        if (needed) {
            for ((parameter, argument) in function.valueParameters.zip(arguments)) {
                bind(RtLowering.lower(parameter.typeElement, context), typeOf(argument, context), bindings, bindable, function, context)
            }
        }
        val finished = result.map { part ->
            when (part) {
                is RtTy.Param -> bindings[part.parameter] ?: if (part.parameter in bindable) RtTy.Unknown else part
                is RtTy.SelfOf -> base.self ?: part
                else -> part
            }
        }
        return normalize(finished, function, context)
    }

    /**
     * Matches a parameter's type against an argument's. A bound of the parameter's type adds to that: for
     * `F: Fn(T) -> U` a closure's result is `U`, and for `I: Iterator<Item = T>` an iterator's items are `T`.
     */
    private fun bind(
        pattern: RtTy,
        actual: RtTy,
        bindings: MutableMap<PsiElement, RtTy>,
        bindable: Set<PsiElement>,
        place: PsiElement,
        context: RtResolveContext,
    ) {
        RtUnifier.unify(pattern, actual, bindings, bindable)
        if (!actual.isKnown) return
        val bounds = when (pattern) {
            is RtTy.Param -> RtLowering.boundsOf(pattern.parameter, context)
            is RtTy.Bounded -> pattern.bounds
            else -> return
        }
        for (bound in bounds) {
            if (actual is RtTy.Function && bound.trait.name in FN_TRAITS) {
                bound.arguments.firstOrNull()?.let { RtUnifier.unify(it, RtTy.Tuple(actual.parameters), bindings, bindable) }
            }
            for ((name, type) in bound.bindings) {
                val value = projection(RtTy.Projection(actual, bound.trait, name), place, context) ?: continue
                RtUnifier.unify(type, value, bindings, bindable)
            }
        }
    }

    private fun methodCall(expression: PsiElement, context: RtResolveContext, awaited: Boolean): RtTy {
        val member = methodOf(expression, context).firstOrNull() ?: return RtTy.Unknown
        val function = member.element as? RtFunction ?: return RtTy.Unknown
        val turbofish = expression.node.findChildByType(RtElementTypes.TYPE_ARGUMENT_LIST)?.psi
        return invoke(function, member.substitution, turbofish, arguments(expression), context, awaited)
    }

    private fun memberName(expression: PsiElement): String? =
        (expression.node.findChildByType(RtTokens.IDENTIFIER) ?: expression.node.findChildByType(RtTokens.INTEGER_LITERAL))
            ?.text?.removePrefix("r#")

    /** The methods that `value.name(..)` may call: those of the nearest type that has one of the name. */
    fun methodOf(expression: PsiElement, context: RtResolveContext = RtResolveContext()): List<RtMember> {
        val name = memberName(expression) ?: return emptyList()
        val receiver = typeOf(firstExpression(expression), context)
        return methods(receiver, name, expression, context)
    }

    /** The field that `value.name` names. */
    fun fieldOf(expression: PsiElement, context: RtResolveContext = RtResolveContext()): RtField? {
        val name = memberName(expression) ?: return null
        val receiver = typeOf(firstExpression(expression), context)
        return fields(receiver, expression, context).firstOrNull { it.name == name }
    }

    private fun index(expression: PsiElement, context: RtResolveContext): RtTy {
        val sides = expressions(expression)
        val position = typeOf(sides.getOrNull(1), context)
        val isRange = position is RtTy.Adt && position.item.name?.startsWith("Range") == true
        for (type in dereferences(typeOf(sides.getOrNull(0), context), expression, context)) {
            when (type) {
                is RtTy.Array -> return if (isRange) RtTy.Slice(type.element) else type.element
                is RtTy.Slice -> return if (isRange) type else type.element
                RtTy.STR -> return RtTy.STR
                else -> associatedType(type, "Index", "Output", expression, context)?.let { return it }
            }
        }
        return RtTy.Unknown
    }

    // Closures

    private fun lambda(expression: PsiElement, context: RtResolveContext): RtTy {
        val parameters = expression.node.findChildByType(RtElementTypes.VALUE_PARAMETER_LIST)?.psi
            ?.let { PsiTreeUtil.getChildrenOfTypeAsList(it, RtValueParameter::class.java) }.orEmpty()
        val expected by lazy { expectedInputs(expression, context) }
        val inputs = parameters.mapIndexed { index, parameter ->
            parameter.typeElement?.let { RtLowering.lower(it, context) } ?: expected.getOrNull(index) ?: RtTy.Unknown
        }
        val written = expression.node.findChildByType(RtElementTypes.RET_TYPE)
        val result = if (written != null) RtLowering.result(expression, context) else typeOf(expressions(expression).lastOrNull(), context)
        return RtTy.Function(inputs, result)
    }

    /**
     * What a closure is given, where it is an argument of a call: the inputs of the `Fn` bound of the
     * parameter that takes it.
     */
    private fun expectedInputs(lambda: PsiElement, context: RtResolveContext): List<RtTy> {
        val list = lambda.parent?.takeIf { it.node.elementType === RtElementTypes.VALUE_ARGUMENT_LIST } ?: return emptyList()
        val call = list.parent ?: return emptyList()
        val index = expressions(list).indexOf(lambda)
        val function: RtFunction
        val substitution: RtSubstitution
        when (call.node.elementType) {
            RtElementTypes.METHOD_CALL_EXPR -> {
                val member = methodOf(call, context).firstOrNull() ?: return emptyList()
                function = member.element as? RtFunction ?: return emptyList()
                substitution = member.substitution
            }
            RtElementTypes.CALL_EXPR -> {
                val callee = firstExpression(call)?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: return emptyList()
                val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return emptyList()
                function = RtPathResolver.resolve(path, context).firstOrNull() as? RtFunction ?: return emptyList()
                substitution = ownerSubstitution(function, path, context)
            }
            else -> return emptyList()
        }
        val parameter = function.valueParameters.getOrNull(index) ?: return emptyList()
        val inputs = when (val type = RtLowering.lower(parameter.typeElement, context)) {
            is RtTy.Function -> type.parameters
            is RtTy.Param -> fnInputs(RtLowering.boundsOf(type.parameter, context))
            is RtTy.Bounded -> fnInputs(type.bounds)
            else -> emptyList()
        }
        val bindable = (RtLowering.generics(function) + RtLowering.generics(function.owner)).toSet<PsiElement>()
        return inputs.map { input ->
            val known = input.map { part ->
                when (part) {
                    is RtTy.Param -> substitution.types[part.parameter] ?: if (part.parameter in bindable) RtTy.Unknown else part
                    is RtTy.SelfOf -> substitution.self ?: part
                    else -> part
                }
            }
            normalize(known, lambda, context)
        }
    }

    private fun fnInputs(bounds: List<RtTraitRef>): List<RtTy> =
        (bounds.firstOrNull { it.trait.name in FN_TRAITS }?.arguments?.firstOrNull() as? RtTy.Tuple)?.elements.orEmpty()

    // Variables

    /** How a part of a pattern binds: by value, or by a reference where the pattern met one. */
    private class Matched(val type: RtTy, val reference: Int) {
        /** The type inside any references, and how a variable below this place binds. */
        fun peeled(): Matched {
            var type = type
            var reference = reference
            while (type is RtTy.Ref) {
                reference = if (type.isMutable && reference != SHARED) MUTABLE else SHARED
                type = type.inner
            }
            return Matched(type, reference)
        }
    }

    private const val BY_VALUE = 0
    private const val SHARED = 1
    private const val MUTABLE = 2

    private val UNMATCHED = Matched(RtTy.Unknown, BY_VALUE)

    fun typeOfBinding(binding: RtBindingPat, context: RtResolveContext = RtResolveContext()): RtTy = cached(binding, context) {
        val matched = matchedBy(binding, context)
        val node = binding.node
        val type = when {
            node.findChildByType(RtTokens.REF) != null -> RtTy.Ref(matched.type, node.findChildByType(RtTokens.MUT) != null)
            matched.reference != BY_VALUE && matched.type.isKnown -> RtTy.Ref(matched.type, matched.reference == MUTABLE)
            else -> matched.type
        }
        settledByUses(binding, normalize(type, binding, context), context)
    }

    /** Where [pattern] is among the patterns of [parent], and how many there are and where a `..` is. */
    private fun element(elements: List<RtTy>, parent: PsiElement, pattern: PsiElement): RtTy {
        val patterns = parent.node.getChildren(RtElementTypes.PATTERNS)
        val index = patterns.indexOf(pattern.node)
        if (index < 0) return RtTy.Unknown
        val rest = patterns.indexOfFirst { it.elementType === RtElementTypes.REST_PAT }
        val position = if (rest in 0 until index) elements.size - (patterns.size - index) else index
        return elements.getOrNull(position) ?: RtTy.Unknown
    }

    /** The type of the value that a pattern is matched against. */
    private fun matchedBy(pattern: PsiElement, context: RtResolveContext): Matched {
        val parent = pattern.parent ?: return UNMATCHED
        // The pattern that a macro wrote meets what the macro's call meets.
        val call = (parent.containingFile as? RtFile)?.expandedFrom
        if (call != null && call.node.elementType === RtElementTypes.MACRO_PAT && parent.node.elementType === RtElementTypes.LET_STMT) {
            if (RtMacroExpansions.of(call)?.pattern === pattern) return matchedBy(call, context)
        }
        return when (parent.node.elementType) {
            RtElementTypes.VALUE_PARAMETER -> {
                val written = (parent as RtValueParameter).typeElement
                if (written != null) return Matched(RtLowering.lower(written, context), BY_VALUE)
                val list = parent.parent
                val lambda = list?.parent?.takeIf { it.node.elementType === RtElementTypes.LAMBDA_EXPR } ?: return UNMATCHED
                val index = PsiTreeUtil.getChildrenOfTypeAsList(list, RtValueParameter::class.java).indexOf(parent)
                Matched(expectedInputs(lambda, context).getOrNull(index) ?: RtTy.Unknown, BY_VALUE)
            }
            RtElementTypes.LET_STMT, RtElementTypes.LET_EXPR -> {
                val written = firstType(parent)
                Matched(if (written != null) RtLowering.lower(written, context) else typeOf(firstExpression(parent), context), BY_VALUE)
            }
            RtElementTypes.MATCH_ARM -> Matched(typeOf(parent.parent?.parent?.let(::firstExpression), context), BY_VALUE)
            RtElementTypes.FOR_EXPR -> Matched(itemOf(typeOf(firstExpression(parent), context), parent, context), BY_VALUE)
            RtElementTypes.OR_PAT, RtElementTypes.PAREN_PAT, RtElementTypes.BINDING_PAT -> matchedBy(parent, context)
            RtElementTypes.REF_PAT -> {
                val outer = matchedBy(parent, context)
                Matched((outer.type as? RtTy.Ref)?.inner ?: RtTy.Unknown, BY_VALUE)
            }
            RtElementTypes.TUPLE_PAT -> {
                val outer = matchedBy(parent, context).peeled()
                Matched((outer.type as? RtTy.Tuple)?.let { element(it.elements, parent, pattern) } ?: RtTy.Unknown, outer.reference)
            }
            RtElementTypes.SLICE_PAT -> {
                val outer = matchedBy(parent, context).peeled()
                val type = dereferences(outer.type, parent, context).firstNotNullOfOrNull {
                    when (it) {
                        is RtTy.Array -> it.element
                        is RtTy.Slice -> it.element
                        else -> null
                    }
                }
                Matched(type ?: RtTy.Unknown, outer.reference)
            }
            RtElementTypes.TUPLE_STRUCT_PAT -> {
                val outer = matchedBy(parent, context).peeled()
                val path = PsiTreeUtil.getChildOfType(parent, RtPath::class.java) ?: return UNMATCHED
                val owner = when (val target = RtPathResolver.resolve(path, context).firstOrNull()) {
                    is RtImplItem -> (RtLowering.lower(target.selfType, context) as? RtTy.Adt)?.item
                    else -> target
                } ?: return UNMATCHED
                val fields = tupleFields(owner)?.map { RtLowering.lower(it, context) } ?: return UNMATCHED
                Matched(element(fields, parent, pattern).substitute(substitutionOf(outer.type, owner)), outer.reference)
            }
            RtElementTypes.FIELD_PAT -> {
                val struct = parent.parent ?: return UNMATCHED
                val outer = matchedBy(struct, context).peeled()
                val field = ai.dev.tools.rattle.resolve.RtInference.fieldOfPattern(parent, context).firstOrNull() as? RtNamedField
                    ?: return UNMATCHED
                val owner = PsiTreeUtil.getParentOfType(field, RtStructItem::class.java, RtEnumItem::class.java) ?: return UNMATCHED
                Matched(RtLowering.lower(field.typeElement, context).substitute(substitutionOf(outer.type, owner)), outer.reference)
            }
            else -> UNMATCHED
        }
    }

    /** What the parameters of a struct or of a variant's enum stand for in the type that a pattern meets. */
    private fun substitutionOf(type: RtTy, owner: PsiElement): RtSubstitution {
        val item = (owner as? RtEnumVariant)?.enum ?: owner
        if (type is RtTy.Adt && type.item == item) return RtLowering.substitutionOf(type)
        // The value's type is unknown, so the parameters are too.
        return RtSubstitution(RtLowering.generics(item).associateWith { RtTy.Unknown })
    }

    /** What a `for` loop over a value of [type] takes each time. */
    fun itemOf(type: RtTy, place: PsiElement, context: RtResolveContext): RtTy {
        if (type is RtTy.Ref) {
            for (inner in dereferences(type.inner, place, context)) {
                when (inner) {
                    is RtTy.Array -> return RtTy.Ref(inner.element, type.isMutable)
                    is RtTy.Slice -> return RtTy.Ref(inner.element, type.isMutable)
                    else -> {}
                }
            }
        }
        if (type is RtTy.Array) return type.element
        if (type is RtTy.Adt && type.item.name?.startsWith("Range") == true) type.arguments.firstOrNull()?.let { return it }
        return projection(RtTy.Projection(type, null, "Item"), place, context) ?: RtTy.Unknown
    }

    // Members

    /** The items of an impl or a trait that a type has, with what the parameters there stand for. */
    private class Scope(val items: List<PsiElement>, val substitution: RtSubstitution, val owner: PsiElement, val isInherent: Boolean)

    private fun scopes(type: RtTy, place: PsiElement, context: RtResolveContext): List<Scope> =
        context.guarded("scopes" to type, emptyList()) {
            when (type) {
                is RtTy.Adt -> {
                    val impls = ofImpls(RtImpls.of(type.item, context), type, context)
                    impls + derived(type, impls, context)
                }
                is RtTy.Projection -> associatedBounds(type, context).flatMap { ofTrait(it, type, context) }
                RtTy.STR -> ofLang("ref_str", emptyList(), place, context) + ofImpls(primitiveImpls(place, "str"), type, context)
                is RtTy.Primitive -> ofImpls(primitiveImpls(place, type.name), type, context)
                RtTy.Integer -> scopes(RtTy.Primitive("i32"), place, context)
                RtTy.Float -> scopes(RtTy.Primitive("f64"), place, context)
                is RtTy.Slice -> ofLang("ref_slice", listOf(type.element), place, context) + ofLang("mut_slice", listOf(type.element), place, context)
                is RtTy.Param -> RtLowering.boundsOf(type.parameter, context).flatMap { ofTrait(it, type, context) }
                is RtTy.SelfOf -> ofTrait(RtTraitRef(type.trait, RtLowering.generics(type.trait).map { RtTy.Param(it) }), type, context)
                is RtTy.Bounded -> type.bounds.flatMap { ofTrait(it, type, context) }
                else -> emptyList()
            }
        }

    /** The traits that `#[derive(..)]` gives a type, which no impl in the code states. */
    private fun derived(type: RtTy.Adt, impls: List<Scope>, context: RtResolveContext): List<Scope> {
        val item = type.item as? RtItem ?: return emptyList()
        val found = ArrayList<Scope>()
        for (attribute in item.attributes) {
            if (attribute.attributeName != "derive" && attribute.attributeName != "derive_where") continue
            for (path in PsiTreeUtil.findChildrenOfType(attribute.meta?.let { (it as? RtMeta)?.arguments }, RtPath::class.java)) {
                if (path.parent is RtPath) continue
                val trait = RtPathResolver.resolve(path, context).filterIsInstance<RtTraitItem>().firstOrNull() ?: continue
                if (impls.any { it.owner == trait } || found.any { it.owner == trait }) continue
                found += ofTrait(RtTraitRef(trait, RtLowering.generics(trait).map { RtTy.Unknown }), type, context)
            }
        }
        return found
    }

    /** The bounds that a trait gives its associated type, as in `type IntoIter: Iterator<Item = Self::Item>`. */
    private fun associatedBounds(type: RtTy.Projection, context: RtResolveContext): List<RtTraitRef> {
        val alias = type.trait?.members?.allItems.orEmpty().firstOrNull { it is RtTypeAlias && it.name == type.name } ?: return emptyList()
        val self = RtSubstitution(emptyMap(), type.base)
        return RtLowering.bounds(alias.node.findChildByType(RtElementTypes.BOUNDS)?.psi, context).map { bound ->
            bound.copy(arguments = bound.arguments.map { it.substitute(self) }, bindings = bound.bindings.mapValues { it.value.substitute(self) })
        }
    }

    private fun ofLang(name: String, arguments: List<RtTy>, place: PsiElement, context: RtResolveContext): List<Scope> {
        val item = RtLang.item(place.project, name) ?: return emptyList()
        val parameters = RtLowering.generics(item)
        return scopes(RtTy.Adt(item, parameters.mapIndexed { index, _ -> arguments.getOrNull(index) ?: RtTy.Unknown }), place, context)
    }

    /** The impls for a type with no declaration, such as `impl u8 { .. }`. */
    private fun primitiveImpls(place: PsiElement, name: String): List<RtImplItem> {
        val project = place.project
        val manager = PsiManager.getInstance(project)
        val files = LinkedHashSet<RtFile>()
        files += RtImpls.ownFiles(place)
        RtNamesIndex.files(project, RtNamesIndex.IMPL + name).sortedBy { it.path }.mapNotNullTo(files) { manager.findFile(it) as? RtFile }
        return files.flatMap { RtImpls.inFile(it)[name].orEmpty() }
    }

    private fun ofImpls(impls: List<RtImplItem>, type: RtTy, context: RtResolveContext): List<Scope> {
        val found = ArrayList<Scope>()
        for (impl in impls) {
            val self = RtLowering.lower(impl.selfType, context)
            val sameHead = when (type) {
                is RtTy.Adt -> self is RtTy.Adt && self.item == type.item
                else -> self == type
            }
            if (!sameHead) continue
            val bindings = HashMap<PsiElement, RtTy>()
            if (!RtUnifier.unify(self, type, bindings, RtLowering.generics(impl).toSet())) continue
            val substitution = RtSubstitution(bindings, type)
            val own = impl.members?.allItems.orEmpty()
            found += Scope(own, substitution, impl, impl.traitRef == null)
            val trait = impl.traitRef?.let { RtLowering.traitRef(it, context) } ?: continue
            val names = own.mapNotNull { (it as? RtNamedElement)?.name }.toSet()
            val inherited = trait.trait.members?.allItems.orEmpty().filter { (it as? RtNamedElement)?.name !in names }
            val arguments = trait.arguments.map { it.substitute(substitution) }
            found += Scope(inherited, RtSubstitution(RtLowering.generics(trait.trait).zip(arguments).toMap(), type), trait.trait, false)
        }
        return found.sortedByDescending { it.isInherent }
    }

    /** A trait's own items, and those of the traits that it asks for. */
    private fun ofTrait(reference: RtTraitRef, self: RtTy, context: RtResolveContext): List<Scope> =
        context.guarded("trait" to reference.trait, emptyList()) {
            val substitution = RtSubstitution(RtLowering.generics(reference.trait).zip(reference.arguments).toMap(), self)
            val found = ArrayList<Scope>()
            found += Scope(reference.trait.members?.allItems.orEmpty(), substitution, reference.trait, false)
            for (above in RtLowering.supertraits(reference.trait, context)) {
                found += ofTrait(above.copy(arguments = above.arguments.map { it.substitute(substitution) }), self, context)
            }
            found
        }

    /** A type, then what it dereferences to, and so on: a method of any of them can be called on the first. */
    fun dereferences(type: RtTy, place: PsiElement, context: RtResolveContext): List<RtTy> {
        val chain = ArrayList<RtTy>()
        var current: RtTy? = type
        while (current != null && current.isKnown && chain.size < 8 && current !in chain) {
            chain += current
            current = dereferenced(current, place, context).takeIf { it.isKnown }
        }
        return chain
    }

    /** The type of `*value`. */
    private fun dereferenced(type: RtTy, place: PsiElement, context: RtResolveContext): RtTy = when (type) {
        is RtTy.Ref -> type.inner
        is RtTy.Pointer -> type.inner
        is RtTy.Array -> RtTy.Slice(type.element)
        is RtTy.Adt ->
            // `&mut [T]` is a struct of the library, and has what `&[T]` has.
            type.takeIf { it.item == RtLang.item(place.project, "mut_slice") }?.arguments?.firstOrNull()?.let { RtTy.Slice(it) }
                ?: associatedType(type, "Deref", "Target", place, context)
                ?: associatedType(type, "DerefSlice", "Elem", place, context)?.let { RtTy.Slice(it) }
                ?: if (scopes(type, place, context).any { (it.owner as? RtImplItem)?.traitPath?.referenceName == "DerefStr" }) RtTy.STR else RtTy.Unknown
        else -> RtTy.Unknown
    }

    /** What an impl of [type] says an associated type is. */
    private fun associatedType(type: RtTy, trait: String?, name: String, place: PsiElement, context: RtResolveContext): RtTy? {
        for (scope in scopes(type, place, context)) {
            val impl = scope.owner as? RtImplItem ?: continue
            if (trait != null && impl.traitPath?.referenceName != trait) continue
            val alias = scope.items.firstOrNull { it is RtTypeAlias && it.name == name } as? RtTypeAlias ?: continue
            val written = alias.typeElement ?: continue
            return normalize(RtLowering.lower(written, context).substitute(scope.substitution), place, context)
        }
        return null
    }

    /** The associated type that a projection names, where a bound or an impl decides it. */
    private fun projection(projection: RtTy.Projection, place: PsiElement, context: RtResolveContext): RtTy? {
        val base = projection.base
        val name = projection.name
        return context.guarded(Triple("projection", base, name), null) {
            when (base) {
                is RtTy.Function -> if (name == "Output") base.result else null
                is RtTy.Param -> bound(RtLowering.boundsOf(base.parameter, context), projection, context)
                is RtTy.Bounded -> bound(base.bounds, projection, context)
                is RtTy.Projection -> bound(associatedBounds(base, context), projection, context)
                is RtTy.SelfOf, RtTy.Unknown -> null
                else -> associatedType(base, projection.trait?.name, name, place, context)
                    // `for x in v` asks `IntoIterator` of what may only be an `Iterator`.
                    ?: if (projection.trait == null && name == "Item") associatedType(base, "Iterator", name, place, context) else null
            }
        }
    }

    private fun bound(bounds: List<RtTraitRef>, projection: RtTy.Projection, context: RtResolveContext): RtTy? {
        val trait = projection.trait
        bounds.firstOrNull { (trait == null || it.trait == trait) && projection.name in it.bindings }?.let { return it.bindings[projection.name] }
        // `I: DoubleEndedIterator<Item = u8>` binds the `Item` of the trait above it.
        return bounds.firstNotNullOfOrNull { it.bindings[projection.name] }
            ?: bounds.firstNotNullOfOrNull { above ->
                context.guarded("above" to above.trait, null) { bound(RtLowering.supertraits(above.trait, context), projection, context) }
            }
    }

    /** The same type, with each associated type that is decided replaced by what it is. */
    fun normalize(type: RtTy, place: PsiElement, context: RtResolveContext): RtTy {
        var hasProjection = false
        type.visit { if (it is RtTy.Projection) hasProjection = true }
        if (!hasProjection) return type
        return type.map { part -> if (part is RtTy.Projection) projection(part, place, context) ?: part else part }
    }

    /**
     * The methods and associated functions of a type and of what it dereferences to, the nearest first. With
     * a [name], those of the first type that has one of that name.
     */
    fun methods(receiver: RtTy, name: String?, place: PsiElement, context: RtResolveContext = RtResolveContext()): List<RtMember> {
        val all = ArrayList<RtMember>()
        for (type in dereferences(receiver, place, context)) {
            val found = scopes(type, place, context).flatMap { scope ->
                scope.items.filterIsInstance<RtFunction>().filter { name == null || it.name == name }
                    .map { RtMember(it, scope.substitution, scope.owner) }
            }
            if (name == null) {
                all += found
                continue
            }
            val callable = found.filter { (it.element as RtFunction).isMethod }
            if (callable.isNotEmpty()) return callable
            if (found.isNotEmpty() && all.isEmpty()) all += found
        }
        return all
    }

    /** The fields of a type and of what it dereferences to, the nearest first. */
    fun fields(receiver: RtTy, place: PsiElement, context: RtResolveContext = RtResolveContext()): List<RtField> {
        val found = ArrayList<RtField>()
        for (type in dereferences(receiver, place, context)) {
            when (type) {
                is RtTy.Tuple -> type.elements.forEachIndexed { index, element -> found += RtField(index.toString(), null, element) }
                is RtTy.Adt -> {
                    val struct = type.item as? RtStructItem ?: continue
                    val substitution = RtLowering.substitutionOf(type)
                    for (field in struct.namedFields) {
                        if (field !is RtNamedField) continue
                        val name = field.name ?: continue
                        found += RtField(name, field, normalize(RtLowering.lower(field.typeElement, context).substitute(substitution), place, context))
                    }
                    tupleFields(struct)?.forEachIndexed { index, written ->
                        found += RtField(index.toString(), null, normalize(RtLowering.lower(written, context).substitute(substitution), place, context))
                    }
                }
                else -> {}
            }
        }
        return found
    }

    /** The struct, enum, trait or parameter that a type is, inside any references. */
    fun declarationOf(type: RtTy): PsiElement? = when (type) {
        is RtTy.Adt -> type.item
        is RtTy.Param -> type.parameter
        is RtTy.SelfOf -> type.trait
        is RtTy.Bounded -> type.bounds.firstOrNull()?.trait
        is RtTy.Ref -> declarationOf(type.inner)
        is RtTy.Pointer -> declarationOf(type.inner)
        else -> null
    }
}
