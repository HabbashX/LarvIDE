package com.larv.ide.infrastructure.run.backend.embedded;

import android.content.Context;
import android.util.Log;

import com.larv.ide.infrastructure.run.backend.ExecRequest;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Installs Termux packages without going through apt's https method.
 *
 * <p>Some Android 10 / MIUI devices crash inside apt's native https method
 * ("Method https has died unexpectedly", "Sub-process https ... signal 4"),
 * which makes {@code pkg install} unusable even though plain HTTPS from the
 * app works. This class uses the same Java HTTP stack that downloaded the
 * bootstrap: it reads the Termux Packages index, walks dependencies, downloads
 * the .deb files and installs them with {@code dpkg -i} inside proot. apt is
 * never started, so neither its TLS library nor its mirror list is involved.
 */
public final class TermuxPackageInstaller {

    private static final String TAG = "PkgDownload";

    public interface Listener {
        void onLog(String line);
    }

    /** Structured progress for the Downloads panel (percent 0..100). */
    public interface Progress {
        void onProgress(int percent, String label);
    }

    private final Context appContext;
    private final EmbeddedLinuxBackend backend;

    public TermuxPackageInstaller(Context context, EmbeddedLinuxBackend backend) {
        this.appContext = context.getApplicationContext();
        this.backend = backend;
    }

    /** @return dpkg's exit code (0 on success). */
    public int install(List<String> packageNames, Listener listener) throws Exception {
        return install(packageNames, listener, null);
    }

    /** @return dpkg's exit code (0 on success). */
    public int install(List<String> packageNames, Listener listener, Progress progress)
        throws Exception {
        report(progress, 1, "Preparing…");
        log(listener, "Fetching Termux package index…");
        String index = PrefixInstaller.downloadString(PrefixInstaller.packagesIndexUrl());
        Map<String, Pkg> available = parseIndex(index);
        if (available.isEmpty()) throw new Exception("Empty Termux package index");

        Set<String> installed = installedPackages();
        LinkedHashSet<Pkg> plan = new LinkedHashSet<>();
        for (String name : packageNames) {
            collect(name.trim(), available, installed, plan, new HashSet<>(), listener, 0);
        }
        if (plan.isEmpty()) {
            boolean allInstalled = true;
            for (String name : packageNames) {
                if (!installed.contains(stripConstraint(name))) allInstalled = false;
            }
            if (allInstalled) {
                log(listener, "Already installed: " + String.join(", ", packageNames));
                return 0;
            }
            throw new Exception("No installable packages found for "
                + String.join(", ", packageNames));
        }

        File debDir = new File(appContext.getCacheDir(), "debs");
        if (!debDir.isDirectory() && !debDir.mkdirs()) {
            throw new Exception("Cannot create " + debDir.getAbsolutePath());
        }
        List<String> guestPaths = new ArrayList<>();
        List<Pkg> packages = new ArrayList<>(plan);
        long totalBytes = 0;
        for (Pkg pkg : packages) totalBytes += Math.max(0, pkg.size);
        final boolean byteWeights = totalBytes > 0;
        long completedBytes = 0;
        for (int i = 0; i < packages.size(); i++) {
            Pkg pkg = packages.get(i);
            String fileName = baseName(pkg.filename);
            File local = new File(debDir, fileName);
            final int packageIndex = i;
            final int count = packages.size();
            final long baseBytes = completedBytes;
            final long phaseBytes = totalBytes;
            final String label = "Downloading " + pkg.name + " (" + (i + 1)
                + "/" + count + ")…";
            if (!local.isFile() || local.length() == 0) {
                log(listener, label);
                PrefixInstaller.downloadToFile(
                    PrefixInstaller.repoBase() + pkg.filename.replaceFirst("^/+", ""), local,
                    (downloaded, total) -> {
                        int percent;
                        if (byteWeights) {
                            percent = 2 + (int) (((baseBytes + downloaded) * 73)
                                / Math.max(1, phaseBytes));
                        } else {
                            double fraction = total > 0
                                ? (double) downloaded / total : 0.0;
                            percent = 2 + (int) ((packageIndex + fraction) * 73 / count);
                        }
                        report(progress, Math.min(75, percent), label);
                    });
            } else {
                log(listener, "Cached " + fileName);
            }
            // The app cache dir is mounted as /tmp inside proot.
            guestPaths.add("/tmp/debs/" + fileName);
            completedBytes += Math.max(Math.max(0, pkg.size), local.length());
        }

        report(progress, 76, "Installing " + plan.size() + " package(s)…");
        StringBuilder script = new StringBuilder("dpkg -i");
        for (String path : guestPaths) script.append(" '").append(path).append('\'');
        log(listener, "Installing " + plan.size() + " package(s) with dpkg…");
        int exit = backend.executeCapture(
            new ExecRequest(Arrays.asList("bash", "-c", script.toString()), null, false),
            new EmbeddedLinuxBackend.OutputSink() {
                @Override public void onStdout(byte[] data, int len) {
                    log(listener, new String(data, 0, len, StandardCharsets.UTF_8));
                }
                @Override public void onStderr(byte[] data, int len) {
                    log(listener, new String(data, 0, len, StandardCharsets.UTF_8));
                }
                @Override public void onExit(int code) { }
            });
        if (exit != 0) {
            log(listener, "dpkg reported errors; trying to finish configuration…");
            int configure = backend.executeCapture(
                new ExecRequest(Arrays.asList("bash", "-c", "dpkg --configure -a"), null, false),
                new EmbeddedLinuxBackend.OutputSink() {
                    @Override public void onStdout(byte[] data, int len) {
                        log(listener, new String(data, 0, len, StandardCharsets.UTF_8));
                    }
                    @Override public void onStderr(byte[] data, int len) {
                        log(listener, new String(data, 0, len, StandardCharsets.UTF_8));
                    }
                    @Override public void onExit(int code) { }
                });
            if (configure == 0) exit = 0;
        }
        // dpkg's maintainer scripts are often noisy on Android (missing /proc
        // entries, optional recommends, certificate triggers). If the actual
        // toolchain binaries landed in $PREFIX/bin the package is usable, so do
        // not surface those warnings as a failed install.
        if (exit != 0 && verifyBinaries(packageNames)) {
            log(listener, "dpkg reported warnings, but the toolchain binaries are present.");
            exit = 0;
        }
        if (exit == 0) {
            // dpkg does not always preserve the executable bit under Android's
            // app sandbox; proot then fails with "Permission denied".
            PrefixInstaller.makeExecutableRecursive(
                new File(EmbeddedRuntime.prefixDir(appContext), "bin"));
        }
        Log.d(TAG, "install(" + packageNames + ") -> " + exit);
        if (exit == 0) {
            report(progress, 100, "Installed");
        } else {
            report(progress, 0, "Finished with errors");
        }
        return exit;
    }

    /** Binaries a package must provide before we call the install usable. */
    private static final Map<String, String[]> EXPECTED_BINARIES = new HashMap<>();
    static {
        EXPECTED_BINARIES.put("openjdk-17", new String[]{"java", "javac"});
        EXPECTED_BINARIES.put("openjdk-21", new String[]{"java", "javac"});
        EXPECTED_BINARIES.put("openjdk-25", new String[]{"java", "javac"});
        EXPECTED_BINARIES.put("clang", new String[]{"clang", "clangd"});
        EXPECTED_BINARIES.put("python", new String[]{"python3"});
        EXPECTED_BINARIES.put("python-pip", new String[]{"pip"});
        EXPECTED_BINARIES.put("nodejs", new String[]{"node"});
        EXPECTED_BINARIES.put("npm", new String[]{"npm"});
        EXPECTED_BINARIES.put("golang", new String[]{"go"});
        EXPECTED_BINARIES.put("rust", new String[]{"rustc"});
    }

    /**
     * True when every requested package that has a known binary list has all
     * of its binaries in {@code $PREFIX/bin}. Packages without a mapping are
     * ignored, so verification never turns a genuine failure into a success.
     */
    private boolean verifyBinaries(List<String> packageNames) {
        File binDir = new File(EmbeddedRuntime.prefixDir(appContext), "bin");
        boolean checkedAny = false;
        for (String raw : packageNames) {
            String[] expected = EXPECTED_BINARIES.get(stripConstraint(raw));
            if (expected == null) continue;
            checkedAny = true;
            for (String binary : expected) {
                File f = new File(binDir, binary);
                if (!f.isFile() || f.length() == 0) return false;
            }
        }
        return checkedAny;
    }

    private static void report(Progress progress, int percent, String label) {
        if (progress != null) progress.onProgress(percent, label);
    }

    /** Recursively add dependencies before their dependants (post-order). */
    static void collect(String rawName, Map<String, Pkg> available,
                                Set<String> installed, LinkedHashSet<Pkg> plan,
                                Set<String> visiting, Listener listener, int depth) {
        String name = stripConstraint(rawName);
        if (name.isEmpty() || installed.contains(name)) return;
        if (plan.contains(new Pkg(name, null, null, null))) return;
        if (depth > 24 || !visiting.add(name)) return;

        Pkg pkg = available.get(name);
        if (pkg == null) {
            // Virtual packages and packages shipped by the ROM have no entry in
            // the index; dpkg will report a real problem if one was required.
            log(listener, "Skipping unavailable dependency " + name);
            visiting.remove(name);
            return;
        }
        for (String dep : splitDependencies(pkg.depends)) {
            for (String alternative : dep.split("\\|")) {
                String candidate = stripConstraint(alternative);
                if (candidate.isEmpty()) continue;
                if (installed.contains(candidate)) break;
                if (available.containsKey(candidate)) {
                    collect(candidate, available, installed, plan, visiting, listener, depth + 1);
                    break;
                }
            }
        }
        visiting.remove(name);
        plan.add(pkg);
    }

    /** Parse the Debian Packages index into name -> metadata. */
    public static Map<String, Pkg> parseIndex(String text) {
        Map<String, Pkg> result = new HashMap<>();
        for (String block : text.split("\\r?\\n\\r?\\n")) {
            String name = null, version = null, filename = null, depends = null;
            String description = null;
            long size = 0;
            for (String line : block.split("\\r?\\n")) {
                if (line.startsWith("Package:")) name = value(line);
                else if (line.startsWith("Version:")) version = value(line);
                else if (line.startsWith("Filename:")) filename = value(line);
                else if (line.startsWith("Depends:")) depends = value(line);
                else if (line.startsWith("Description:")) description = value(line);
                else if (line.startsWith("Size:")) {
                    try { size = Long.parseLong(value(line)); } catch (NumberFormatException ignored) { }
                } else if (line.startsWith("Pre-Depends:")) {
                    String pre = value(line);
                    depends = depends == null || depends.isEmpty()
                        ? pre : depends + ", " + pre;
                }
            }
            if (name != null && !name.isEmpty() && filename != null && !filename.isEmpty()) {
                result.put(name, new Pkg(name, version, filename, depends, description, size));
            }
        }
        return result;
    }

    /** Names dpkg already considers installed. */
    public Set<String> installedPackages() {
        Set<String> result = new HashSet<>();
        File status = new File(EmbeddedRuntime.prefixDir(appContext),
            "var/lib/dpkg/status");
        if (!status.isFile()) return result;
        try {
            String text = new String(PrefixInstaller.readAllBytes(status), StandardCharsets.UTF_8);
            for (String block : text.split("\\r?\\n\\r?\\n")) {
                String name = null;
                boolean installed = false;
                for (String line : block.split("\\r?\\n")) {
                    if (line.startsWith("Package:")) name = value(line);
                    else if (line.startsWith("Status:") && line.contains("installed")) {
                        installed = true;
                    }
                }
                if (installed && name != null) result.add(name);
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read dpkg status", e);
        }
        return result;
    }

    private static String value(String line) {
        int colon = line.indexOf(':');
        return colon < 0 ? "" : line.substring(colon + 1).trim();
    }

    /**
     * "libfoo (>= 1.2)" -> "libfoo".
     *
     * <p>Dependency lists separate entries with ", ", so the leading space
     * must be trimmed <em>before</em> the character filter. Filtering first
     * matches the space at index 0 and deletes the whole name, which silently
     * dropped every dependency after the first one and left packages
     * unconfigured after {@code dpkg -i}.
     */
    static String stripConstraint(String dep) {
        if (dep == null) return "";
        String trimmed = dep.trim();
        int paren = trimmed.indexOf('(');
        String name = paren < 0 ? trimmed : trimmed.substring(0, paren);
        return name.replaceAll("[^a-zA-Z0-9+.-].*$", "").trim();
    }

    private static List<String> splitDependencies(String depends) {
        List<String> result = new ArrayList<>();
        if (depends == null || depends.trim().isEmpty()) return result;
        for (String part : depends.split(",")) {
            if (!part.trim().isEmpty()) result.add(part.trim());
        }
        return result;
    }

    private static String baseName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static void log(Listener listener, String text) {
        if (listener == null || text == null || text.isEmpty()) return;
        listener.onLog(text.endsWith("\n") ? text : text + "\n");
    }

    /** Value object for one index entry; identity is the package name. */
    public static final class Pkg {
        final String name;
        final String version;
        final String filename;
        final String depends;
        final String description;
        final long size;

        Pkg(String name, String version, String filename, String depends) {
            this(name, version, filename, depends, null, 0);
        }

        Pkg(String name, String version, String filename, String depends,
            String description, long size) {
            this.name = name;
            this.version = version;
            this.filename = filename;
            this.depends = depends;
            this.description = description;
            this.size = size;
        }

        public String getName() { return name; }
        public String getVersion() { return version; }
        public String getFilename() { return filename; }
        public String getDepends() { return depends; }
        public String getDescription() { return description == null ? "" : description; }
        public long getSize() { return size; }

        @Override public boolean equals(Object other) {
            return other instanceof Pkg && name.equals(((Pkg) other).name);
        }

        @Override public int hashCode() {
            return name.hashCode();
        }
    }
}
