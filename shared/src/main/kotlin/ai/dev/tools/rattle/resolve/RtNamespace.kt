package ai.dev.tools.rattle.resolve

import ai.dev.tools.rattle.psi.RtAlias
import ai.dev.tools.rattle.psi.RtBindingPat
import ai.dev.tools.rattle.psi.RtConstParameter
import ai.dev.tools.rattle.psi.RtConstant
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtExternCrate
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtFunction
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtLabelDecl
import ai.dev.tools.rattle.psi.RtLifetimeParameter
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtModDecl
import ai.dev.tools.rattle.psi.RtModItem
import ai.dev.tools.rattle.psi.RtSelfParameter
import ai.dev.tools.rattle.psi.RtStaticItem
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.psi.RtTypeParameter
import com.intellij.psi.PsiElement
import java.util.EnumSet

/** A name means one thing among the types, and may mean another among the values, the macros and so on. */
enum class RtNamespace {
    /** Structs, enums, traits, aliases, type parameters, modules and crates. */
    TYPES,

    /** Functions, constants, statics, variables, and the structs that are written as a call or a lone name. */
    VALUES,
    MACROS,
    LIFETIMES,
    LABELS,
    ;

    companion object {
        val TYPES_ONLY: Set<RtNamespace> = EnumSet.of(TYPES)
        val VALUES_ONLY: Set<RtNamespace> = EnumSet.of(VALUES)
        val MACROS_ONLY: Set<RtNamespace> = EnumSet.of(MACROS)
        val LIFETIMES_ONLY: Set<RtNamespace> = EnumSet.of(LIFETIMES)
        val LABELS_ONLY: Set<RtNamespace> = EnumSet.of(LABELS)
        val TYPES_AND_VALUES: Set<RtNamespace> = EnumSet.of(TYPES, VALUES)

        /** What an import may bring. */
        val ITEMS: Set<RtNamespace> = EnumSet.of(TYPES, VALUES, MACROS)

        /** Where the name of a declaration lives. */
        fun of(element: PsiElement): Set<RtNamespace> = when (element) {
            is RtFunction, is RtConstant, is RtStaticItem, is RtBindingPat, is RtConstParameter, is RtSelfParameter -> VALUES_ONLY
            is RtStructItem -> if (element.isUnitOrTuple) TYPES_AND_VALUES else TYPES_ONLY
            is RtEnumVariant -> TYPES_AND_VALUES
            is RtEnumItem, is RtTraitItem, is RtTypeAlias, is RtTypeParameter, is RtModItem, is RtModDecl, is RtExternCrate,
            is RtFile, is RtImplItem,
            -> TYPES_ONLY
            is RtMacroRules -> MACROS_ONLY
            is RtLifetimeParameter -> LIFETIMES_ONLY
            is RtLabelDecl -> LABELS_ONLY
            is RtAlias -> ITEMS
            else -> emptySet()
        }

        fun fits(element: PsiElement, namespaces: Set<RtNamespace>): Boolean = of(element).any { it in namespaces }
    }
}
