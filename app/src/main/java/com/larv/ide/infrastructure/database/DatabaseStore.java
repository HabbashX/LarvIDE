package com.larv.ide.infrastructure.database;

import android.content.SharedPreferences;

import java.io.File;

/**
 * Persists one {@link DatabaseConnection} per project in the shared
 * {@code larv_ide} preferences, so the run path can read it through
 * {@code RunDispatcher.Host#prefs()} without another Android dependency.
 */
public final class DatabaseStore {

    private static final String PREFIX = "db_connection_";
    private static final String ENGINE = "_engine";
    private static final String SQLITE = "_sqlite";
    private static final String HOST = "_host";
    private static final String PORT = "_port";
    private static final String USER = "_user";
    private static final String DATABASE = "_database";
    private static final String PASSWORD = "_password";

    private DatabaseStore() {
    }

    private static String key(File projectRoot) {
        return PREFIX + (projectRoot == null ? "" : projectRoot.getAbsolutePath());
    }

    /** Load the stored connection, or a sensible SQLite default. */
    public static DatabaseConnection load(SharedPreferences prefs, File projectRoot) {
        if (prefs == null) return DatabaseConnection.sqlite("database.db");
        String key = key(projectRoot);
        DatabaseConnection.Engine engine =
            DatabaseConnection.parseEngine(prefs.getString(key + ENGINE, null));
        return new DatabaseConnection(
            engine,
            prefs.getString(key + SQLITE, "database.db"),
            prefs.getString(key + HOST, "127.0.0.1"),
            prefs.getString(key + PORT, "5432"),
            prefs.getString(key + USER, ""),
            prefs.getString(key + DATABASE, ""),
            prefs.getString(key + PASSWORD, ""));
    }

    public static void save(SharedPreferences prefs, File projectRoot,
                            DatabaseConnection connection) {
        if (prefs == null || connection == null) return;
        String key = key(projectRoot);
        prefs.edit()
            .putString(key + ENGINE, connection.engine.name())
            .putString(key + SQLITE, connection.sqlitePath)
            .putString(key + HOST, connection.host)
            .putString(key + PORT, connection.port)
            .putString(key + USER, connection.user)
            .putString(key + DATABASE, connection.database)
            .putString(key + PASSWORD, connection.password)
            .apply();
    }
}
