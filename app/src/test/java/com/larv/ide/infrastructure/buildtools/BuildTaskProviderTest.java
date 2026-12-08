package com.larv.ide.infrastructure.buildtools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.larv.ide.infrastructure.projectconfig.ProjectConfig;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class BuildTaskProviderTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static void write(File file, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static boolean hasTask(List<BuildTaskProvider.Task> tasks, String title) {
        for (BuildTaskProvider.Task task : tasks) {
            if (task.title.equals(title)) return true;
        }
        return false;
    }

    @Test
    public void detectsMavenAndListsItsTasks() throws Exception {
        File root = temp.newFolder("maven");
        write(new File(root, "pom.xml"), "<project/>");
        assertEquals("maven", BuildTaskProvider.detectTool(root, null));
        List<BuildTaskProvider.Task> tasks = BuildTaskProvider.tasks(root, null);
        assertTrue(hasTask(tasks, "Compile"));
        assertTrue(hasTask(tasks, "Test"));
        assertTrue(hasTask(tasks, "Package"));
    }

    @Test
    public void readsNpmScripts() throws Exception {
        File root = temp.newFolder("npm");
        write(new File(root, "package.json"),
            "{\"scripts\":{\"build\":\"tsc\",\"start\":\"node index.js\"}}");
        assertEquals("npm", BuildTaskProvider.detectTool(root, null));
        List<BuildTaskProvider.Task> tasks = BuildTaskProvider.tasks(root, null);
        assertTrue(hasTask(tasks, "npm run build"));
        assertTrue(hasTask(tasks, "npm run start"));
    }

    @Test
    public void parsesMakefileTargets() throws Exception {
        File root = temp.newFolder("make");
        write(new File(root, "Makefile"),
            "all: main\n\tcc main.c\n\nmain: main.c\n\tcc -o main main.c\n\n"
                + ".PHONY: all\nclean:\n\trm -f main\n");
        assertEquals("make", BuildTaskProvider.detectTool(root, null));
        List<BuildTaskProvider.Task> tasks = BuildTaskProvider.tasks(root, null);
        assertTrue(hasTask(tasks, "make all"));
        assertTrue(hasTask(tasks, "make main"));
        assertTrue(hasTask(tasks, "make clean"));
        assertFalse(hasTask(tasks, "make .PHONY"));
    }

    @Test
    public void projectConfigWinsOverFiles() throws Exception {
        File root = temp.newFolder("mixed");
        write(new File(root, "pom.xml"), "<project/>");
        ProjectConfig config = new ProjectConfig();
        config.build.tool = "cargo";
        assertEquals("cargo", BuildTaskProvider.detectTool(root, config));
        assertTrue(hasTask(BuildTaskProvider.tasks(root, config), "Build"));
    }

    @Test
    public void emptyProjectHasNoTasks() throws Exception {
        File root = temp.newFolder("empty");
        assertEquals("none", BuildTaskProvider.detectTool(root, null));
        assertTrue(BuildTaskProvider.tasks(root, null).isEmpty());
    }

    @Test
    public void gradlePrefersTheWrapper() throws Exception {
        File root = temp.newFolder("gradle");
        write(new File(root, "build.gradle"), "plugins {}");
        write(new File(root, "gradlew"), "#!/bin/sh");
        List<BuildTaskProvider.Task> tasks = BuildTaskProvider.tasks(root, null);
        assertTrue(hasTask(tasks, "Build"));
        boolean wrapper = false;
        for (BuildTaskProvider.Task task : tasks) {
            if (task.title.equals("Build")) wrapper = task.command.startsWith("sh gradlew");
        }
        assertTrue(wrapper);
    }
}
