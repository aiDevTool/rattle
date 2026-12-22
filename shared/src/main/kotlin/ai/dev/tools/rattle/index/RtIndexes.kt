package ai.dev.tools.rattle.index

import ai.dev.tools.rattle.lang.RattleFileType
import ai.dev.tools.rattle.macros.RtMacroExpansions
import ai.dev.tools.rattle.project.RtBuildFile
import ai.dev.tools.rattle.psi.RtAttribute
import ai.dev.tools.rattle.psi.RtEnumItem
import ai.dev.tools.rattle.psi.RtEnumVariant
import ai.dev.tools.rattle.psi.RtFile
import ai.dev.tools.rattle.psi.RtImplItem
import ai.dev.tools.rattle.psi.RtItem
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtNamedElement
import ai.dev.tools.rattle.psi.RtNamedField
import ai.dev.tools.rattle.psi.RtStructItem
import ai.dev.tools.rattle.psi.RtTraitItem
import ai.dev.tools.rattle.psi.RtTypeAlias
import ai.dev.tools.rattle.resolve.RtImpls
import ai.dev.tools.rattle.types.RtLang
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.ID
import com.intellij.util.indexing.ScalarIndexExtension
import com.intellij.util.io.EnumeratorStringDescriptor
import com.intellij.util.io.KeyDescriptor

/**
 * Which Rattle file declares what. A key is a kind and a name: `item:push` for anything called `push`,
 * `type:Stack` for a struct, an enum, a trait or an alias, `impl:Stack` for an impl of the type `Stack`,
 * `traitimpl:Drop` for an impl of the trait `Drop`, `macro:vec` for a macro, and `lang:option` for the item that
 * the compiler knows by that name.
 */
class RtNamesIndex : ScalarIndexExtension<String>() {
    override fun getName(): ID<String, Void> = NAME

    override fun getIndexer(): DataIndexer<String, Void, FileContent> = DataIndexer { content ->
        val keys = HashMap<String, Void?>()
        val file = content.psiFile as? RtFile
        // What the file's own macros write counts as declared in it.
        val written = try {
            file?.let { RtMacroExpansions.localFiles(it) }.orEmpty()
        } catch (e: com.intellij.openapi.progress.ProcessCanceledException) {
            throw e
        } catch (e: RuntimeException) {
            // A macro that can't be run must not keep its file out of the index.
            emptyList()
        }
        for (part in listOfNotNull(file) + written) {
            PsiTreeUtil.processElements(part) { element ->
                when (element) {
                    is RtImplItem -> {
                        RtImpls.selfTypeName(element)?.let { keys[IMPL + it] = null }
                        element.traitPath?.referenceName?.let { keys[TRAIT_IMPL + it] = null }
                    }
                    is RtMacroRules -> element.name?.let {
                        keys[MACRO + it] = null
                        keys[ITEM + it] = null
                    }
                    is RtAttribute -> RtLang.nameOf(element)?.let { keys[LANG + it] = null }
                    is RtNamedElement -> if (element is RtItem || element is RtEnumVariant || element is RtNamedField) {
                        element.name?.let {
                            keys[ITEM + it] = null
                            if (element is RtStructItem || element is RtEnumItem || element is RtTraitItem || element is RtTypeAlias) {
                                keys[TYPE + it] = null
                            }
                        }
                    }
                }
                true
            }
        }
        keys
    }

    override fun getKeyDescriptor(): KeyDescriptor<String> = EnumeratorStringDescriptor.INSTANCE

    override fun getVersion(): Int = 4

    override fun getInputFilter(): FileBasedIndex.InputFilter = DefaultFileTypeSpecificInputFilter(RattleFileType)

    override fun dependsOnFileContent(): Boolean = true

    companion object {
        val NAME: ID<String, Void> = ID.create("rattle.names")
        const val ITEM = "item:"
        const val TYPE = "type:"
        const val IMPL = "impl:"
        const val MACRO = "macro:"

        /** `lang:ref_slice` for the item with `#[lang = "ref_slice"]`. */
        const val LANG = "lang:"

        /** `traitimpl:Drop` for `impl Drop for Card`. */
        const val TRAIT_IMPL = "traitimpl:"

        fun files(project: Project, key: String, scope: GlobalSearchScope = GlobalSearchScope.allScope(project)): Collection<VirtualFile> {
            if (DumbService.isDumb(project)) return emptyList()
            return FileBasedIndex.getInstance().getContainingFiles(NAME, key, scope)
        }

        /** The names of a kind, without the kind. */
        fun names(project: Project, kind: String): List<String> {
            if (DumbService.isDumb(project)) return emptyList()
            val found = ArrayList<String>()
            FileBasedIndex.getInstance().processAllKeys(NAME, { key ->
                if (key.startsWith(kind)) found += key.substring(kind.length)
                true
            }, project)
            return found
        }
    }
}

/** Which `BUILD.bazel` file has a rule of a name, and so which folder holds the crate of that name. */
class RtCratesIndex : ScalarIndexExtension<String>() {
    override fun getName(): ID<String, Void> = NAME

    override fun getIndexer(): DataIndexer<String, Void, FileContent> = DataIndexer { content ->
        val text = try {
            content.contentAsText
        } catch (e: IllegalStateException) {
            // A file that the IDE takes for binary.
            String(content.content, Charsets.UTF_8)
        }
        RtBuildFile.parse(text).associate { it.crateName to null }
    }

    override fun getKeyDescriptor(): KeyDescriptor<String> = EnumeratorStringDescriptor.INSTANCE

    override fun getVersion(): Int = 1

    override fun getInputFilter(): FileBasedIndex.InputFilter = FileBasedIndex.InputFilter { it.name in RtBuildFile.FILE_NAMES }

    override fun dependsOnFileContent(): Boolean = true

    companion object {
        val NAME: ID<String, Void> = ID.create("rattle.crates")

        fun files(project: Project, crateName: String): Collection<VirtualFile> {
            if (DumbService.isDumb(project)) return emptyList()
            return FileBasedIndex.getInstance().getContainingFiles(NAME, crateName, GlobalSearchScope.allScope(project))
        }
    }
}
