package ai.dev.tools.rattle.lang

import com.intellij.lang.Language

/** The Rattle programming language (`.rt` files). */
object RattleLanguage : Language("Rattle") {
    private fun readResolve(): Any = RattleLanguage

    override fun getDisplayName(): String = "Rattle"

    override fun isCaseSensitive(): Boolean = true
}
