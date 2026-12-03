package com.larv.ide.infrastructure.database;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DatabaseConnectionTest {

    @Test
    public void sqliteDefaultsAreUsable() {
        DatabaseConnection connection = DatabaseConnection.sqlite("");
        assertEquals(DatabaseConnection.Engine.SQLITE, connection.engine);
        assertEquals("database.db", connection.sqlitePathOrDefault());
        assertEquals("sqlite", connection.clientPackage());
        assertEquals("sqlite3", connection.clientBinary());
        assertNull(connection.validate());
        assertFalse(connection.hasPassword());
    }

    @Test
    public void sqliteDropsLeadingWhitespace() {
        assertEquals("data/app.db",
            DatabaseConnection.sqlite("  data/app.db  ").sqlitePath);
    }

    @Test
    public void postgresValidationRejectsMissingFields() {
        assertTrue(DatabaseConnection.postgres("localhost", "5432", "", "app", "")
            .validate().contains("user"));
        assertTrue(DatabaseConnection.postgres("localhost", "5432", "postgres", "", "")
            .validate().contains("database"));
        assertTrue(DatabaseConnection.postgres("localhost", "not-a-port", "postgres",
            "app", "").validate().contains("number"));
        assertTrue(DatabaseConnection.postgres("localhost", "70000", "postgres",
            "app", "").validate().contains("65535"));
    }

    @Test
    public void postgresAcceptsACompleteProfile() {
        DatabaseConnection connection = DatabaseConnection.postgres(
            "db.example.com", "5432", "student", "grades", "secret");
        assertNull(connection.validate());
        assertEquals("postgresql", connection.clientPackage());
        assertEquals("psql", connection.clientBinary());
        assertTrue(connection.hasPassword());
    }

    @Test
    public void postgresDefaultsFillPortAndHost() {
        DatabaseConnection connection = new DatabaseConnection(
            DatabaseConnection.Engine.POSTGRESQL, "", "", "", "postgres", "app", "");
        assertEquals("127.0.0.1", connection.hostOrDefault());
        assertEquals("5432", connection.portOrDefault());
        assertNull(connection.validate());
    }

    @Test
    public void describeNeverLeaksThePassword() {
        DatabaseConnection connection = DatabaseConnection.postgres(
            "localhost", "5432", "postgres", "grades", "super-secret");
        assertFalse(connection.describe().contains("super-secret"));
        assertFalse(connection.toString().contains("super-secret"));
        assertTrue(connection.describe().contains("postgres"));
        assertTrue(connection.describe().contains("grades"));
    }

    @Test
    public void engineParsingIsForgiving() {
        assertEquals(DatabaseConnection.Engine.POSTGRESQL,
            DatabaseConnection.parseEngine(" postgresql "));
        assertEquals(DatabaseConnection.Engine.SQLITE,
            DatabaseConnection.parseEngine("nonsense"));
        assertEquals(DatabaseConnection.Engine.SQLITE,
            DatabaseConnection.parseEngine(null));
    }
}
