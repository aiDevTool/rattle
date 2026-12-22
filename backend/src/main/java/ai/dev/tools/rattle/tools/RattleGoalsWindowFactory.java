package ai.dev.tools.rattle.tools;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import org.jetbrains.annotations.NotNull;

/**
 * The Rattle Goals window has nothing to show before the first check, so it starts out unavailable.
 * It is written in Java so that it overrides only these two methods: a Kotlin class would also carry a
 * copy of each default method of the interface, the deprecated ones among them.
 */
public final class RattleGoalsWindowFactory implements ToolWindowFactory {
    @Override
    public boolean shouldBeAvailable(@NotNull Project project) {
        return false;
    }

    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        RattleGoals.Report report = RattleGoals.Companion.of(project).getCurrent();
        if (report != null) RattleGoalsWindow.fill(project, toolWindow, report);
    }
}
