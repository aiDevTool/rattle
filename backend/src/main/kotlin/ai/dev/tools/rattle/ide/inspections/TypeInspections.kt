package ai.dev.tools.rattle.ide.inspections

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
                    counts[0] to "method '${methods[0].name}'"
                } else {
                    val callee = firstExpression(element)?.takeIf { it.node.elementType === RtElementTypes.PATH_EXPR } ?: return
                    val path = PsiTreeUtil.getChildOfType(callee, RtPath::class.java) ?: return
                    val targets = RtPathResolver.resolve(path, context)
                    if (targets.size != 1) return
                    when (val target = targets[0]) {
                        is RtFunction -> {
                            if (isOpen(target)) return
                            target.valueParameters.size + (if (target.isMethod) 1 else 0) to "function '${target.name}'"
                        }
                        is RtStructItem -> (fields(target) ?: return) to "struct '${target.name}'"
                        is RtEnumVariant -> (fields(target) ?: return) to "variant '${target.name}'"
                        else -> return
                    }
                }
                if (taken == given) return
                val arguments = if (taken == 1) "1 argument" else "$taken arguments"
                val are = if (given == 1) "1 is given" else "$given are given"
                holder.registerProblem(list.psi, "The $what takes $arguments, and $are")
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
                val owner = if (struct != null) "The struct '${struct.name}'" else "The tuple '${last.render()}'"
                holder.registerProblem(name.psi, "$owner has no field '${name.text}'")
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
                if (uses.count(name) > 1 || uses.isInText(name)) return
                if (!element.isDeclaration) return
                val type = RtTyping.typeOfBinding(element) as? RtTy.Adt ?: return
                if (!isLinear(type.item)) return
                holder.registerProblem(
                    identifier,
                    "The value of '$name' is never used up: its type '${type.item.name}' is linear, since it has no 'Drop'",
                )
            }
        }
    }

    private fun isLinear(item: RtNamedElement): Boolean {
        if (item !is RtStructItem && item !is RtEnumItem) return false
        if (item.containingFile !is RtFile || isInMacro(item)) return false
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

    private companion object {
        val WORD = Regex("[A-Za-z_][A-Za-z_0-9]*")
        val DROPPING = setOf("Drop", "Copy")
        val KNOWN_ATTRIBUTES = setOf("derive", "derive_where", "total", "partial", "never_panics", "doc", "must_use", "repr", "allow", "cfg")
    }
}
