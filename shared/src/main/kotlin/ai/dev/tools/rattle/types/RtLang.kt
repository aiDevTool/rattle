package ai.dev.tools.rattle.types

import ai.dev.tools.rattle.index.RtNamesIndex
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtNamedElement
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * The items of the library that the language itself means: `&[T]` is the struct with `#[lang = "ref_slice"]`,
 * and `a..b` the one with `#[lang = "range"]`.
 */
object RtLang {
    private val NAME = Regex("""lang\s*=\s*"([^"]+)"""")

    /** `ref_slice` for `#[lang = "ref_slice"]`. */
    fun nameOf(attribute: RtAttribute): String? {
        if (attribute.attributeName != "lang") return null
        return NAME.find(attribute.text)?.groupValues?.get(1)
    }

    fun item(project: Project, name: String): RtNamedElement? {
        val cache = CachedValuesManager.getManager(project).getCachedValue(project) {
            CachedValueProvider.Result.create(
                ConcurrentHashMap<String, Optional<RtNamedElement>>(), PsiModificationTracker.MODIFICATION_COUNT,
            )
        }
        return cache.computeIfAbsent(name) { Optional.ofNullable(find(project, name)) }.orElse(null)
    }

    private fun find(project: Project, name: String): RtNamedElement? {
        val manager = PsiManager.getInstance(project)
        for (file in RtNamesIndex.files(project, RtNamesIndex.LANG + name).sortedBy { it.path }) {
            val psi = manager.findFile(file) as? RtFile ?: continue
            for (attribute in PsiTreeUtil.collectElementsOfType(psi, RtAttribute::class.java)) {
                if (nameOf(attribute) != name) continue
                val owner = attribute.parent
                if (owner is RtItem && owner is RtNamedElement) return owner
            }
        }
        return null
    }
}
