package by.sadovnick;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static by.sadovnick.McpClient.JSON;
import static org.junit.jupiter.api.Assertions.*;

class McpContractTest {
    private static final String QUERY = "jdbc_execute_query";
    private static final String ALL = "jdbc_query_database";
    private static final String MD = "jdbc_execute_query_md";

    @Test
    @Tag("postgres")
    void postgres(@TempDir Path directory) throws Exception {
        Path config = Path.of(System.getenv().getOrDefault("MCP_CONFIG", "stands.properties"));
        boolean legacy = Boolean.parseBoolean(System.getenv("MCP_LEGACY"));
        try (var client = new McpClient(directory, config, legacy)) {
            checkCatalog(client.initialize());
            metadata(client);
            queries(client);
            var error = client.call(QUERY, Map.of("query", "SELECT 1 / 0"));
            assertTrue(error.path("isError").asBoolean());
            assertFalse(error.at("/content/0/text").asString().isBlank());
            assertEquals("[{\"ok\":\"1\"}]", client.text(QUERY, Map.of("query", "SELECT 1 AS ok")));
        }
        if (!legacy) {
            String events = Files.readString(directory.resolve("jdbc-server.log"));
            assertTrue(events.contains("Completed query database in "));
            assertTrue(events.contains("Failed to execute query (SQLSTATE 22012)"));
            assertFalse(events.contains("SELECT 1 / 0"));
        }
    }

    static void checkCatalog(JsonNode tools) {
        var required = Map.of("jdbc_get_schemas", "", "jdbc_get_tables", "",
                "jdbc_filter_table_names", "q", "jdbc_describe_table", "table",
                QUERY, "query", MD, "query", ALL, "query");
        Set<String> unseen = new HashSet<>(required.keySet());
        for (var tool : tools) {
            String name = tool.get("name").asString();
            assertTrue(unseen.remove(name), name);
            var schema = tool.get("inputSchema");
            var properties = schema.get("properties");
            var expected = new HashSet<>(Set.of("url", "user", "password"));
            String arg = required.get(name);
            if (!arg.isEmpty()) {
                expected.add(arg);
            }
            if (Set.of("jdbc_get_tables", "jdbc_filter_table_names", "jdbc_describe_table").contains(name)) {
                expected.add("schema");
            }
            if (name.equals(QUERY) || name.equals(MD)) {
                expected.add("max_rows");
            }
            assertEquals(expected.size(), properties.size(), name);
            for (String key : expected) {
                assertEquals(key.equals("max_rows") ? "integer" : "string",
                        properties.path(key).path("type").asString(), name + "." + key);
            }
            assertEquals(arg.isEmpty() ? 0 : 1, schema.path("required").size(), name);
            if (!arg.isEmpty()) {
                assertEquals(arg, schema.at("/required/0").asString());
            }
        }
        assertTrue(unseen.isEmpty());
    }

    private static void metadata(McpClient client) throws Exception {
        var schemas = JSON.readTree(client.text("jdbc_get_schemas", Map.of()));
        assertTrue(schemas.isArray() && !schemas.isEmpty());
        var tables = JSON.readTree(client.text("jdbc_get_tables", Map.of()));
        assertFalse(tables.isEmpty(), "Local fixture needs a readable table");
        var row = tables.get(0);
        assertTrue(row.has("TABLE_CAT"));
        String schema = row.get("TABLE_SCHEM").asString();
        String table = row.get("TABLE_NAME").asString();
        var scoped = JSON.readTree(client.text("jdbc_get_tables", Map.of("schema", schema)));
        assertFalse(scoped.isEmpty());
        for (var entry : scoped) {
            assertTrue(schema.equals(entry.path("TABLE_SCHEM").asString()));
        }
        var matches = JSON.readTree(client.text("jdbc_filter_table_names", Map.of("schema", schema, "q", table)));
        assertFalse(matches.isEmpty());
        for (var match : matches) {
            assertTrue(match.path("TABLE_NAME").asString().contains(table));
        }
        var details = JSON.readTree(client.text("jdbc_describe_table", Map.of("schema", schema, "table", table)));
        assertTrue(details.has("primary_keys") && details.has("foreign_keys"));
        assertTrue(details.at("/columns/0/column_size").isNumber());
        assertTrue(details.at("/columns/0/primary_key").isBoolean());
        assertEquals("{}", client.text("jdbc_describe_table", Map.of("table", "mcpnonexistent987654")));
    }

    private static void queries(McpClient client) throws Exception {
        String rows = "SELECT n FROM generate_series(1, 101) AS n ORDER BY n";
        String empty = "SELECT 1 AS ok WHERE FALSE";
        String nullable = "SELECT 0 AS n, NULL AS v";
        for (String tool : List.of(QUERY, ALL)) {
            assertEquals(tool.equals(ALL) ? 101 : 100, JSON.readTree(client.text(tool, Map.of("query", rows))).size());
            assertEquals(JSON.readTree("[{\"n\":\"0\",\"v\":null}]"), JSON.readTree(client.text(tool, Map.of("query", nullable))));
            assertEquals("[]", client.text(tool, Map.of("query", empty)));
            assertEquals("x".repeat(100), JSON.readTree(client.text(tool,
                    Map.of("query", "SELECT repeat('x', 105) AS s"))).at("/0/s").asString());
        }
        assertEquals(JSON.readTree("[{\"n\":\"1\"},{\"n\":\"2\"}]"),
                JSON.readTree(client.text(QUERY, Map.of("query", rows, "max_rows", 2))));
        assertEquals(102, client.text(MD, Map.of("query", rows)).lines().count());
        assertEquals("| n |\n| --- |\n| 1 | \n| 2 | \n", client.text(MD, Map.of("query", rows, "max_rows", 2)));
        assertEquals("| n | v |\n| --- | --- |\n| 0 |  | \n", client.text(MD, Map.of("query", nullable)));
        assertEquals("| ok |\n| --- |\n", client.text(MD, Map.of("query", empty)));
    }
}
