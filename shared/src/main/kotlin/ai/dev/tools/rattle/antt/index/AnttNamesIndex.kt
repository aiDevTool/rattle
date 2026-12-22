package ai.dev.tools.rattle.antt.index

import ai.dev.tools.rattle.antt.psi.AnttDefinedName
import ai.dev.tools.rattle.antt.psi.AnttFile
import ai.dev.tools.rattle.lang.AnttFileType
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
 * Which AnTT file declares what: `name:map` for anything called `map`, and `type:List` for a data type or a
 * record. A new name after `as` and a `mod B` line of another file's module declare nothing.
 */
class AnttNamesIndex : ScalarIndexExtension<String>() {
    override fun getName(): ID<String, Void> = NAME

    override fun getIndexer(): DataIndexer<String, Void, FileContent> = DataIndexer { content ->
        val keys = HashMap<String, Void?>()
        val file = content.psiFile as? AnttFile
        if (file != null) {
            for (name in PsiTreeUtil.findChildrenOfType(file, AnttDefinedName::class.java)) {
                if (!declares(name)) continue
                keys[ANY + name.name] = null
                if (name.kind == "data" || name.kind == "record") keys[TYPE + name.name] = null
            }
        }
        keys
    }

    override fun getKeyDescriptor(): KeyDescriptor<String> = EnumeratorStringDescriptor.INSTANCE

    override fun getVersion(): Int = 1

    override fun getInputFilter(): FileBasedIndex.InputFilter = DefaultFileTypeSpecificInputFilter(AnttFileType)

    override fun dependsOnFileContent(): Boolean = true

    companion object {
        val NAME: ID<String, Void> = ID.create("rattle.antt.names")
        const val ANY = "name:"
        const val TYPE = "type:"

        /** Whether a name is a declaration of its own file. */
        fun declares(name: AnttDefinedName): Boolean = !name.isAlias && !name.isModuleLine

        fun files(project: Project, key: String, scope: GlobalSearchScope = GlobalSearchScope.allScope(project)): Collection<VirtualFile> {
            if (DumbService.isDumb(project)) return emptyList()
            return FileBasedIndex.getInstance().getContainingFiles(NAME, key, scope)
        }
    }
}
