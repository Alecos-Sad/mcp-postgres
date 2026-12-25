package by.sadovnick;

import org.junit.jupiter.api.Test;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;

import static by.sadovnick.McpClient.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JdbcResultsTest {
    @Test
    void literalCaseSensitiveSubstring() throws SQLException {
        var db = mock(DatabaseMetaData.class);
        var tables = mock(ResultSet.class);
        when(db.getTables(null, "%", "%", new String[]{"TABLE"})).thenReturn(tables);
        when(tables.next()).thenReturn(true, true, true, false);
        when(tables.getString("TABLE_NAME")).thenReturn("order_items", "order_items", "ORDER_ITEMS", "orderXitems");
        var matches = JSON.readTree(new MetadataService(JSON).listTables(db, null, "er_it"));
        assertEquals(1, matches.size());
        assertEquals("order_items", matches.at("/0/TABLE_NAME").asString());
    }

    @Test
    void cellTypesAndTruncation() throws SQLException {
        var rows = mock(ResultSet.class);
        var columns = mock(ResultSetMetaData.class);
        when(rows.getMetaData()).thenReturn(columns);
        when(columns.getColumnCount()).thenReturn(3);
        when(columns.getColumnName(1)).thenReturn("n");
        when(columns.getColumnName(2)).thenReturn("v");
        when(columns.getColumnName(3)).thenReturn("s");
        when(rows.next()).thenReturn(true, false, true, false);
        when(rows.getObject(1)).thenReturn(0);
        when(rows.getObject(3)).thenReturn("abcdef");
        var formatter = new ResultFormatter(JSON, 3);
        assertEquals("[{\"n\":\"0\",\"v\":null,\"s\":\"abc\"}]", formatter.formatJson(rows, 100));
        assertEquals("| n | v | s |\n| --- | --- | --- |\n| 0 |  | abc | \n", formatter.formatMarkdown(rows, 100));
    }

    @Test
    void keysAndColumnTypes() throws SQLException {
        var db = mock(DatabaseMetaData.class);
        var tables = mock(ResultSet.class);
        var pk = mock(ResultSet.class);
        var fk = mock(ResultSet.class);
        var cols = mock(ResultSet.class);
        when(db.getTables(null, "public", "orders", new String[]{"TABLE"})).thenReturn(tables);
        when(tables.getString("TABLE_CAT")).thenReturn("demo");
        when(tables.getString("TABLE_SCHEM")).thenReturn("public");
        when(tables.getString("TABLE_NAME")).thenReturn("orders");
        when(db.getPrimaryKeys("demo", "public", "orders")).thenReturn(pk);
        when(db.getImportedKeys("demo", "public", "orders")).thenReturn(fk);
        when(db.getColumns("demo", "public", "orders", null)).thenReturn(cols);
        when(tables.next()).thenReturn(true);
        when(pk.next()).thenReturn(true, false);
        when(cols.next()).thenReturn(true, false);
        when(pk.getString("COLUMN_NAME")).thenReturn("id");
        when(cols.getString("COLUMN_NAME")).thenReturn("id");
        when(cols.getInt("COLUMN_SIZE")).thenReturn(10);
        when(fk.next()).thenReturn(true, true, false);
        when(fk.getString("FK_NAME")).thenReturn("customer");
        when(fk.getString("FKCOLUMN_NAME")).thenReturn("tenant", "customer_id");
        when(fk.getString("PKCOLUMN_NAME")).thenReturn("tenant", "id");
        var result = JSON.readTree(new MetadataService(JSON).tableDetails(db, "public", "orders"));
        assertEquals(10, result.at("/columns/0/column_size").intValue());
        assertTrue(result.at("/columns/0/primary_key").booleanValue());
        assertTrue(result.at("/columns/0/default").isNull());
        assertEquals("id", result.at("/primary_keys/0").asString());
        assertEquals("customer_id", result.at("/foreign_keys/0/constrained_columns/1").asString());
        assertEquals("id", result.at("/foreign_keys/0/referred_columns/1").asString());
        verify(fk).close();
    }
}
