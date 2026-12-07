package com.larv.ide.infrastructure.database;

import java.util.ArrayList;
import java.util.List;

/**
 * The shape of a database for the explorer and the ER diagram: tables with
 * their columns (name, type, primary key) and foreign keys.
 *
 * <p>Pure Java: text output from {@code sqlite3} or {@code psql} is turned into
 * this model here, so the parsing is unit-testable without a device.</p>
 */
public final class DatabaseSchema {

    public static final class Column {
        public final String name;
        public final String type;
        public final boolean primaryKey;

        public Column(String name, String type, boolean primaryKey) {
            this.name = name == null ? "" : name;
            this.type = type == null ? "" : type;
            this.primaryKey = primaryKey;
        }
    }

    public static final class ForeignKey {
        public final String column;
        public final String refTable;
        public final String refColumn;

        public ForeignKey(String column, String refTable, String refColumn) {
            this.column = column == null ? "" : column;
            this.refTable = refTable == null ? "" : refTable;
            this.refColumn = refColumn == null ? "" : refColumn;
        }
    }

    public static final class Table {
        public final String name;
        public final List<Column> columns = new ArrayList<>();
        public final List<ForeignKey> foreignKeys = new ArrayList<>();

        public Table(String name) {
            this.name = name == null ? "" : name;
        }

        public Column column(String columnName) {
            for (Column column : columns) {
                if (column.name.equalsIgnoreCase(columnName)) return column;
            }
            return null;
        }
    }

    public final List<Table> tables = new ArrayList<>();

    public Table table(String name) {
        for (Table table : tables) {
            if (table.name.equals(name)) return table;
        }
        return null;
    }

    public boolean isEmpty() {
        return tables.isEmpty();
    }

    // ---------------------------------------------------------------- parsing

    /** One table name per line (sqlite3 or psql -At output). */
    public static List<String> parseTableNames(String output) {
        List<String> names = new ArrayList<>();
        if (output == null) return names;
        for (String line : output.split("\\r?\\n")) {
            String name = line.trim();
            if (!name.isEmpty() && !names.contains(name)) names.add(name);
        }
        return names;
    }

    /**
     * SQLite {@code PRAGMA table_info(t)} lines: {@code cid|name|type|notnull|dflt|pk}.
     */
    public static Table parseSqliteColumns(String table, String output) {
        Table result = new Table(table);
        if (output == null) return result;
        for (String line : output.split("\\r?\\n")) {
            String[] parts = line.split("\\|", -1);
            if (parts.length < 3) continue;
            boolean pk = parts.length > 5 && "1".equals(parts[5].trim());
            result.columns.add(new Column(parts[1], parts[2], pk));
        }
        return result;
    }

    /**
     * SQLite {@code PRAGMA foreign_key_list(t)} lines:
     * {@code id|seq|table|from|to|on_update|on_delete|match}.
     */
    public static void parseSqliteForeignKeys(Table table, String output) {
        if (output == null || table == null) return;
        for (String line : output.split("\\r?\\n")) {
            String[] parts = line.split("\\|", -1);
            if (parts.length < 5) continue;
            table.foreignKeys.add(new ForeignKey(parts[3], parts[2], parts[4]));
        }
    }

    /**
     * Combined SQLite schema output, one row per line with 5 fields:
     * {@code C|table|column|type|pk} for columns and
     * {@code F|table|column|refTable|refColumn} for foreign keys. Both queries
     * fit in a single sqlite3 invocation, so the diagram needs one command.
     */
    public static DatabaseSchema parseSqliteSchema(String output) {
        DatabaseSchema schema = new DatabaseSchema();
        if (output == null) return schema;
        for (String line : output.split("\\r?\\n")) {
            String[] parts = line.split("\\|", -1);
            if (parts.length < 5) continue;
            String kind = parts[0].trim();
            String tableName = parts[1].trim();
            if (tableName.isEmpty()) continue;
            Table table = schema.table(tableName);
            if (table == null) {
                table = new Table(tableName);
                schema.tables.add(table);
            }
            if ("C".equals(kind)) {
                table.columns.add(new Column(parts[2], parts[3],
                    !parts[4].trim().isEmpty() && !"0".equals(parts[4].trim())));
            } else if ("F".equals(kind)) {
                table.foreignKeys.add(new ForeignKey(parts[2], parts[3], parts[4]));
            }
        }
        return schema;
    }

    /**
     * PostgreSQL columns, one per line: {@code table|column|type|PK}.
     * (PK is "PK" or empty.)
     */
    public static DatabaseSchema parsePostgresColumns(DatabaseSchema schema, String output) {
        DatabaseSchema result = schema == null ? new DatabaseSchema() : schema;
        if (output == null) return result;
        for (String line : output.split("\\r?\\n")) {
            String[] parts = line.split("\\|", -1);
            if (parts.length < 3) continue;
            String tableName = parts[0].trim();
            if (tableName.isEmpty()) continue;
            Table table = result.table(tableName);
            if (table == null) {
                table = new Table(tableName);
                result.tables.add(table);
            }
            boolean pk = parts.length > 3 && "PK".equalsIgnoreCase(parts[3].trim());
            table.columns.add(new Column(parts[1], parts[2], pk));
        }
        return result;
    }

    /**
     * PostgreSQL foreign keys, one per line: {@code table|column|refTable|refColumn}.
     */
    public static void parsePostgresForeignKeys(DatabaseSchema schema, String output) {
        if (schema == null || output == null) return;
        for (String line : output.split("\\r?\\n")) {
            String[] parts = line.split("\\|", -1);
            if (parts.length < 4) continue;
            Table table = schema.table(parts[0].trim());
            if (table == null) continue;
            table.foreignKeys.add(new ForeignKey(parts[1], parts[2], parts[3]));
        }
    }
}
