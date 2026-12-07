package com.larv.ide.infrastructure.database;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class DatabaseSchemaTest {

    @Test
    public void parsesCombinedSqliteSchema() {
        String output = "C|users|id|INTEGER|1\n"
            + "C|users|name|TEXT|0\n"
            + "C|posts|id|INTEGER|1\n"
            + "F|posts|user_id|users|id\n";
        DatabaseSchema schema = DatabaseSchema.parseSqliteSchema(output);
        assertEquals(2, schema.tables.size());

        DatabaseSchema.Table users = schema.table("users");
        assertNotNull(users);
        assertEquals(2, users.columns.size());
        assertTrue(users.columns.get(0).primaryKey);
        assertFalse(users.columns.get(1).primaryKey);
        assertEquals("TEXT", users.columns.get(1).type);

        DatabaseSchema.Table posts = schema.table("posts");
        assertNotNull(posts);
        assertEquals(1, posts.foreignKeys.size());
        assertEquals("user_id", posts.foreignKeys.get(0).column);
        assertEquals("users", posts.foreignKeys.get(0).refTable);
        assertEquals("id", posts.foreignKeys.get(0).refColumn);
    }

    @Test
    public void parsesTableNamesTrimmedAndDeduplicated() {
        List<String> names = DatabaseSchema.parseTableNames(" users \nposts\n\nusers\n");
        assertEquals(2, names.size());
        assertEquals("users", names.get(0));
        assertEquals("posts", names.get(1));
    }

    @Test
    public void parsesPostgresColumnsAndForeignKeys() {
        DatabaseSchema schema = DatabaseSchema.parsePostgresColumns(new DatabaseSchema(),
            "orders|id|integer|PK\norders|customer_id|integer|\n");
        DatabaseSchema.parsePostgresForeignKeys(schema,
            "orders|customer_id|customers|id\n");

        DatabaseSchema.Table orders = schema.table("orders");
        assertNotNull(orders);
        assertEquals(2, orders.columns.size());
        assertTrue(orders.columns.get(0).primaryKey);
        assertEquals(1, orders.foreignKeys.size());
        assertEquals("customers", orders.foreignKeys.get(0).refTable);
    }

    @Test
    public void emptyOutputGivesAnEmptySchema() {
        assertTrue(DatabaseSchema.parseSqliteSchema("").isEmpty());
        assertTrue(DatabaseSchema.parseSqliteSchema(null).isEmpty());
    }
}
