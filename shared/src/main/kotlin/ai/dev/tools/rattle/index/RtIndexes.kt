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
import ai.dev.tools.rattle.lexer.RtTokens
import ai.dev.tools.rattle.psi.RtMacroCall
import ai.dev.tools.rattle.psi.RtMacroRules
import ai.dev.tools.rattle.psi.RtMembers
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
import com.intellij.psi.PsiElement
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
 *
 * An index sees one file. What a call of another file's macro writes it can't know, so for such a call
 * among the items it keeps the names that the call has as `impl:` and `traitimpl:` too: who asks for the
 * impls of `u16` opens the file of `sized!(u16)`, runs its macros and takes the impls that are there.
 * The names in a rule itself, as the `Card` of `impl Card { .. }`, are found by `implinmacro:` and
 * `itemcall:`, and a macro whose rule calls another one by `callinmacro:`: see
 * [ai.dev.tools.rattle.resolve.RtCrates.implFiles].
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
        val parts = listOfNotNull(file) + written
        // The macros of the file: a call of any other is run by rules that the file doesn't show.
        val own = parts.flatMapTo(HashSet()) { part -> PsiTreeUtil.collectElementsOfType(part, RtMacroRules::class.java).mapNotNull { it.name } }
        for (part in parts) {
            PsiTreeUtil.processElements(part) { element ->
                when (element) {
                    is RtImplItem -> {
                        RtImpls.selfTypeName(element)?.let { keys[IMPL + it] = null }
                        element.traitPath?.referenceName?.let { keys[TRAIT_IMPL + it] = null }
                    }
                    is RtMacroRules -> {
                        element.name?.let {
                            keys[MACRO + it] = null
                            keys[ITEM + it] = null
                        }
                        // The names that a rule may write an impl with: `Card` of `impl Card { .. }`, and of
                        // `inner!(Card)` too, since the impl may be what `inner` writes.
                        val words = words(element)
                        val calls = calls(element)
                        if (words.second || calls.isNotEmpty()) for (word in words.first) keys[IMPL_IN_MACRO + word] = null
                        for (call in calls) keys[CALL_IN_MACRO + call] = null
                    }
                    is RtMacroCall -> {
                        val name = element.macroName
                        val isOwn = name in own && element.path?.textContains(':') != true
                        if (name != null && !isOwn && (element.parent is RtFile || element.parent is RtMembers)) {
                            keys[ITEM_CALL + name] = null
                            // An impl that it writes is most often for a type that the call names: `sized!(u16)`.
                            for (word in words(element).first) {
                                keys[IMPL + word] = null
                                keys[TRAIT_IMPL + word] = null
                            }
                        }
                    }
                    is RtAttribute -> {
                        RtLang.nameOf(element)?.let { keys[LANG + it] = null }
                        val item = element.parent
                        if (element.attributeName == "derive" && item is RtNamedElement && item is RtItem) {
                            // The rule of a derive from another file is run on this item, and its impl is for it.
                            for (derive in RtMacroExpansions.deriveNames(item)) {
                                val name = derive.referenceName ?: continue
                                if (name in own && !derive.textContains(':')) continue
                                item.name?.let { keys[IMPL + it] = null }
                                keys[TRAIT_IMPL + name] = null
                                keys[ITEM_CALL + name] = null
                            }
                        }
                    }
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

    override fun getVersion(): Int = 6

    override fun getInputFilter(): FileBasedIndex.InputFilter = DefaultFileTypeSpecificInputFilter(RattleFileType)

    override fun dependsOnFileContent(): Boolean = true

    companion object {
        val NAME: ID<String, Void> = ID.create("rattle.names")
        const val ITEM = "item:"
        const val TYPE = "type:"
        const val IMPL = "impl:"
        const val MACRO = "macro:"

        /**
         * `itemcall:sized` for a call among a file's items, or a derive, of a macro `sized` that is not the
         * file's own: what such a call writes is known only once the macro is found.
         */
        const val ITEM_CALL = "itemcall:"

        /**
         * `implinmacro:Card` for a macro whose rules have the name `Card` and either `impl` or a call of a
         * macro, which may be the one that writes the impl.
         */
        const val IMPL_IN_MACRO = "implinmacro:"

        /** `callinmacro:inner` for a macro whose rules call `inner!`. */
        const val CALL_IN_MACRO = "callinmacro:"

        /** The names of the macros that the tokens of a macro's rules call: `inner` of `inner!(..)`. */
        fun calls(element: PsiElement): Set<String> {
            val calls = LinkedHashSet<String>()
            var name: String? = null
            var afterDollar = false
            PsiTreeUtil.processElements(element) { leaf ->
                val type = leaf.node.elementType
                if (leaf.firstChild == null && type !== com.intellij.psi.TokenType.WHITE_SPACE && type !in RtTokens.COMMENTS) {
                    if (type === RtTokens.BANG) name?.let { calls += it }
                    name = if (type === RtTokens.IDENTIFIER && !afterDollar) leaf.text else null
                    afterDollar = type === RtTokens.DOLLAR
                }
                true
            }
            return calls
        }

        /** The names in the tokens of a macro's rules or of a call, without `$variables`, and whether `impl` is among the tokens. */
        fun words(element: PsiElement): Pair<Set<String>, Boolean> {
            val words = LinkedHashSet<String>()
            var hasImpl = false
            var afterDollar = false
            PsiTreeUtil.processElements(element) { leaf ->
                if (leaf.firstChild == null) {
                    val type = leaf.node.elementType
                    if (type === RtTokens.IMPL) hasImpl = true
                    if (type === RtTokens.IDENTIFIER && !afterDollar) words += leaf.text
                    if (type !== com.intellij.psi.TokenType.WHITE_SPACE) afterDollar = type === RtTokens.DOLLAR
                }
                true
            }
            return words to hasImpl
        }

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
