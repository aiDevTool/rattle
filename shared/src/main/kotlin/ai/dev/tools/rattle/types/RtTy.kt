package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.psi.RtElementTypes
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtTraitItem
import com.intellij.psi.PsiElement

/** A trait with its arguments, as in a bound: `Iterator<Item = u8>`, `Fn(u8) -> bool`. */
data class RtTraitRef(val trait: RtTraitItem, val arguments: List<RtTy> = emptyList(), val bindings: Map<String, RtTy> = emptyMap())

/**
 * The type of an expression, as far as the plugin can tell it. It is found without the compiler's solver:
 * what the code says plainly is followed, and the rest is [Unknown].
 */
sealed class RtTy {
    object Unknown : RtTy()

    /** `!` */
    object Never : RtTy()

    /** A whole number with no suffix, whose type the code around it decides. */
    object Integer : RtTy()

    /** A number with a point and no suffix. */
    object Float : RtTy()

    /** `u8`, `bool`, `char`, `str` and the like. */
    data class Primitive(val name: String) : RtTy()

    /** A struct or an enum, with its arguments. */
    data class Adt(val item: RtNamedElement, val arguments: List<RtTy> = emptyList()) : RtTy()

    /** A type parameter, where nothing is given for it. */
    data class Param(val parameter: RtNamedElement) : RtTy()

    /** The `Self` of a trait. */
    data class SelfOf(val trait: RtTraitItem) : RtTy()

    data class Ref(val inner: RtTy, val isMutable: Boolean = false, val isPinned: Boolean = false) : RtTy()

    data class Pointer(val inner: RtTy, val isMutable: Boolean) : RtTy()

    /** `()` is the tuple of nothing. */
    data class Tuple(val elements: List<RtTy>) : RtTy()

    data class Array(val element: RtTy, val length: String? = null) : RtTy()

    data class Slice(val element: RtTy) : RtTy()

    /** A function pointer, a function's own type, or a closure. */
    data class Function(val parameters: List<RtTy>, val result: RtTy) : RtTy()

    /** `dyn A + B`, or `impl A + B`. */
    data class Bounded(val bounds: List<RtTraitRef>, val isDyn: Boolean) : RtTy()

    /** An associated type that no impl has decided yet, such as `T::Item`. */
    data class Projection(val base: RtTy, val trait: RtTraitItem?, val name: String) : RtTy()

    /** A constant where a type's argument is one, as the `8` of `Simd<u8, 8>`. */
    data class Const(val text: String) : RtTy()

    val isKnown: Boolean get() = this !== Unknown

    /** Whether nothing in it is unknown. */
    val isComplete: Boolean
        get() {
            var complete = true
            visit { if (it === Unknown) complete = false }
            return complete
        }

    fun visit(action: (RtTy) -> Unit) {
        action(this)
        when (this) {
            is Adt -> arguments.forEach { it.visit(action) }
            is Ref -> inner.visit(action)
            is Pointer -> inner.visit(action)
            is Tuple -> elements.forEach { it.visit(action) }
            is Array -> element.visit(action)
            is Slice -> element.visit(action)
            is Function -> {
                parameters.forEach { it.visit(action) }
                result.visit(action)
            }
            is Bounded -> bounds.forEach { bound ->
                bound.arguments.forEach { it.visit(action) }
                bound.bindings.values.forEach { it.visit(action) }
            }
            is Projection -> base.visit(action)
            else -> {}
        }
    }

    /** The same type with each part replaced by what [change] gives for it, from the inside out. */
    fun map(change: (RtTy) -> RtTy): RtTy {
        val inner: RtTy = when (this) {
            is Adt -> copy(arguments = arguments.map { it.map(change) })
            is Ref -> copy(inner = inner.map(change))
            is Pointer -> copy(inner = inner.map(change))
            is Tuple -> Tuple(elements.map { it.map(change) })
            is Array -> copy(element = element.map(change))
            is Slice -> Slice(element.map(change))
            is Function -> Function(parameters.map { it.map(change) }, result.map(change))
            is Bounded -> copy(bounds = bounds.map { bound ->
                bound.copy(arguments = bound.arguments.map { it.map(change) }, bindings = bound.bindings.mapValues { it.value.map(change) })
            })
            is Projection -> copy(base = base.map(change))
            else -> this
        }
        return change(inner)
    }

    fun substitute(substitution: RtSubstitution): RtTy {
        if (substitution.isEmpty) return this
        return map { part ->
            when (part) {
                is Param -> substitution.types[part.parameter] ?: part
                is SelfOf -> substitution.self ?: part
                else -> part
            }
        }
    }

    /** The type as the code would write it. */
    fun render(): String = when (this) {
        Unknown -> "_"
        Never -> "!"
        Integer -> "{integer}"
        Float -> "{float}"
        is Primitive -> name
        is Adt -> (item.name ?: "_") + renderArguments(withoutDefaults(this))
        is Param -> parameter.name ?: "_"
        is SelfOf -> "Self"
        is Ref -> "&" + (if (isPinned) (if (isMutable) "pin mut " else "pin const ") else if (isMutable) "mut " else "") + inner.render()
        is Pointer -> (if (isMutable) "*mut " else "*const ") + inner.render()
        is Tuple -> if (elements.size == 1) "(${elements[0].render()},)" else elements.joinToString(", ", "(", ")") { it.render() }
        is Array -> "[${element.render()}; ${length ?: "_"}]"
        is Slice -> "[${element.render()}]"
        is Function -> {
            val result = if (result == UNIT) "" else " -> ${result.render()}"
            parameters.joinToString(", ", "fn(", ")") { it.render() } + result
        }
        is Bounded -> (if (isDyn) "dyn " else "impl ") + bounds.joinToString(" + ") { bound ->
            val parts = bound.arguments.map { it.render() } + bound.bindings.map { "${it.key} = ${it.value.render()}" }
            (bound.trait.name ?: "_") + if (parts.isEmpty()) "" else parts.joinToString(", ", "<", ">")
        }
        is Projection -> {
            val start = if (base is Param || base is SelfOf) base.render() else "<${base.render()}>"
            "$start::$name"
        }
        is Const -> text
    }

    override fun toString(): String = render()

    companion object {
        val UNIT: RtTy = Tuple(emptyList())
        val BOOL: RtTy = Primitive("bool")
        val STR: RtTy = Primitive("str")

        val INTEGERS = setOf("u8", "u16", "u32", "u64", "u128", "usize", "i8", "i16", "i32", "i64", "i128", "isize")
        val FLOATS = setOf("f32", "f64")
        val PRIMITIVES = INTEGERS + FLOATS + setOf("bool", "char", "str")

        /** The arguments, but for the last ones that are what the item's parameters default to: `Vec<u8>` for `Vec<u8, Global>`. */
        private fun withoutDefaults(type: Adt): List<RtTy> {
            val parameters = RtLowering.generics(type.item)
            var kept = type.arguments.size
            while (kept > 0) {
                val default = parameters.getOrNull(kept - 1)?.node?.getChildren(RtElementTypes.TYPES)?.firstOrNull()?.text ?: break
                if (type.arguments[kept - 1].render() != default) break
                kept--
            }
            return type.arguments.subList(0, kept)
        }

        private fun renderArguments(arguments: List<RtTy>): String =
            if (arguments.isEmpty()) "" else arguments.joinToString(", ", "<", ">") { it.render() }
    }
}

/** What stands for each type parameter, and for `Self`. */
class RtSubstitution(val types: Map<PsiElement, RtTy> = emptyMap(), val self: RtTy? = null) {
    val isEmpty: Boolean get() = types.isEmpty() && self == null

    /** This one, and where it says nothing, [other]. */
    operator fun plus(other: RtSubstitution): RtSubstitution = RtSubstitution(other.types + types, self ?: other.self)

    fun withSelf(type: RtTy?): RtSubstitution = RtSubstitution(types, type ?: self)

    companion object {
        val EMPTY = RtSubstitution()
    }
}
