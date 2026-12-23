package ai.dev.tools.rattle.lang

import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object RattleFileType : LanguageFileType(RattleLanguage) {
    override fun getName(): String = "Rattle"

    override fun getDescription(): String = RattleSharedBundle.message("file.type.rattle.source.file")

    override fun getDefaultExtension(): String = "rt"

    override fun getIcon(): Icon = RattleIcons.RATTLE_FILE
}

object AnttFileType : LanguageFileType(AnttLanguage) {
    override fun getName(): String = "AnTT"

    override fun getDescription(): String = RattleSharedBundle.message("file.type.antt.specifications.and.proofs")

    override fun getDefaultExtension(): String = "antt"

    override fun getIcon(): Icon = RattleIcons.ANTT_FILE
}
