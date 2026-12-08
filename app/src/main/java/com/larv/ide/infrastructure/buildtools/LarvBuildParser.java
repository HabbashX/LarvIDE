package com.larv.ide.infrastructure.buildtools;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the optional {@code larv.build.json} file from a project root: the
 * entry point, language, extra run arguments, a custom run command and a stdin
 * file. All fields are optional, so a partial or missing file is harmless.
 *
 * <p>Package lives under {@code buildtools}, not {@code build}: the latter is
 * ignored by Git's build/ pattern.</p>
 */
public final class LarvBuildParser {

    /** The parsed run configuration. Every field is optional. */
    public static class BuildSpec {
        public final List<String> runArgs = new ArrayList<>();
        public final List<String> runCommand = new ArrayList<>();
        public String mainClass;
        public String language;
        public String entry;
        public String stdinFile;
    }

    private LarvBuildParser() {
    }

    /** Parses the file, returning an empty spec when a field is absent. */
    public static BuildSpec readBuildSpec(File file) throws Exception {
        StringBuilder text = new StringBuilder();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                text.append(new String(buffer, 0, n, StandardCharsets.UTF_8));
            }
        }
        BuildSpec spec = new BuildSpec();
        JSONObject json = new JSONObject(text.toString());
        spec.mainClass = json.optString("main", null);
        spec.language = json.optString("language", null);
        spec.entry = json.optString("entry", null);

        JSONObject run = json.optJSONObject("run");
        if (run != null) {
            JSONArray args = run.optJSONArray("args");
            if (args != null) {
                for (int i = 0; i < args.length(); i++) {
                    String value = args.getString(i).trim();
                    if (!value.isEmpty()) spec.runArgs.add(value);
                }
            }
            JSONArray cmd = run.optJSONArray("cmd");
            if (cmd != null) {
                for (int i = 0; i < cmd.length(); i++) {
                    String value = cmd.getString(i).trim();
                    if (!value.isEmpty()) spec.runCommand.add(value);
                }
            }
            String stdin = run.optString("stdin", "");
            if (!stdin.isEmpty()) spec.stdinFile = stdin;
        }
        return spec;
    }
}
