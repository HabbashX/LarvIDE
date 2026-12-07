package com.larv.ide.infrastructure.agent;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;

public class AgentSystemPromptTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static void write(File file, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes("UTF-8"));
        }
    }

    @Test
    public void includesProjectRulesFromTheRoot() throws Exception {
        File root = temp.newFolder("project");
        write(new File(root, ".larvrules"), "Always write Javadoc. Use 4 spaces.");
        String prompt = AgentSystemPrompt.build(root);
        assertTrue(prompt.contains("Project rules written by the user"));
        assertTrue(prompt.contains("Always write Javadoc. Use 4 spaces."));
    }

    @Test
    public void combinesConventionFilesInPriorityOrder() throws Exception {
        File root = temp.newFolder("project");
        write(new File(root, "AGENTS.md"), "agents rule");
        write(new File(root, "LARV.md"), "larv rule");
        String prompt = AgentSystemPrompt.build(root);
        int larv = prompt.indexOf("larv rule");
        int agents = prompt.indexOf("agents rule");
        assertTrue(prompt.contains("# LARV.md"));
        assertTrue(prompt.contains("# AGENTS.md"));
        assertTrue(larv >= 0 && agents > larv);
    }

    @Test
    public void noRulesNoSection() throws Exception {
        File root = temp.newFolder("project");
        String prompt = AgentSystemPrompt.build(root);
        assertFalse(prompt.contains("Project rules written by the user"));
    }

    @Test
    public void truncatesVeryLongRules() throws Exception {
        File root = temp.newFolder("project");
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 1500; i++) longText.append("rule ").append(i).append('\n');
        write(new File(root, ".larvrules"), longText.toString());
        String prompt = AgentSystemPrompt.build(root);
        assertTrue(prompt.contains("Project rules written by the user"));
        assertTrue(prompt.length() < longText.length());
        assertTrue(prompt.contains("…"));
    }
}
