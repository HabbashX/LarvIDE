package com.larv.ide.infrastructure.database;

import java.util.Locale;

/**
 * A saved way to reach a database from a project: either a local SQLite file
 * or a PostgreSQL server. Pure Java so it can be unit-tested on the JVM.
 *
 * <p>The password lives only in this object and in the local preference store;
 * {@link #describe()} never includes it, so it is safe to put in status lines
 * and logs.</p>
 */
public final class DatabaseConnection {

    public enum Engine {
        SQLITE("SQLite"),
        POSTGRESQL("PostgreSQL");

        public final String label;

        Engine(String label) {
            this.label = label;
        }
    }

    public final Engine engine;
    /** SQLite database file; relative paths resolve against the project root. */
    public final String sqlitePath;
    public final String host;
    public final String port;
    public final String user;
    public final String database;
    public final String password;

    public DatabaseConnection(Engine engine, String sqlitePath, String host,
                              String port, String user, String database,
                              String password) {
        this.engine = engine == null ? Engine.SQLITE : engine;
        this.sqlitePath = sqlitePath == null ? "" : sqlitePath.trim();
        this.host = host == null ? "" : host.trim();
        this.port = port == null ? "" : port.trim();
        this.user = user == null ? "" : user.trim();
        this.database = database == null ? "" : database.trim();
        this.password = password == null ? "" : password;
    }

    public static DatabaseConnection sqlite(String path) {
        return new DatabaseConnection(Engine.SQLITE, path, "", "", "", "", "");
    }

    public static DatabaseConnection postgres(String host, String port, String user,
                                              String database, String password) {
        return new DatabaseConnection(Engine.POSTGRESQL, "", host, port, user,
            database, password);
    }

    /** Preferred file when the project has no explicit SQLite path. */
    public String sqlitePathOrDefault() {
        return sqlitePath.isEmpty() ? "database.db" : sqlitePath;
    }

    public String hostOrDefault() {
        return host.isEmpty() ? "127.0.0.1" : host;
    }

    public String portOrDefault() {
        return port.isEmpty() ? "5432" : port;
    }

    /** True when a password is stored, so a password file should be written. */
    public boolean hasPassword() {
        return !password.isEmpty();
    }

    /** Short, password-free description for menus and status lines. */
    public String describe() {
        if (engine == Engine.POSTGRESQL) {
            return "PostgreSQL · " + (user.isEmpty() ? "user" : user) + "@"
                + hostOrDefault() + ":" + portOrDefault() + "/"
                + (database.isEmpty() ? "database" : database);
        }
        return "SQLite · " + sqlitePathOrDefault();
    }

    /** Human-readable problem, or {@code null} when the connection is usable. */
    public String validate() {
        if (engine == Engine.SQLITE) {
            return sqlitePathOrDefault().isEmpty() ? "Choose a SQLite database file" : null;
        }
        // Host and port have safe defaults (127.0.0.1:5432), so only a
        // malformed port is rejected here.
        try {
            int p = Integer.parseInt(portOrDefault());
            if (p <= 0 || p > 65535) return "Port must be between 1 and 65535";
        } catch (NumberFormatException e) {
            return "Port must be a number";
        }
        if (user.isEmpty()) return "PostgreSQL user is required";
        if (database.isEmpty()) return "PostgreSQL database name is required";
        return null;
    }

    public Engine engineOrDefault() {
        return engine == null ? Engine.SQLITE : engine;
    }

    /** Package that provides the client binary for this engine. */
    public String clientPackage() {
        return engineOrDefault() == Engine.POSTGRESQL ? "postgresql" : "sqlite";
    }

    public String clientBinary() {
        return engineOrDefault() == Engine.POSTGRESQL ? "psql" : "sqlite3";
    }

    @Override
    public String toString() {
        return describe();
    }

    /** Case-insensitive engine parse used when loading preferences. */
    public static Engine parseEngine(String raw) {
        if (raw == null) return Engine.SQLITE;
        try {
            return Engine.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Engine.SQLITE;
        }
    }
}
