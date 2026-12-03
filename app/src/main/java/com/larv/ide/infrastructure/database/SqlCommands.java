package com.larv.ide.infrastructure.database;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Builds the shell commands that run SQL through the real {@code sqlite3} or
 * {@code psql} binaries in the Linux prefix. Pure Java (no Android imports)
 * except for filesystem writes, so the command shape is unit-testable.
 *
 * <p>PostgreSQL passwords are never placed on the command line. When a
 * password is stored it is written to a project-local {@code .larv/pgpass}
 * file and passed through {@code PGPASSFILE}, so the banner and logs stay
 * free of secrets.</p>
 */
public final class SqlCommands {

    private SqlCommands() {
    }

    /** Directory name (inside the project) that holds local secret files. */
    public static final String SECRET_DIR = ".larv";
    public static final String PGPASS_FILE = "pgpass";

    /** Execute a {@code .sql} file, streaming its output to the console. */
    public static List<String> runFile(DatabaseConnection connection, File projectRoot,
                                       File sqlFile) {
        String base = guard(connection);
        if (connection.engineOrDefault() == DatabaseConnection.Engine.POSTGRESQL) {
            StringBuilder cmd = new StringBuilder(base);
            File pgpass = pgpassFile(projectRoot);
            if (connection.hasPassword() && pgpass.exists()) {
                cmd.append("chmod 600 ").append(q(pgpass.getAbsolutePath()))
                    .append(" 2>/dev/null; ")
                    .append("PGPASSFILE=").append(q(pgpass.getAbsolutePath())).append(' ');
            }
            cmd.append("psql -h ").append(q(connection.hostOrDefault()))
                .append(" -p ").append(q(connection.portOrDefault()))
                .append(" -U ").append(q(connection.user))
                .append(" -d ").append(q(connection.database))
                .append(" -v ON_ERROR_STOP=1")
                .append(" -f ").append(q(sqlFile.getAbsolutePath()));
            return shell(cmd.toString());
        }
        String db = sqliteDbPath(connection, projectRoot);
        return shell(base + "sqlite3 " + q(db) + " < " + q(sqlFile.getAbsolutePath()));
    }

    /** Open an interactive console for the connection. */
    public static List<String> console(DatabaseConnection connection, File projectRoot) {
        String base = guard(connection);
        if (connection.engineOrDefault() == DatabaseConnection.Engine.POSTGRESQL) {
            StringBuilder cmd = new StringBuilder(base);
            File pgpass = pgpassFile(projectRoot);
            if (connection.hasPassword() && pgpass.exists()) {
                cmd.append("chmod 600 ").append(q(pgpass.getAbsolutePath()))
                    .append(" 2>/dev/null; ")
                    .append("PGPASSFILE=").append(q(pgpass.getAbsolutePath())).append(' ');
            }
            cmd.append("psql -h ").append(q(connection.hostOrDefault()))
                .append(" -p ").append(q(connection.portOrDefault()))
                .append(" -U ").append(q(connection.user))
                .append(" -d ").append(q(connection.database));
            return shell(cmd.toString());
        }
        String db = sqliteDbPath(connection, projectRoot);
        return shell(base + "sqlite3 " + q(db));
    }

    /**
     * Writes {@code .larv/pgpass} for PostgreSQL and returns it (or null when
     * there is no password/server to write). Safe to call for SQLite.
     */
    public static File writePgpass(DatabaseConnection connection, File projectRoot) {
        if (connection == null || projectRoot == null
            || connection.engineOrDefault() != DatabaseConnection.Engine.POSTGRESQL
            || !connection.hasPassword()) {
            return null;
        }
        File dir = new File(projectRoot, SECRET_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        File file = new File(dir, PGPASS_FILE);
        String line = escapePgpass(connection.hostOrDefault()) + ":"
            + escapePgpass(connection.portOrDefault()) + ":"
            + escapePgpass(connection.database) + ":"
            + escapePgpass(connection.user) + ":"
            + escapePgpass(connection.password) + "\n";
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
        // Best effort: keep the file private where the filesystem allows it.
        //noinspection ResultOfMethodCallIgnored
        file.setReadable(false, false);
        //noinspection ResultOfMethodCallIgnored
        file.setReadable(true, true);
        return file;
    }

    public static File pgpassFile(File projectRoot) {
        return projectRoot == null ? null
            : new File(new File(projectRoot, SECRET_DIR), PGPASS_FILE);
    }

    /** Absolute path to the SQLite database, resolving relative paths. */
    public static String sqliteDbPath(DatabaseConnection connection, File projectRoot) {
        String path = connection.sqlitePathOrDefault();
        File file = new File(path);
        if (!file.isAbsolute() && projectRoot != null) {
            file = new File(projectRoot, path);
        }
        return file.getAbsolutePath();
    }

    /** A shell guard that prints the exact package to install when missing. */
    static String guard(DatabaseConnection connection) {
        String binary = connection.clientBinary();
        String pkg = connection.clientPackage();
        return "command -v " + binary + " >/dev/null 2>&1 || { echo '"
            + binary + " is not installed. Open Packages → Databases and install "
            + pkg + ".'; exit 127; }; ";
    }

    static List<String> shell(String script) {
        return Arrays.asList("bash", "-c", script);
    }

    static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** libpq pgpass escaping: backslash then colon. */
    static String escapePgpass(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace(":", "\\:");
    }
}
