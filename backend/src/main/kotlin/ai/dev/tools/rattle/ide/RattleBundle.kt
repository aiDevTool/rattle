package ai.dev.tools.rattle.ide

import ai.dev.tools.rattle.lang.RattleMessages
import com.intellij.DynamicBundle
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.NonNls
import org.jetbrains.annotations.PropertyKey

@NonNls
private const val BUNDLE = "messages.RattleBundle"

/** The texts that the plugin's inspections, intentions, refactorings and tools show. */
object RattleBundle {
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any?): @Nls String =
        RattleMessages.format(DynamicBundle.getResourceBundle(RattleBundle::class.java.classLoader, BUNDLE).getString(key), params)
}
