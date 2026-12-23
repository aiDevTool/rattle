package ai.dev.tools.rattle.ide

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.maddyhome.idea.copyright.CopyrightProfile
import com.maddyhome.idea.copyright.psi.UpdateCopyrightFactory
import com.maddyhome.idea.copyright.util.FileTypeUtil

/** Code | Update Copyright for the two languages: the notice is the comments at a file's top. */
class RattleCopyrightTest : BasePlatformTestCase() {
    private fun update(name: String, text: String): String {
        val file = myFixture.configureByText(name, text)
        assertTrue("$name has no updater", FileTypeUtil.isSupportedFile(file))
        val profile = CopyrightProfile("test")
        profile.notice = "Copyright 2026 Shapes Ltd"
        val update = UpdateCopyrightFactory.createUpdateCopyright(project, myFixture.module, file, profile)!!
        update.prepare()
        WriteCommandAction.runWriteCommandAction(project) { update.complete() }
        return myFixture.editor.document.text
    }

    fun `test a notice is added to a file of Rattle`() {
        val text = update("lib.rt", "fn f() {}\n")
        assertTrue(text, text.contains("Copyright 2026 Shapes Ltd") && text.endsWith("fn f() {}\n"))
        assertTrue(text, text.lines().first().let { it.startsWith("//") || it.startsWith("/*") })
    }

    fun `test a notice of a file of Rattle is replaced`() {
        val text = update("lib.rt", "// Copyright 2020 Old Ltd\n\n//! The crate.\nfn f() {}\n")
        assertTrue(text, "Old Ltd" !in text && text.contains("Copyright 2026 Shapes Ltd") && text.contains("//! The crate.\nfn f() {}\n"))
    }

    fun `test a notice is added to a file of AnTT`() {
        val text = update("Lib.antt", "mod Lib where\n")
        assertTrue(text, text.contains("Copyright 2026 Shapes Ltd") && text.endsWith("mod Lib where\n"))
        assertTrue(text, text.lines().first().let { it.startsWith("--") || it.startsWith("{-") })
    }

    fun `test a notice of a file of AnTT is replaced`() {
        val text = update("Lib.antt", "-- Copyright 2020 Old Ltd\n\nmod Lib where\n")
        assertTrue(text, "Old Ltd" !in text && text.contains("Copyright 2026 Shapes Ltd") && text.endsWith("mod Lib where\n"))
    }
}
