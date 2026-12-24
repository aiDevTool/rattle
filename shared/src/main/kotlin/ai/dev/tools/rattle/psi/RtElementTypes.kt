package ai.dev.tools.rattle.psi

import ai.dev.tools.rattle.lang.RattleLanguage
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

class RtElementType(debugName: String) : IElementType(debugName, RattleLanguage)

/** The nodes of a Rattle file's tree. `compiler/syntax/specs/Ast.antt` has the compiler's own. */
object RtElementTypes {
    // Items
    @JvmField val FUNCTION = RtElementType("FUNCTION")
    @JvmField val STRUCT_ITEM = RtElementType("STRUCT_ITEM")
    @JvmField val ENUM_ITEM = RtElementType("ENUM_ITEM")
    @JvmField val ENUM_BODY = RtElementType("ENUM_BODY")
    @JvmField val ENUM_VARIANT = RtElementType("ENUM_VARIANT")
    @JvmField val TRAIT_ITEM = RtElementType("TRAIT_ITEM")
    @JvmField val IMPL_ITEM = RtElementType("IMPL_ITEM")
    @JvmField val TRAIT_REF = RtElementType("TRAIT_REF")
    /** The name of a named impl, as in `impl Ord for Point as ByX`. */
    @JvmField val IMPL_NAME = RtElementType("IMPL_NAME")
    @JvmField val TYPE_ALIAS = RtElementType("TYPE_ALIAS")
    @JvmField val CONSTANT = RtElementType("CONSTANT")
    @JvmField val STATIC_ITEM = RtElementType("STATIC_ITEM")
    @JvmField val MOD_ITEM = RtElementType("MOD_ITEM")
    /** `mod name;` */
    @JvmField val MOD_DECL = RtElementType("MOD_DECL")
    /** `ghost { from .. use .. };` */
    @JvmField val GHOST_USE = RtElementType("GHOST_USE")
    /** `ghost Name: { .. } = { .. };`, in a trait or an impl. */
    @JvmField val GHOST_ITEM = RtElementType("GHOST_ITEM")
    @JvmField val USE_ITEM = RtElementType("USE_ITEM")
    @JvmField val USE_TREE = RtElementType("USE_TREE")
    @JvmField val USE_GROUP = RtElementType("USE_GROUP")
    @JvmField val ALIAS = RtElementType("ALIAS")
    @JvmField val EXTERN_CRATE = RtElementType("EXTERN_CRATE")
    @JvmField val EXTERN_BLOCK = RtElementType("EXTERN_BLOCK")
    @JvmField val EXTERN_ABI = RtElementType("EXTERN_ABI")
    @JvmField val MACRO_RULES = RtElementType("MACRO_RULES")
    @JvmField val MACRO_CALL = RtElementType("MACRO_CALL")

    /** A variable of a Structural Search template where a member stands: no code has one. */
    @JvmField val TEMPLATE_MEMBER = RtElementType("TEMPLATE_MEMBER")
    @JvmField val TOKEN_TREE = RtElementType("TOKEN_TREE")
    /** A macro's arguments that are expressions, as in `assert!(a < b)`. */
    @JvmField val MACRO_ARGUMENTS = RtElementType("MACRO_ARGUMENTS")
    /** The `{ .. }` of a trait, an impl, a module or an `extern` block. */
    @JvmField val MEMBERS = RtElementType("MEMBERS")

    @JvmField val OUTER_ATTR = RtElementType("OUTER_ATTR")
    @JvmField val INNER_ATTR = RtElementType("INNER_ATTR")
    @JvmField val META = RtElementType("META")
    @JvmField val META_ARGS = RtElementType("META_ARGS")
    @JvmField val VISIBILITY = RtElementType("VISIBILITY")

    // Fields
    @JvmField val NAMED_FIELDS = RtElementType("NAMED_FIELDS")
    @JvmField val TUPLE_FIELDS = RtElementType("TUPLE_FIELDS")
    @JvmField val NAMED_FIELD = RtElementType("NAMED_FIELD")
    /** `ghost name: { .. }`, a type's invariant. */
    @JvmField val GHOST_FIELD = RtElementType("GHOST_FIELD")
    @JvmField val TUPLE_FIELD = RtElementType("TUPLE_FIELD")

    // Signatures
    @JvmField val TYPE_PARAMETER_LIST = RtElementType("TYPE_PARAMETER_LIST")
    @JvmField val LIFETIME_PARAMETER = RtElementType("LIFETIME_PARAMETER")
    @JvmField val TYPE_PARAMETER = RtElementType("TYPE_PARAMETER")
    @JvmField val CONST_PARAMETER = RtElementType("CONST_PARAMETER")
    @JvmField val LEVEL_PARAMETER = RtElementType("LEVEL_PARAMETER")
    @JvmField val WHERE_CLAUSE = RtElementType("WHERE_CLAUSE")
    @JvmField val WHERE_PREDICATE = RtElementType("WHERE_PREDICATE")
    @JvmField val BOUNDS = RtElementType("BOUNDS")
    @JvmField val BOUND = RtElementType("BOUND")
    /** `for<'a>` */
    @JvmField val FOR_LIFETIMES = RtElementType("FOR_LIFETIMES")
    /** `use<'a, T>` */
    @JvmField val USE_BOUND = RtElementType("USE_BOUND")
    @JvmField val VALUE_PARAMETER_LIST = RtElementType("VALUE_PARAMETER_LIST")
    @JvmField val SELF_PARAMETER = RtElementType("SELF_PARAMETER")
    @JvmField val VALUE_PARAMETER = RtElementType("VALUE_PARAMETER")
    @JvmField val RET_TYPE = RtElementType("RET_TYPE")

    // Contracts
    /** `requires { .. }`, `ensures name { .. }`, `ghost limit: { .. }` and the other clauses of a signature. */
    @JvmField val CLAUSE = RtElementType("CLAUSE")
    /** The braces of AnTT text, with the text between them. */
    @JvmField val ANTT_BLOCK = RtElementType("ANTT_BLOCK")
    /** `prove! { .. }` */
    @JvmField val PROVE_EXPR = RtElementType("PROVE_EXPR")

    // Paths
    @JvmField val PATH = RtElementType("PATH")
    /** The `<T as Trait>` of a qualified path. */
    @JvmField val TYPE_QUALIFIER = RtElementType("TYPE_QUALIFIER")
    @JvmField val TYPE_ARGUMENT_LIST = RtElementType("TYPE_ARGUMENT_LIST")
    /** `Item = T`, `Item<'a> = T` or `Item: Bound` among a trait's arguments. */
    @JvmField val ASSOC_TYPE_BINDING = RtElementType("ASSOC_TYPE_BINDING")
    /** The `(A, B) -> C` of `Fn(A, B) -> C`. */
    @JvmField val FN_SUGAR_ARGUMENTS = RtElementType("FN_SUGAR_ARGUMENTS")

    // Types
    @JvmField val PATH_TYPE = RtElementType("PATH_TYPE")
    @JvmField val REF_TYPE = RtElementType("REF_TYPE")
    @JvmField val POINTER_TYPE = RtElementType("POINTER_TYPE")
    @JvmField val TUPLE_TYPE = RtElementType("TUPLE_TYPE")
    @JvmField val PAREN_TYPE = RtElementType("PAREN_TYPE")
    @JvmField val ARRAY_TYPE = RtElementType("ARRAY_TYPE")
    @JvmField val SLICE_TYPE = RtElementType("SLICE_TYPE")
    @JvmField val DYN_TYPE = RtElementType("DYN_TYPE")
    @JvmField val FN_POINTER_TYPE = RtElementType("FN_POINTER_TYPE")
    @JvmField val NEVER_TYPE = RtElementType("NEVER_TYPE")
    @JvmField val INFERRED_TYPE = RtElementType("INFERRED_TYPE")
    @JvmField val IMPL_TRAIT_TYPE = RtElementType("IMPL_TRAIT_TYPE")
    @JvmField val MACRO_TYPE = RtElementType("MACRO_TYPE")

    // Patterns
    @JvmField val BINDING_PAT = RtElementType("BINDING_PAT")
    @JvmField val WILDCARD_PAT = RtElementType("WILDCARD_PAT")
    @JvmField val REST_PAT = RtElementType("REST_PAT")
    @JvmField val RANGE_PAT = RtElementType("RANGE_PAT")
    @JvmField val TUPLE_PAT = RtElementType("TUPLE_PAT")
    @JvmField val PAREN_PAT = RtElementType("PAREN_PAT")
    @JvmField val SLICE_PAT = RtElementType("SLICE_PAT")
    @JvmField val REF_PAT = RtElementType("REF_PAT")
    @JvmField val PATH_PAT = RtElementType("PATH_PAT")
    @JvmField val TUPLE_STRUCT_PAT = RtElementType("TUPLE_STRUCT_PAT")
    @JvmField val STRUCT_PAT = RtElementType("STRUCT_PAT")
    @JvmField val FIELD_PAT = RtElementType("FIELD_PAT")
    @JvmField val LITERAL_PAT = RtElementType("LITERAL_PAT")
    @JvmField val OR_PAT = RtElementType("OR_PAT")
    @JvmField val MACRO_PAT = RtElementType("MACRO_PAT")

    // Statements
    @JvmField val BLOCK = RtElementType("BLOCK")
    @JvmField val LET_STMT = RtElementType("LET_STMT")
    @JvmField val LET_ELSE = RtElementType("LET_ELSE")
    @JvmField val EXPR_STMT = RtElementType("EXPR_STMT")
    @JvmField val EMPTY_STMT = RtElementType("EMPTY_STMT")

    // Expressions
    @JvmField val LITERAL_EXPR = RtElementType("LITERAL_EXPR")
    @JvmField val PATH_EXPR = RtElementType("PATH_EXPR")
    @JvmField val STRUCT_LITERAL = RtElementType("STRUCT_LITERAL")
    @JvmField val STRUCT_LITERAL_BODY = RtElementType("STRUCT_LITERAL_BODY")
    @JvmField val STRUCT_LITERAL_FIELD = RtElementType("STRUCT_LITERAL_FIELD")
    @JvmField val MACRO_EXPR = RtElementType("MACRO_EXPR")
    @JvmField val UNIT_EXPR = RtElementType("UNIT_EXPR")
    /** `_`, as in `_ = f()`. */
    @JvmField val UNDERSCORE_EXPR = RtElementType("UNDERSCORE_EXPR")
    @JvmField val TUPLE_EXPR = RtElementType("TUPLE_EXPR")
    @JvmField val PAREN_EXPR = RtElementType("PAREN_EXPR")
    @JvmField val ARRAY_EXPR = RtElementType("ARRAY_EXPR")
    @JvmField val BLOCK_EXPR = RtElementType("BLOCK_EXPR")
    @JvmField val IF_EXPR = RtElementType("IF_EXPR")
    @JvmField val ELSE_BRANCH = RtElementType("ELSE_BRANCH")
    @JvmField val MATCH_EXPR = RtElementType("MATCH_EXPR")
    @JvmField val MATCH_BODY = RtElementType("MATCH_BODY")
    @JvmField val MATCH_ARM = RtElementType("MATCH_ARM")
    @JvmField val MATCH_GUARD = RtElementType("MATCH_GUARD")
    @JvmField val WHILE_EXPR = RtElementType("WHILE_EXPR")
    @JvmField val LOOP_EXPR = RtElementType("LOOP_EXPR")
    @JvmField val FOR_EXPR = RtElementType("FOR_EXPR")
    @JvmField val DO_FINALLY_EXPR = RtElementType("DO_FINALLY_EXPR")
    @JvmField val LABEL_DECL = RtElementType("LABEL_DECL")
    @JvmField val LET_EXPR = RtElementType("LET_EXPR")
    @JvmField val LAMBDA_EXPR = RtElementType("LAMBDA_EXPR")
    @JvmField val RETURN_EXPR = RtElementType("RETURN_EXPR")
    @JvmField val BREAK_EXPR = RtElementType("BREAK_EXPR")
    @JvmField val CONTINUE_EXPR = RtElementType("CONTINUE_EXPR")
    @JvmField val UNARY_EXPR = RtElementType("UNARY_EXPR")
    @JvmField val REF_EXPR = RtElementType("REF_EXPR")
    @JvmField val RANGE_EXPR = RtElementType("RANGE_EXPR")
    @JvmField val BINARY_EXPR = RtElementType("BINARY_EXPR")
    @JvmField val CAST_EXPR = RtElementType("CAST_EXPR")
    @JvmField val CALL_EXPR = RtElementType("CALL_EXPR")
    @JvmField val METHOD_CALL_EXPR = RtElementType("METHOD_CALL_EXPR")
    @JvmField val VALUE_ARGUMENT_LIST = RtElementType("VALUE_ARGUMENT_LIST")
    @JvmField val FIELD_EXPR = RtElementType("FIELD_EXPR")
    @JvmField val INDEX_EXPR = RtElementType("INDEX_EXPR")
    @JvmField val TRY_EXPR = RtElementType("TRY_EXPR")
    @JvmField val AWAIT_EXPR = RtElementType("AWAIT_EXPR")

    @JvmField
    val ITEMS = TokenSet.create(
        FUNCTION, STRUCT_ITEM, ENUM_ITEM, TRAIT_ITEM, IMPL_ITEM, TYPE_ALIAS, CONSTANT, STATIC_ITEM, MOD_ITEM,
        MOD_DECL, GHOST_USE, GHOST_ITEM, USE_ITEM, EXTERN_CRATE, EXTERN_BLOCK, MACRO_RULES, MACRO_CALL,
    )

    @JvmField
    val TYPES = TokenSet.create(
        PATH_TYPE, REF_TYPE, POINTER_TYPE, TUPLE_TYPE, PAREN_TYPE, ARRAY_TYPE, SLICE_TYPE, DYN_TYPE,
        FN_POINTER_TYPE, NEVER_TYPE, INFERRED_TYPE, IMPL_TRAIT_TYPE, MACRO_TYPE,
    )

    @JvmField
    val PATTERNS = TokenSet.create(
        BINDING_PAT, WILDCARD_PAT, REST_PAT, RANGE_PAT, TUPLE_PAT, PAREN_PAT, SLICE_PAT, REF_PAT, PATH_PAT,
        TUPLE_STRUCT_PAT, STRUCT_PAT, LITERAL_PAT, OR_PAT, MACRO_PAT,
    )

    @JvmField
    val EXPRESSIONS = TokenSet.create(
        LITERAL_EXPR, PATH_EXPR, STRUCT_LITERAL, MACRO_EXPR, UNIT_EXPR, UNDERSCORE_EXPR, TUPLE_EXPR, PAREN_EXPR, ARRAY_EXPR,
        BLOCK_EXPR, IF_EXPR, MATCH_EXPR, WHILE_EXPR, LOOP_EXPR, FOR_EXPR, DO_FINALLY_EXPR, LET_EXPR, LAMBDA_EXPR,
        RETURN_EXPR, BREAK_EXPR, CONTINUE_EXPR, UNARY_EXPR, REF_EXPR, RANGE_EXPR, BINARY_EXPR, CAST_EXPR,
        CALL_EXPR, METHOD_CALL_EXPR, FIELD_EXPR, INDEX_EXPR, TRY_EXPR, AWAIT_EXPR, PROVE_EXPR,
    )
}
