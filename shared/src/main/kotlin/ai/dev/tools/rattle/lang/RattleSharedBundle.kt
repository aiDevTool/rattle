package ai.dev.tools.rattle.lang

import com.intellij.DynamicBundle
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.NonNls
import org.jetbrains.annotations.PropertyKey
import java.text.MessageFormat
import java.util.concurrent.ConcurrentHashMap

@NonNls
private const val BUNDLE = "messages.RattleSharedBundle"

/** The texts that the parsers, the colours' page and the macros show. */
object RattleSharedBundle {
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any?): @Nls String =
        RattleMessages.format(DynamicBundle.getResourceBundle(RattleSharedBundle::class.java.classLoader, BUNDLE).getString(key), params)
}

/**
 * How the plugin's bundles write a message. Every value is a pattern of [MessageFormat], with or without
 * arguments, so `'` is always written `''`. The platform's own way is not taken: it reads `&` before a
 * letter as the mark of a mnemonic, which `&mut` is not, and it formats numbers by the locale, which a
 * count of parameters must not be.
 */
object RattleMessages {
    private val plain = ConcurrentHashMap<String, String>()

    fun format(pattern: String, params: Array<out Any?>): String {
        if (params.isEmpty()) {
            if ('\'' !in pattern && '{' !in pattern) return pattern
            return plain.computeIfAbsent(pattern) { MessageFormat(it).format(emptyArray<Any>()) }
        }
        return MessageFormat(pattern).format(Array<Any>(params.size) { params[it]?.toString() ?: "null" })
    }
}
