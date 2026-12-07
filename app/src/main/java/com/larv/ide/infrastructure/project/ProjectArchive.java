package com.larv.ide.infrastructure.project;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Packs a project directory into a ZIP and restores one, without any Android
 * dependency so the round trip can be unit-tested on the JVM.
 *
 * <p>Extraction is path-traversal safe: an entry may never escape the target
 * directory, so a malicious archive cannot write outside the project folder.</p>
 */
public final class ProjectArchive {

    private static final int BUFFER = 16 * 1024;

    private ProjectArchive() {
    }

    /** A sensible archive name for a project directory. */
    public static String suggestedFileName(File projectDir) {
        String name = projectDir == null ? null : projectDir.getName();
        if (name == null || name.trim().isEmpty()) name = "project";
        return name + ".zip";
    }

    /** Streams every regular file under {@code sourceDir} into {@code out}. */
    public static int zip(File sourceDir, OutputStream out) throws IOException {
        if (sourceDir == null || !sourceDir.isDirectory()) {
            throw new IOException("Not a project directory");
        }
        String root = sourceDir.getCanonicalPath();
        int count = 0;
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            Deque<File> stack = new ArrayDeque<>();
            stack.push(sourceDir);
            byte[] buffer = new byte[BUFFER];
            while (!stack.isEmpty()) {
                File dir = stack.pop();
                File[] children = dir.listFiles();
                if (children == null) continue;
                for (File child : children) {
                    // Never follow links out of the project: canonical path must
                    // stay inside the root (also guards against link loops).
                    String canonical = child.getCanonicalPath();
                    if (!canonical.equals(root)
                        && !canonical.startsWith(root + File.separator)) {
                        continue;
                    }
                    if (child.isDirectory()) {
                        stack.push(child);
                        continue;
                    }
                    if (!child.isFile()) continue;
                    String relative = canonical.substring(root.length() + 1)
                        .replace(File.separatorChar, '/');
                    zip.putNextEntry(new ZipEntry(relative));
                    try (FileInputStream in = new FileInputStream(child)) {
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            zip.write(buffer, 0, read);
                        }
                    }
                    zip.closeEntry();
                    count++;
                }
            }
        }
        return count;
    }

    /** Convenience overload that writes the archive to a file. */
    public static int zipToFile(File sourceDir, File zipFile) throws IOException {
        File parent = zipFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Cannot create " + parent);
        }
        try (FileOutputStream out = new FileOutputStream(zipFile)) {
            return zip(sourceDir, out);
        }
    }

    /**
     * Extracts {@code in} into {@code destDir}, creating it when needed.
     *
     * @return the number of files written
     * @throws IOException when an entry would escape {@code destDir}
     */
    public static int unzip(InputStream in, File destDir) throws IOException {
        if (!destDir.isDirectory() && !destDir.mkdirs()) {
            throw new IOException("Cannot create " + destDir);
        }
        String root = destDir.getCanonicalPath();
        int count = 0;
        byte[] buffer = new byte[BUFFER];
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                File target = new File(destDir, entry.getName());
                String canonical = target.getCanonicalPath();
                if (!canonical.equals(root)
                    && !canonical.startsWith(root + File.separator)) {
                    throw new IOException("Unsafe entry in archive: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    if (!target.isDirectory() && !target.mkdirs()) {
                        throw new IOException("Cannot create " + target);
                    }
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create " + parent);
                }
                try (FileOutputStream out = new FileOutputStream(target)) {
                    int read;
                    while ((read = zip.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                    }
                }
                count++;
            }
        }
        return count;
    }

    /** Free directory inside {@code parent}: {@code name}, {@code name-2}, ... */
    public static File uniqueDirectory(File parent, String name) {
        String safe = name == null ? "project"
            : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (safe.isEmpty()) safe = "project";
        File candidate = new File(parent, safe);
        int suffix = 2;
        while (candidate.exists()) {
            candidate = new File(parent, safe + "-" + suffix++);
        }
        return candidate;
    }
}
