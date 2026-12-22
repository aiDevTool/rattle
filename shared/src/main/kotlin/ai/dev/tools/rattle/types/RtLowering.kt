package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.macros.RtMacroExpansions
import ai.dev.tools.rattle.psi.RtConstParameter
import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtMembers
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtPath
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtTypeParameter
import ai.dev.tools.rattle.resolve.RtPathResolver
import ai.dev.tools.rattle.resolve.RtResolveContext
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/** From a type as it is written to the [RtTy] that it means. */
object RtLowering {
    private fun types(element: PsiElement): List<PsiElement> = element.node.getChildren(RtElementTypes.TYPES).map { it.psi }

    private fun firstType(element: PsiElement?): PsiElement? = element?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.psi

    /** The parameters of an item that an argument is given for by its place: those for types and constants. */
    fun generics(owner: PsiElement?): List<RtNamedElement> {
        val list = owner?.node?.findChildByType(RtElementTypes.TYPE_PARAMETER_LIST)?.psi ?: return emptyList()
        return PsiTreeUtil.getChildrenOfTypeAsList(list, RtNamedElement::class.java).filter { it is RtTypeParameter || it is RtConstParameter }
    }

    /** The type of an item as it is named inside itself: `Stack<T>` for `struct Stack<T>`. */
    fun identity(item: RtNamedElement): RtTy.Adt = RtTy.Adt(item, generics(item).map { RtTy.Param(it) })

    /** What each parameter of an item stands for in a type made of that item. */
    fun substitutionOf(type: RtTy.Adt): RtSubstitution {
        val parameters = generics(type.item)
        return RtSubstitution(parameters.zip(type.arguments).toMap(), type)
    }

    fun lower(type: PsiElement?, context: RtResolveContext): RtTy {
        type ?: return RtTy.Unknown
        return context.guarded("lower" to type, RtTy.Unknown) { compute(type, context) }
    }

    private fun compute(type: PsiElement, context: RtResolveContext): RtTy {
        val node = type.node
        return when (node.elementType) {
            RtElementTypes.PATH_TYPE -> PsiTreeUtil.getChildOfType(type, RtPath::class.java)?.let { ofPath(it, context) } ?: RtTy.Unknown
            RtElementTypes.REF_TYPE -> RtTy.Ref(
                lower(firstType(type), context),
                isMutable = node.findChildByType(RtTokens.MUT) != null,
                isPinned = node.findChildByType(RtTokens.PIN) != null,
            )
            RtElementTypes.POINTER_TYPE -> RtTy.Pointer(lower(firstType(type), context), node.findChildByType(RtTokens.MUT) != null)
            RtElementTypes.TUPLE_TYPE -> RtTy.Tuple(types(type).map { lower(it, context) })
            RtElementTypes.PAREN_TYPE -> lower(firstType(type), context)
            RtElementTypes.MACRO_TYPE -> lower(RtMacroExpansions.of(type)?.type, context)
            RtElementTypes.ARRAY_TYPE ->
                RtTy.Array(lower(firstType(type), context), node.getChildren(RtElementTypes.EXPRESSIONS).firstOrNull()?.text)
            RtElementTypes.SLICE_TYPE -> RtTy.Slice(lower(firstType(type), context))
            RtElementTypes.NEVER_TYPE -> RtTy.Never
            RtElementTypes.DYN_TYPE -> RtTy.Bounded(bounds(node.findChildByType(RtElementTypes.BOUNDS)?.psi, context), isDyn = true)
            RtElementTypes.IMPL_TRAIT_TYPE -> RtTy.Bounded(bounds(node.findChildByType(RtElementTypes.BOUNDS)?.psi, context), isDyn = false)
            RtElementTypes.FN_POINTER_TYPE -> {
                val inputs = node.findChildByType(RtElementTypes.VALUE_PARAMETER_LIST)?.psi?.children.orEmpty()
                    .filter { it.node.elementType === RtElementTypes.VALUE_PARAMETER }
                    .map { lower(firstType(it), context) }
                RtTy.Function(inputs, result(type, context))
            }
            else -> RtTy.Unknown
        }
    }

    /** The type after `->` in [owner], or `()`. */
    fun result(owner: PsiElement, context: RtResolveContext): RtTy {
        val written = owner.node.findChildByType(RtElementTypes.RET_TYPE)?.psi ?: return RtTy.UNIT
        return lower(firstType(written), context)
    }

    /** The traits of `A + B`. */
    fun bounds(bounds: PsiElement?, context: RtResolveContext): List<RtTraitRef> {
        bounds ?: return emptyList()
        return bounds.children.mapNotNull { bound ->
            bound.node.findChildByType(RtElementTypes.TRAIT_REF)?.psi?.let { traitRef(it, context) }
        }
    }

    /** The trait that an impl is of or that a bound names, with its arguments. */
    fun traitRef(reference: PsiElement, context: RtResolveContext): RtTraitRef? {
        val path = PsiTreeUtil.getChildOfType(reference, RtPath::class.java) ?: return null
        val trait = RtPathResolver.resolve(path, context).filterIsInstance<RtTraitItem>().firstOrNull() ?: return null
        val bindings = LinkedHashMap<String, RtTy>()
        val sugar = path.node.findChildByType(RtElementTypes.FN_SUGAR_ARGUMENTS)?.psi
        if (sugar != null) {
            // `Fn(A, B) -> C` is `Fn<(A, B), Output = C>`.
            bindings["Output"] = result(sugar, context)
            return RtTraitRef(trait, listOf(RtTy.Tuple(types(sugar).map { lower(it, context) })), bindings)
        }
        for (binding in path.typeArguments?.children.orEmpty()) {
            if (binding.node.elementType !== RtElementTypes.ASSOC_TYPE_BINDING) continue
            if (binding.node.findChildByType(RtTokens.EQ) == null) continue
            val written = types(binding)
            val name = binding.node.findChildByType(RtTokens.IDENTIFIER)?.text
                ?: written.firstOrNull()?.let { PsiTreeUtil.getChildOfType(it, RtPath::class.java) }?.referenceName
                ?: continue
            bindings[name] = lower(written.lastOrNull(), context)
        }
        return RtTraitRef(trait, arguments(path, trait, context), bindings)
    }

    /** The traits that bound a type parameter, beside its name or after `where`. */
    fun boundsOf(parameter: RtNamedElement, context: RtResolveContext): List<RtTraitRef> =
        context.guarded("bounds" to parameter, emptyList()) {
            val name = parameter.name ?: return@guarded emptyList()
            val found = ArrayList<RtTraitRef>()
            found += bounds((parameter as? RtTypeParameter)?.bounds, context)
            var owner = parameter.parent?.parent
            // A method's `where` may also bound a parameter of its impl.
            while (owner != null && owner !is RtFile) {
                val where = owner.node?.findChildByType(RtElementTypes.WHERE_CLAUSE)?.psi
                for (predicate in where?.children.orEmpty()) {
                    val type = firstType(predicate) ?: continue
                    if (type.node.elementType === RtElementTypes.PATH_TYPE && type.text == name) {
                        found += bounds(predicate.node.findChildByType(RtElementTypes.BOUNDS)?.psi, context)
                    }
                }
                owner = (owner.parent as? RtMembers)?.parent ?: break
            }
            found
        }

    /** The traits after the `:` of `trait A: B + C`. */
    fun supertraits(trait: RtTraitItem, context: RtResolveContext): List<RtTraitRef> =
        context.guarded("supertraits" to trait, emptyList()) { bounds(trait.node.findChildByType(RtElementTypes.BOUNDS)?.psi, context) }

    /** What a path gives for each parameter of [item]. One that it leaves out has its default, or is unknown. */
    fun arguments(path: RtPath?, item: PsiElement, context: RtResolveContext): List<RtTy> {
        val parameters = generics(item)
        if (parameters.isEmpty()) return emptyList()
        val given = path?.typeArguments?.children.orEmpty().filter {
            val type = it.node.elementType
            RtElementTypes.TYPES.contains(type) || RtElementTypes.EXPRESSIONS.contains(type)
        }
        return parameters.mapIndexed { index, parameter ->
            val argument = given.getOrNull(index)
            when {
                argument == null -> firstType(parameter)?.let { lower(it, context) } ?: RtTy.Unknown
                RtElementTypes.TYPES.contains(argument.node.elementType) -> lower(argument, context)
                else -> RtTy.Const(argument.text)
            }
        }
    }

    /** What `Self` means at [place]. */
    fun selfType(place: PsiElement, context: RtResolveContext): RtTy {
        var parent = place.parent
        while (parent != null) {
            when (parent) {
                is RtImplItem -> {
                    val own = parent.selfType ?: return RtTy.Unknown
                    if (PsiTreeUtil.isAncestor(own, place, false)) return RtTy.Unknown
                    return lower(own, context)
                }
                is RtTraitItem -> return RtTy.SelfOf(parent)
                is RtStructItem, is RtEnumItem -> return identity(parent as RtNamedElement)
                is RtFile -> return RtTy.Unknown
            }
            parent = parent.parent
        }
        return RtTy.Unknown
    }

    /** The type that the part of a path before its last `::` names, if that is a type. */
    fun qualifierType(path: RtPath, context: RtResolveContext): RtTy? {
        path.qualifier?.let { qualifier ->
            return ofPath(qualifier, context).takeIf { it.isKnown }
        }
        val qualifier = path.typeQualifier ?: return null
        return lower(firstType(qualifier), context).takeIf { it.isKnown }
    }

    /** The type that a path names. */
    fun ofPath(path: RtPath, context: RtResolveContext): RtTy {
        val nameElement = path.referenceNameElement ?: return RtTy.Unknown
        val name = path.referenceName ?: return RtTy.Unknown
        if (nameElement.node.elementType === RtTokens.SELF_TYPE && path.qualifier == null) return selfType(path, context)
        if (path.qualifier == null && path.typeQualifier == null && !path.isAbsolute && name in RtTy.PRIMITIVES) {
            return RtTy.Primitive(name)
        }
        val target = RtPathResolver.resolve(path, context).firstOrNull {
            it is RtStructItem || it is RtEnumItem || it is RtEnumVariant || it is RtTypeParameter || it is RtTypeAlias ||
                it is RtTraitItem || it is RtImplItem
        } ?: return RtTy.Unknown
        return ofDeclaration(target, path, context)
    }

    private fun ofDeclaration(target: PsiElement, path: RtPath, context: RtResolveContext): RtTy = when (target) {
        is RtStructItem, is RtEnumItem -> RtTy.Adt(target as RtNamedElement, arguments(path, target, context))
        is RtEnumVariant -> target.enum?.let { RtTy.Adt(it, arguments(path.qualifier, it, context)) } ?: RtTy.Unknown
        is RtTypeParameter -> RtTy.Param(target)
        is RtTraitItem -> {
            val reference = path.parent?.takeIf { it.node.elementType === RtElementTypes.TRAIT_REF }?.let { traitRef(it, context) }
            RtTy.Bounded(listOf(reference ?: RtTraitRef(target, arguments(path, target, context))), isDyn = true)
        }
        is RtImplItem -> lower(target.selfType, context)
        is RtTypeAlias -> ofAlias(target, path, context)
        else -> RtTy.Unknown
    }

    private fun ofAlias(alias: RtTypeAlias, path: RtPath, context: RtResolveContext): RtTy {
        val owner = (alias.parent as? RtMembers)?.parent
        val name = alias.name ?: return RtTy.Unknown
        return when (owner) {
            // A trait's own, which each impl decides: `T::Item`, `Self::Output`.
            is RtTraitItem -> RtTy.Projection(qualifierType(path, context) ?: RtTy.SelfOf(owner), owner, name)
            is RtImplItem -> {
                val written = lower(alias.typeElement, context)
                val base = qualifierType(path, context)
                val self = lower(owner.selfType, context)
                if (base == null || base == self) return written
                val bindings = HashMap<PsiElement, RtTy>()
                RtUnifier.unify(self, base, bindings, generics(owner).toSet())
                written.substitute(RtSubstitution(bindings, base))
            }
            else -> {
                val written = lower(alias.typeElement, context)
                val parameters = generics(alias)
                if (parameters.isEmpty()) written else written.substitute(RtSubstitution(parameters.zip(arguments(path, alias, context)).toMap()))
            }
        }
    }
}

/** Finds what a signature's type parameters stand for, from the types that a call gives. */
object RtUnifier {
    /**
     * Matches [pattern], a type of a signature, against [actual]. Each parameter of [bindable] that the pattern
     * names gets what stands at its place. Says whether the two can be the same type.
     */
    fun unify(pattern: RtTy, actual: RtTy, bindings: MutableMap<PsiElement, RtTy>, bindable: Set<PsiElement>): Boolean {
        if (actual === RtTy.Unknown || pattern === RtTy.Unknown) return true
        if (actual === RtTy.Never) return true
        when (pattern) {
            is RtTy.Param -> {
                if (pattern.parameter !in bindable) return true
                val bound = bindings[pattern.parameter]
                if (bound == null || !bound.isComplete) bindings[pattern.parameter] = actual
                return true
            }
            is RtTy.Adt -> {
                if (actual !is RtTy.Adt) return actual is RtTy.Param || actual is RtTy.Projection || actual is RtTy.Bounded
                if (actual.item != pattern.item) return false
                return all(pattern.arguments, actual.arguments, bindings, bindable)
            }
            is RtTy.Ref -> {
                // A value may be passed where a reference is taken, as the receiver of a method is.
                if (actual !is RtTy.Ref) return unify(pattern.inner, actual, bindings, bindable)
                return unify(pattern.inner, actual.inner, bindings, bindable)
            }
            is RtTy.Pointer -> return actual is RtTy.Pointer && unify(pattern.inner, actual.inner, bindings, bindable)
            is RtTy.Tuple -> return actual is RtTy.Tuple && actual.elements.size == pattern.elements.size &&
                all(pattern.elements, actual.elements, bindings, bindable)
            is RtTy.Array -> return when (actual) {
                is RtTy.Array -> unify(pattern.element, actual.element, bindings, bindable)
                else -> false
            }
            is RtTy.Slice -> return when (actual) {
                is RtTy.Slice -> unify(pattern.element, actual.element, bindings, bindable)
                // An array is passed where a slice is taken.
                is RtTy.Array -> unify(pattern.element, actual.element, bindings, bindable)
                else -> false
            }
            is RtTy.Function -> {
                if (actual !is RtTy.Function) return true
                all(pattern.parameters, actual.parameters, bindings, bindable)
                return unify(pattern.result, actual.result, bindings, bindable)
            }
            is RtTy.Primitive -> return when (actual) {
                is RtTy.Primitive -> actual.name == pattern.name
                RtTy.Integer -> pattern.name in RtTy.INTEGERS || pattern.name in RtTy.FLOATS
                RtTy.Float -> pattern.name in RtTy.FLOATS
                is RtTy.Param, is RtTy.Projection, is RtTy.Bounded -> true
                else -> false
            }
            else -> return true
        }
    }

    private fun all(patterns: List<RtTy>, actuals: List<RtTy>, bindings: MutableMap<PsiElement, RtTy>, bindable: Set<PsiElement>): Boolean {
        var fits = true
        for ((pattern, actual) in patterns.zip(actuals)) {
            if (!unify(pattern, actual, bindings, bindable)) fits = false
        }
        return fits
    }
}
