package ai.dev.tools.rattle.antt.psi

import ai.dev.tools.rattle.lang.AnttLanguage
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

class AnttElementType(debugName: String) : IElementType(debugName, AnttLanguage)

/**
 * The nodes of an AnTT file's tree: its declarations, the blocks that layout makes, and brackets.
 *
 * A term is a flat run of names, words and brackets. Only what is in scope says how its operators group,
 * so no parser can nest them.
 */
object AnttElementTypes {
    // Declarations
    /** `from a.b use c, d as e` or `use a.b as c` */
    @JvmField val USE_DECL = AnttElementType("USE_DECL")
    /** `mod Name`, or the header `mod name ⦃..⦄ where` of the declarations that follow. */
    @JvmField val MOD_DECL = AnttElementType("MOD_DECL")
    @JvmField val MODULE_DECL = AnttElementType("MODULE_DECL")
    @JvmField val OPEN_DECL = AnttElementType("OPEN_DECL")
    @JvmField val DATA_DECL = AnttElementType("DATA_DECL")
    @JvmField val RECORD_DECL = AnttElementType("RECORD_DECL")
    @JvmField val MUTUAL_DECL = AnttElementType("MUTUAL_DECL")
    /** `infixl 6 ◌+◌` */
    @JvmField val FIXITY_DECL = AnttElementType("FIXITY_DECL")
    /** `unfolding f g`, under a signature. */
    @JvmField val UNFOLDING_DECL = AnttElementType("UNFOLDING_DECL")
    @JvmField val RULESET_DECL = AnttElementType("RULESET_DECL")
    /** `name : type`: a definition's, a constructor's or a field's. */
    @JvmField val SIGNATURE = AnttElementType("SIGNATURE")
    /** An equation of a definition, such as `larger x y = cond (ltb x y) y x`. */
    @JvmField val CLAUSE = AnttElementType("CLAUSE")

    /** The declarations under a `where` or a `mutual`, which layout groups. */
    @JvmField val BLOCK = AnttElementType("BLOCK")

    // Names
    /** A name where it is declared. */
    @JvmField val DEFINED_NAME = AnttElementType("DEFINED_NAME")
    /** A name where it is used. */
    @JvmField val NAME_REF = AnttElementType("NAME_REF")
    /** The path of a module: `Rattle.core.specs.Lemmas`. */
    @JvmField val MODULE_PATH = AnttElementType("MODULE_PATH")
    /** One name of a `use` line, perhaps with `as` and its new name. */
    @JvmField val IMPORT_ITEM = AnttElementType("IMPORT_ITEM")

    // Terms
    /** A signature's type, or the text of a clause in a Rattle file. */
    @JvmField val TERM = AnttElementType("TERM")
    @JvmField val PARENTHESES = AnttElementType("PARENTHESES")
    @JvmField val BRACES = AnttElementType("BRACES")
    @JvmField val BRACKETS = AnttElementType("BRACKETS")
    @JvmField val INSTANCE_BRACES = AnttElementType("INSTANCE_BRACES")
    /** `{! e !}`: a hole with a term to try in it. */
    @JvmField val HOLE_BRACES = AnttElementType("HOLE_BRACES")

    @JvmField
    val DECLARATIONS = TokenSet.create(
        USE_DECL, MOD_DECL, MODULE_DECL, OPEN_DECL, DATA_DECL, RECORD_DECL, MUTUAL_DECL, FIXITY_DECL,
        UNFOLDING_DECL, RULESET_DECL, SIGNATURE, CLAUSE,
    )

    @JvmField
    val GROUPS = TokenSet.create(PARENTHESES, BRACES, BRACKETS, INSTANCE_BRACES, HOLE_BRACES)
}
