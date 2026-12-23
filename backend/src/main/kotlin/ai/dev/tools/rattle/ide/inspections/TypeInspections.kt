package ai.dev.tools.rattle.ide.inspections

import ai.dev.tools.rattle.ide.RattleBundle
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtMeta
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.resolve.RtImpls
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import ai.dev.tools.rattle.types.RtTy
import ai.dev.tools.rattle.types.RtTyping
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.util.PsiTreeUtil

private fun firstExpression(element: PsiElement): PsiElement? = element.node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.psi

private fun isInMacro(element: PsiElement): Boolean = PsiTreeUtil.findFirstParent(element) {
    val type = it.node?.elementType
    type === RtElementTypes.TOKEN_TREE || type === RtElementTypes.MACRO_RULES || type === RtElementTypes.MACRO_ARGUMENTS
} != null

/** A call that gives a function more or fewer arguments than it takes. */
class RattleArgumentCountInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                val type = element.node?.elementType
                if (type !== RtElementTypes.CALL_EXPR && type !== RtElementTypes.METHOD_CALL_EXPR) return
                val list = element.node.findChildByType(RtElementTypes.VALUE_ARGUMENT_LIST) ?: return
                if (list.findChildByType(RtTokens.RPAREN) == null || isInMacro(element)) return
                val given = list.getChildren(RtElementTypes.EXPRESSIONS).size
                val context = RtResolveContext()
                val (taken, what) = if (type === RtElementTypes.METHOD_CALL_EXPR) {
                    val methods = RtTyping.methodOf(element, context).mapNotNull { it.element as? RtFunction }.filter { it.isMethod }
                    if (methods.isEmpty() || methods.any(::isOpen)) return
                    val counts = methods.map { it.valueParameters.size }.distinct()
                    // Two traits may each have a method of the name, and the plugin can't choose between them.
                    if (counts.size != 1) return
                    counts[0] to RattleBundle.message("type.inspections.method", methods[0].name)
                } else {
                    val callee = firstExpression(element)?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: return
                    val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return
                    val targets = RtPathResolver.resolve(path, context)
                    if (targets.size != 1) return
                    when (val target = targets[0]) {
                        is RtFunction -> {
                            if (isOpen(target)) return
                            target.valueParameters.size + (if (target.isMethod) 1 else 0) to RattleBundle.message("type.inspections.function", target.name)
                        }
                        is RtStructItem -> (fields(target) ?: return) to RattleBundle.message("type.inspections.struct", target.name)
                        is RtEnumVariant -> (fields(target) ?: return) to RattleBundle.message("type.inspections.variant", target.name)
                        else -> return
                    }
                }
                if (taken == given) return
                val arguments = if (taken == 1) RattleBundle.message("type.inspections.1.argument") else RattleBundle.message("type.inspections.arguments", taken)
                val are = if (given == 1) RattleBundle.message("type.inspections.1.is.given") else RattleBundle.message("type.inspections.are.given", given)
                holder.registerProblem(list.psi, RattleBundle.message("type.inspections.the.takes.and", what, arguments, are))
            }
        }
    }

    /** Whether a function may take more than it names, as a foreign one with `...` does. */
    private fun isOpen(function: RtFunction): Boolean {
        val list = function.parameterList ?: return true
        return list.text.contains("...") || isInMacro(function)
    }

    private fun fields(owner: PsiElement): Int? =
        owner.node.findChildByType(RtElementTypes.TUPLE_FIELDS)?.getChildren(null)?.count { it.elementType === RtElementTypes.TUPLE_FIELD }
}

/** `value.name` where the value's struct has no field of that name. */
class RattleUnknownFieldInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element.node?.elementType !== RtElementTypes.FIELD_EXPR || isInMacro(element)) return
                val name = element.node.findChildByType(RtTokens.IDENTIFIER) ?: element.node.findChildByType(RtTokens.INTEGER_LITERAL) ?: return
                val context = RtResolveContext()
                val receiver = RtTyping.typeOf(firstExpression(element), context)
                val types = RtTyping.dereferences(receiver, element, context)
                // Only a struct or a tuple whose every part is known can be said to lack a field.
                val last = types.lastOrNull() ?: return
                val struct = when (last) {
                    is RtTy.Adt -> (last.item as? RtStructItem)?.takeIf { !isInMacro(it) } ?: return
                    is RtTy.Tuple -> null
                    else -> return
                }
                if (types.any { it is RtTy.Param || it is RtTy.Projection || it is RtTy.Bounded }) return
                if (RtTyping.fields(receiver, element, context).any { it.name == name.text.removePrefix("r#") }) return
                val owner = if (struct != null) RattleBundle.message("type.inspections.the.struct", struct.name) else RattleBundle.message("type.inspections.the.tuple", last.render())
                holder.registerProblem(name.psi, RattleBundle.message("type.inspections.has.no.field", owner, name.text))
            }
        }
    }
}

/**
 * A variable of a linear type that nothing uses. A type with no `Drop` and no `Copy` is linear: its value
 * has to be used up, and may not just go out of scope.
 */
class RattleLinearValueInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RtFile) return PsiElementVisitor.EMPTY_VISITOR
        val words = HashMap<PsiElement, Words>()
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is RtBindingPat) return
                val name = element.name ?: return
                val identifier = element.nameIdentifier ?: return
                // `ref x` only borrows.
                if (name == "self" || element.node.findChildByType(RtTokens.REF) != null) return
                val function = PsiTreeUtil.getParentOfType(element, RtFunction::class.java) ?: return
                if (function.block == null || isInMacro(element)) return
                val uses = words.getOrPut(function) { Words(function) }
                if (uses.isInText(name)) return
                if (!element.isDeclaration) return
                val isNamedOnce = uses.count(name) <= 1
                // Where the value lives: the rest of its block, or the function's body.
                val scope = if (isNamedOnce) emptyList() else scopeOf(element, function) ?: return
                val type = RtTyping.typeOfBinding(element) as? RtTy.Adt ?: return
                if (!isLinear(type.item)) return
                if (isNamedOnce) {
                    holder.registerProblem(
                        identifier,
                        RattleBundle.message("type.inspections.the.value.of.is.never.used.up", name, type.item.name),
                    )
                } else if (RattleLinearFlow(element, name).leavesIt(scope)) {
                    holder.registerProblem(
                        identifier,
                        RattleBundle.message("type.inspections.the.value.of.is.not.used.up", name, type.item.name),
                    )
                }
            }
        }
    }

    /** The code that runs while the variable holds its value, for a parameter and for the variable of a plain `let`. */
    private fun scopeOf(binding: RtBindingPat, function: RtFunction): List<PsiElement>? {
        val parent = binding.parent ?: return null
        return when (parent.node.elementType) {
            RtElementTypes.VALUE_PARAMETER -> if (parent.parent?.parent === function) listOfNotNull(function.block) else null
            RtElementTypes.LET_STMT -> {
                if (parent.parent?.node?.elementType !== RtElementTypes.BLOCK) return null
                generateSequence(parent.nextSibling) { it.nextSibling }.filter { it.node.elementType !== com.intellij.psi.TokenType.WHITE_SPACE }.toList()
            }
            else -> null
        }
    }

    private fun isLinear(item: RtNamedElement): Boolean {
        if (item !is RtStructItem && item !is RtEnumItem) return false
        if (item.containingFile !is RtFile || isInMacro(item)) return false
        if (isInRustDialect(item)) return false
        for (attribute in (item as RtItem).attributes) {
            val meta = attribute.meta as? RtMeta ?: continue
            // Any attribute that the plugin doesn't know may write the impl.
            val name = meta.metaName ?: return false
            if (name !in KNOWN_ATTRIBUTES) return false
            if (name == "derive" || name == "derive_where") {
                val derived = WORD.findAll(meta.arguments?.text.orEmpty()).map { it.value }
                if (derived.any { it == "Drop" || it == "Copy" }) return false
            }
        }
        return RtImpls.of(item, RtResolveContext()).none { it.traitPath?.referenceName in DROPPING }
    }

    /**
     * In a module with `#![dialect(Rust)]`, every type that it declares can be dropped. The modules below
     * such a module are in that dialect too.
     */
    private fun isInRustDialect(item: PsiElement): Boolean {
        var module = ai.dev.tools.rattle.resolve.RtModules.containing(item)
        var depth = 0
        while (module != null && depth++ < 64) {
            val holder = ai.dev.tools.rattle.resolve.RtModules.items(module) as? PsiElement
            val attributes = PsiTreeUtil.getChildrenOfTypeAsList(holder, ai.dev.tools.rattle.psi.RtAttribute::class.java)
            if (attributes.any { it.isInner && it.attributeName == "dialect" }) return true
            module = ai.dev.tools.rattle.resolve.RtModules.parent(module)
        }
        return false
    }

    private companion object {
        val WORD = Regex("[A-Za-z_][A-Za-z_0-9]*")
        val DROPPING = setOf("Drop", "Copy")
        val KNOWN_ATTRIBUTES = setOf("derive", "derive_where", "total", "partial", "never_panics", "doc", "must_use", "repr", "allow", "cfg")
    }
}

/**
 * Whether a variable's value may be left when its scope ends. It goes by the shape of the code: a value is
 * used up where its name stands, unless it is only borrowed there; an `if` uses it up if both branches do,
 * and a `match` if every arm does. Where that can't be told, as in a loop, a closure or a macro's tokens,
 * nothing is said. A path that leaves the function or the loop is not looked at.
 */
private class RattleLinearFlow(val binding: RtBindingPat, val name: String) {
    private var isUnknown = false
    private var seen = 0

    fun leavesIt(scope: List<PsiElement>): Boolean {
        var isUsedUp = false
        var named = 0
        for (element in scope) {
            named += com.intellij.psi.SyntaxTraverser.astTraverser(element.node)
                .count { it.firstChildNode == null && it.elementType === RtTokens.IDENTIFIER && it.text == name }
            if (usesUp(element)) isUsedUp = true
        }
        // A name that was not understood, as one in a struct's short field or a variable that hides this one.
        return !isUsedUp && !isUnknown && seen == named
    }

    private fun children(element: PsiElement): List<PsiElement> =
        generateSequence(element.firstChild) { it.nextSibling }.filter { it.firstChild != null || it.node.elementType === RtElementTypes.PATH_EXPR }.toList()

    private fun mentions(element: PsiElement): Boolean = element.textContains(name[0]) && com.intellij.psi.SyntaxTraverser.astTraverser(element.node)
        .any { it.firstChildNode == null && it.elementType === RtTokens.IDENTIFIER && it.text == name }

    private fun anyChild(element: PsiElement): Boolean {
        var found = false
        for (child in children(element)) if (usesUp(child)) found = true
        return found
    }

    /** Whether the value is surely gone once the element has run, or the element never ends. */
    private fun usesUp(element: PsiElement): Boolean {
        val node = element.node
        when (node.elementType) {
            RtElementTypes.PATH_EXPR -> {
                val path = PsiTreeUtil.getChildOfType(element, RtPath::class.java) ?: return false
                if (path.qualifier != null || path.referenceName != name) return false
                if (RtPathResolver.resolve(path).none { it === binding }) return false
                seen++
                return isMoved(element)
            }
            RtElementTypes.TOKEN_TREE, RtElementTypes.ANTT_BLOCK, RtElementTypes.LAMBDA_EXPR, RtElementTypes.MACRO_RULES -> {
                if (mentions(element)) isUnknown = true
                return false
            }
            RtElementTypes.WHILE_EXPR, RtElementTypes.LOOP_EXPR, RtElementTypes.FOR_EXPR -> {
                // The body may run many times, or never. What the loop is over is run once.
                var found = false
                for (child in children(element)) {
                    if (child.node.elementType === RtElementTypes.BLOCK) {
                        if (mentions(child)) isUnknown = true
                    } else if (usesUp(child)) {
                        found = true
                    }
                }
                return found
            }
            RtElementTypes.IF_EXPR -> {
                var condition = false
                var then: Boolean? = null
                var otherwise = false
                for (child in children(element)) {
                    when (child.node.elementType) {
                        RtElementTypes.BLOCK -> then = usesUp(child)
                        RtElementTypes.ELSE_BRANCH -> otherwise = anyChild(child)
                        else -> if (usesUp(child)) condition = true
                    }
                }
                return condition || (then == true && otherwise)
            }
            RtElementTypes.MATCH_EXPR -> {
                var matched = false
                var arms = 0
                var used = 0
                for (child in children(element)) {
                    if (child.node.elementType === RtElementTypes.MATCH_BODY) {
                        for (arm in children(child)) {
                            if (arm.node.elementType !== RtElementTypes.MATCH_ARM) continue
                            arms++
                            if (anyChild(arm)) used++
                        }
                    } else if (usesUp(child)) {
                        matched = true
                    }
                }
                return matched || (arms > 0 && used == arms)
            }
            RtElementTypes.BINARY_EXPR -> {
                val isLazy = node.findChildByType(RtTokens.AND_AND) != null || node.findChildByType(RtTokens.OR_OR) != null
                val sides = children(element)
                val results = sides.map(::usesUp)
                // The right side of `&&` and of `||` may not run.
                return if (isLazy) results.firstOrNull() == true else results.any { it }
            }
            RtElementTypes.LET_ELSE -> {
                anyChild(element)
                return false
            }
            RtElementTypes.RETURN_EXPR, RtElementTypes.BREAK_EXPR, RtElementTypes.CONTINUE_EXPR -> {
                anyChild(element)
                return true
            }
            RtElementTypes.MACRO_EXPR, RtElementTypes.MACRO_CALL -> {
                val called = PsiTreeUtil.getChildOfType(element, RtPath::class.java)?.referenceName
                val found = anyChild(element)
                return found || called in NEVER_END
            }
            else -> {
                if (RtElementTypes.ITEMS.contains(node.elementType)) {
                    if (mentions(element)) isUnknown = true
                    return false
                }
                return anyChild(element)
            }
        }
    }

    /** Whether the name's place takes the value, and doesn't only borrow it. */
    private fun isMoved(expression: PsiElement): Boolean {
        var place = expression
        var parent = place.parent ?: return true
        // `(x)`, and `x.field` or `x[i]`, which is a part of the value.
        while (true) {
            val type = parent.node.elementType
            val isPart = (type === RtElementTypes.FIELD_EXPR || type === RtElementTypes.INDEX_EXPR) && parent.firstChild === place
            if (type !== RtElementTypes.PAREN_EXPR && !isPart) break
            place = parent
            parent = place.parent ?: return true
        }
        return when (parent.node.elementType) {
            RtElementTypes.REF_EXPR -> false
            RtElementTypes.METHOD_CALL_EXPR -> {
                if (parent.firstChild !== place) return true
                val methods = RtTyping.methodOf(parent).mapNotNull { it.element as? RtFunction }
                // A method that is not found may take the value.
                methods.isEmpty() || methods.any { (it.selfParameter as? ai.dev.tools.rattle.psi.RtSelfParameter)?.isReference != true }
            }
            else -> true
        }
    }

    private companion object {
        val NEVER_END = setOf("panic", "unreachable", "todo", "unimplemented")
    }
}
