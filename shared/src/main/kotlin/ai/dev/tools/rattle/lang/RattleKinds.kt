package ai.dev.tools.rattle.lang

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.psi.RtNamedElement
import org.jetbrains.annotations.Nls

/**
 * The word for what a name declares, as a message shows it. The `kind` of an element is the word that the
 * code asks about (`kind == "parameter"`) and stays as it is; what the user reads comes from the bundle.
 */
object RattleKinds {
    fun shown(kind: String): @Nls String = when (kind) {
        "alias" -> RattleSharedBundle.message("kind.alias")
        "clause" -> RattleSharedBundle.message("kind.clause")
        "const parameter" -> RattleSharedBundle.message("kind.const.parameter")
        "constant" -> RattleSharedBundle.message("kind.constant")
        "constructor" -> RattleSharedBundle.message("kind.constructor")
        "crate" -> RattleSharedBundle.message("kind.crate")
        "data" -> RattleSharedBundle.message("kind.data")
        "definition" -> RattleSharedBundle.message("kind.definition")
        "enum" -> RattleSharedBundle.message("kind.enum")
        "field" -> RattleSharedBundle.message("kind.field")
        "function" -> RattleSharedBundle.message("kind.function")
        "ghost member" -> RattleSharedBundle.message("kind.ghost.member")
        "invariant" -> RattleSharedBundle.message("kind.invariant")
        "label" -> RattleSharedBundle.message("kind.label")
        "level" -> RattleSharedBundle.message("kind.level")
        "lifetime" -> RattleSharedBundle.message("kind.lifetime")
        "macro" -> RattleSharedBundle.message("kind.macro")
        "method" -> RattleSharedBundle.message("kind.method")
        "module" -> RattleSharedBundle.message("kind.module")
        "name" -> RattleSharedBundle.message("kind.name")
        "parameter" -> RattleSharedBundle.message("kind.parameter")
        "record" -> RattleSharedBundle.message("kind.record")
        "ruleset" -> RattleSharedBundle.message("kind.ruleset")
        "static" -> RattleSharedBundle.message("kind.static")
        "struct" -> RattleSharedBundle.message("kind.struct")
        "trait" -> RattleSharedBundle.message("kind.trait")
        "type alias" -> RattleSharedBundle.message("kind.type.alias")
        "type parameter" -> RattleSharedBundle.message("kind.type.parameter")
        "variable" -> RattleSharedBundle.message("kind.variable")
        "variant" -> RattleSharedBundle.message("kind.variant")
        else -> kind
    }
}

val RtNamedElement.kindText: @Nls String get() = RattleKinds.shown(kind)

val AnttDefinedName.kindText: @Nls String get() = RattleKinds.shown(kind)
