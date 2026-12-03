package com.larv.ide.infrastructure.database;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class SqlCommandsTest {

    private static File tempProject() throws Exception {
        Path root = Files.createTempDirectory("larv-sql-test");
        return root.toFile();
    }

    private static String script(List<String> command) {
        assertEquals("bash", command.get(0));
        assertEquals("-c", command.get(1));
        return command.get(2);
    }

    @Test
    public void sqliteRunUsesSqlite3AndQuotesPaths() throws Exception {
        File root = tempProject();
        File sql = new File(root, "schema.sql");
        Files.write(sql.toPath(), "SELECT 1;".getBytes(StandardCharsets.UTF_8));

        String script = script(SqlCommands.runFile(
            DatabaseConnection.sqlite("app.db"), root, sql));

        assertTrue(script.contains("sqlite3"));
        assertTrue(script.contains("app.db"));
        assertTrue(script.contains("<"));
        assertTrue(script.contains("command -v sqlite3"));
        // The guard tells the user which package to install.
        assertTrue(script.contains("sqlite"));
    }

    @Test
    public void postgresRunNeverPutsThePasswordOnTheCommandLine() throws Exception {
        File root = tempProject();
        File sql = new File(root, "schema.sql");
        Files.write(sql.toPath(), "SELECT 1;".getBytes(StandardCharsets.UTF_8));

        DatabaseConnection connection = DatabaseConnection.postgres(
            "db.example.com", "5432", "student", "grades", "top-secret");
        SqlCommands.writePgpass(connection, root);

        String script = script(SqlCommands.runFile(connection, root, sql));
        assertFalse(script.contains("top-secret"));
        assertTrue(script.contains("psql"));
        assertTrue(script.contains("PGPASSFILE"));
        assertTrue(script.contains("db.example.com"));
        assertTrue(script.contains("grades"));
    }

    @Test
    public void consoleCommandsMatchTheEngine() throws Exception {
        File root = tempProject();

        String sqlite = script(SqlCommands.console(
            DatabaseConnection.sqlite("notes.db"), root));
        assertTrue(sqlite.contains("sqlite3"));
        assertTrue(sqlite.contains("notes.db"));
        assertFalse(sqlite.contains("psql"));

        String postgres = script(SqlCommands.console(
            DatabaseConnection.postgres("localhost", "5432", "postgres", "app", ""), root));
        assertTrue(postgres.contains("psql"));
        assertFalse(postgres.contains("sqlite3"));
    }

    @Test
    public void pgpassIsWrittenWithLibpqEscaping() throws Exception {
        File root = tempProject();
        DatabaseConnection connection = DatabaseConnection.postgres(
            "localhost", "5432", "user", "my:db", "pa:ss\\word");

        File pgpass = SqlCommands.writePgpass(connection, root);
        assertNotNull(pgpass);
        assertTrue(pgpass.isFile());

        String line = new String(Files.readAllBytes(pgpass.toPath()),
            StandardCharsets.UTF_8).trim();
        assertEquals("localhost:5432:my\\:db:user:pa\\:ss\\\\word", line);
    }

    @Test
    public void pgpassIsSkippedWithoutAPasswordOrForSqlite() throws Exception {
        File root = tempProject();
        assertNull(SqlCommands.writePgpass(DatabaseConnection.sqlite("app.db"), root));
        assertNull(SqlCommands.writePgpass(DatabaseConnection.postgres(
            "localhost", "5432", "postgres", "app", ""), root));
        assertNull(SqlCommands.writePgpass(null, root));
    }

    @Test
    public void relativeSqlitePathsResolveAgainstTheProject() throws Exception {
        File root = tempProject();
        String resolved = SqlCommands.sqliteDbPath(
            DatabaseConnection.sqlite("data/app.db"), root);
        assertTrue(resolved.endsWith("data" + File.separator + "app.db")
            || resolved.endsWith("data/app.db"));
        assertTrue(new File(resolved).isAbsolute());
    }

    @Test
    public void shellQuotingEscapesSingleQuotes() {
        assertEquals("'it'\\''s'", SqlCommands.q("it's"));
        assertEquals("''", SqlCommands.q(""));
    }

    @Test
    public void guardNamesTheInstallablePackage() {
        assertTrue(SqlCommands.guard(DatabaseConnection.sqlite("app.db"))
            .contains("sqlite"));
        assertTrue(SqlCommands.guard(DatabaseConnection.postgres(
            "localhost", "5432", "postgres", "app", "")).contains("postgresql"));
    }
}
