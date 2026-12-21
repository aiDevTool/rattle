package ai.dev.tools.rattle.lang

import com.intellij.lang.Language

/** AnTT, the proof assistant in which Rattle's contracts, specifications and proofs are written (`.antt` files). */
object AnttLanguage : Language("AnTT") {
    private fun readResolve(): Any = AnttLanguage

    override fun getDisplayName(): String = "AnTT"

    override fun isCaseSensitive(): Boolean = true
}
