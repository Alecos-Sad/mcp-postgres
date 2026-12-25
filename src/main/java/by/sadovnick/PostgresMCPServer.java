package by.sadovnick;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolCallException;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class PostgresMCPServer {

    private static final int DEFAULT_MAX_ROWS = 100;

    private enum QueryFormat { JSON, MARKDOWN }

    @Inject
    ObjectMapper mapper;

    @ConfigProperty(name = "jdbc.url")
    String jdbcUrl;

    @ConfigProperty(name = "jdbc.user")
    Optional<String> jdbcUser;

    @ConfigProperty(name = "jdbc.password")
    Optional<String> jdbcPassword;

    @ConfigProperty(name = "jdbc.max_long_data", defaultValue = "100")
    int maxLongData;

    @Tool(name = "jdbc_get_schemas",
            description = "Retrieve and return a list of all schema names from the connected database.")
    String getSchemas(@ToolArg(description = "Username", required = false) String user,
                      @ToolArg(description = "Password", required = false) String password,
                      @ToolArg(description = "JDBC URL", required = false) String url) {
        return withConnection("get_schemas", user, password, url, connection ->
                mapper.writeValueAsString(readNames(connection.getMetaData().getSchemas(), "TABLE_SCHEM")));
    }

    @Tool(name = "jdbc_get_tables",
            description = "List PostgreSQL tables in a schema or across all schemas if omitted.")
    String getTables(@ToolArg(description = "Schema name", required = false) Optional<String> schema,
                     @ToolArg(description = "Username", required = false) String user,
                     @ToolArg(description = "Password", required = false) String password,
                     @ToolArg(description = "JDBC URL", required = false) String url) {
        return withConnection("get_tables", user, password, url, connection ->
                listTables(connection.getMetaData(), schema, ""));
    }

    @Tool(name = "jdbc_filter_table_names",
            description = "List PostgreSQL tables whose names contain the specified substring.")
    String filterTableNames(@ToolArg(description = "Substring to search for") String q,
                            @ToolArg(description = "Schema name", required = false) Optional<String> schema,
                            @ToolArg(description = "Username", required = false) String user,
                            @ToolArg(description = "Password", required = false) String password,
                            @ToolArg(description = "JDBC URL", required = false) String url) {
        return withConnection("filter table names", user, password, url, connection ->
                listTables(connection.getMetaData(), schema, q));
    }

    @Tool(name = "jdbc_describe_table",
            description = "Describe the columns, primary key and foreign keys of a PostgreSQL table.")
    String describeTable(@ToolArg(description = "Schema name", required = false) Optional<String> schema,
                         @ToolArg(description = "Table name") String table,
                         @ToolArg(description = "Username", required = false) String user,
                         @ToolArg(description = "Password", required = false) String password,
                         @ToolArg(description = "JDBC URL", required = false) String url) {
        return withConnection("describe_table", user, password, url, connection ->
                tableDetails(connection.getMetaData(), schema, table));
    }

    @Tool(name = "jdbc_execute_query",
            description = "Execute a PostgreSQL query and return a JSON array of rows (default limit 100).")
    String executeQuery(@ToolArg(description = "Query") String query,
                        @ToolArg(name = "max_rows", description = "Max Rows", required = false) Optional<Integer> maxRows,
                        @ToolArg(description = "Username", required = false) String user,
                        @ToolArg(description = "Password", required = false) String password,
                        @ToolArg(description = "JDBC URL", required = false) String url) {
        return withConnection("execute_query", user, password, url, connection ->
                runQuery(connection, query, maxRows.orElse(DEFAULT_MAX_ROWS), QueryFormat.JSON));
    }

    @Tool(name = "jdbc_query_database",
            description = "Execute a PostgreSQL query and return all rows as a JSON array.")
    String queryDatabase(@ToolArg(description = "Query") String query,
                         @ToolArg(description = "Username", required = false) String user,
                         @ToolArg(description = "Password", required = false) String password,
                         @ToolArg(description = "JDBC URL", required = false) String url) {
        return withConnection("query_database", user, password, url, connection ->
                runQuery(connection, query, Integer.MAX_VALUE, QueryFormat.JSON));
    }

    @Tool(name = "jdbc_execute_query_md",
            description = "Execute a SQL query and return results in Markdown table format.")
    String executeQueryMarkdown(@ToolArg(description = "Query") String query,
                                @ToolArg(name = "max_rows", description = "Max Rows", required = false) Optional<Integer> maxRows,
                                @ToolArg(description = "Username", required = false) String user,
                                @ToolArg(description = "Password", required = false) String password,
                                @ToolArg(description = "JDBC URL", required = false) String url) {
        return withConnection("execute_query_md", user, password, url, connection ->
                runQuery(connection, query, maxRows.orElse(DEFAULT_MAX_ROWS), QueryFormat.MARKDOWN));
    }

    @FunctionalInterface
    private interface DatabaseOperation {
        String execute(Connection connection) throws SQLException, JsonProcessingException;
    }

    private String withConnection(String operation, String user, String password, String url, DatabaseOperation action) {
        try (Connection connection = DriverManager.getConnection(
                url != null ? url : jdbcUrl,
                user != null ? user : jdbcUser.orElse(null),
                password != null ? password : jdbcPassword.orElse(null))) {
            return action.execute(connection);
        } catch (SQLException | JsonProcessingException e) {
            throw new ToolCallException("Failed to " + operation + ": " + e.getMessage(), e);
        }
    }

    private List<String> readNames(ResultSet rows, String column) throws SQLException {
        List<String> names = new ArrayList<>();
        try (rows) {
            while (rows.next()) {
                names.add(rows.getString(column));
            }
        }
        return names;
    }

    private ResultSet findTables(DatabaseMetaData metadata, Optional<String> schema, String table) throws SQLException {
        return metadata.getTables(null, schema.orElse("%"), table, new String[]{"TABLE"});
    }

    private Map<String, Object> tableIdentity(ResultSet row) throws SQLException {
        Map<String, Object> table = new HashMap<>();
        table.put("TABLE_CAT", row.getString("TABLE_CAT"));
        table.put("TABLE_SCHEM", row.getString("TABLE_SCHEM"));
        table.put("TABLE_NAME", row.getString("TABLE_NAME"));
        return table;
    }

    private String listTables(DatabaseMetaData metadata, Optional<String> schema, String substring)
            throws SQLException, JsonProcessingException {
        List<Map<String, Object>> tables = new ArrayList<>();
        try (ResultSet rows = findTables(metadata, schema, "%")) {
            while (rows.next()) {
                if (rows.getString("TABLE_NAME").contains(substring)) {
                    tables.add(tableIdentity(rows));
                }
            }
        }
        return mapper.writeValueAsString(tables);
    }

    private String tableDetails(DatabaseMetaData metadata, Optional<String> schema, String table)
            throws SQLException, JsonProcessingException {
        try (ResultSet rows = findTables(metadata, schema, table)) {
            if (!rows.next()) {
                return "{}";
            }
            String catalog = rows.getString("TABLE_CAT");
            String schemaName = rows.getString("TABLE_SCHEM");
            String name = rows.getString("TABLE_NAME");
            List<String> primaryKeys = readNames(metadata.getPrimaryKeys(catalog, schemaName, name), "COLUMN_NAME");
            Map<String, Object> result = tableIdentity(rows);
            result.put("columns", columns(metadata.getColumns(catalog, schemaName, name, null), primaryKeys));
            result.put("primary_keys", primaryKeys);
            result.put("foreign_keys", foreignKeys(metadata.getImportedKeys(catalog, schemaName, name)));
            return mapper.writeValueAsString(result);
        }
    }

    private List<ObjectNode> columns(ResultSet rows, List<String> primaryKeys) throws SQLException {
        List<ObjectNode> columns = new ArrayList<>();
        try (rows) {
            while (rows.next()) {
                String name = rows.getString("COLUMN_NAME");
                columns.add(mapper.createObjectNode()
                        .put("name", name)
                        .put("type", rows.getString("TYPE_NAME"))
                        .put("column_size", rows.getInt("COLUMN_SIZE"))
                        .put("num_prec_radix", rows.getInt("NUM_PREC_RADIX"))
                        .put("default", rows.getString("COLUMN_DEF"))
                        .put("primary_key", primaryKeys.contains(name)));
            }
        }
        return columns;
    }

    private List<ObjectNode> foreignKeys(ResultSet rows) throws SQLException {
        Map<String, ObjectNode> keys = new HashMap<>();
        try (rows) {
            while (rows.next()) {
                String name = rows.getString("FK_NAME");
                ObjectNode key = keys.get(name);
                if (key == null) {
                    key = mapper.createObjectNode()
                            .put("name", name)
                            .put("referred_cat", rows.getString("PKTABLE_CAT"))
                            .put("referred_schem", rows.getString("PKTABLE_SCHEM"))
                            .put("referred_table", rows.getString("PKTABLE_NAME"));
                    key.putObject("options");
                    keys.put(name, key);
                }
                key.withArray("constrained_columns").add(rows.getString("FKCOLUMN_NAME"));
                key.withArray("referred_columns").add(rows.getString("PKCOLUMN_NAME"));
            }
        }
        return new ArrayList<>(keys.values());
    }

    private String runQuery(Connection connection, String sql, int maxRows, QueryFormat format)
            throws SQLException, JsonProcessingException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            List<String> names = columnNames(rows.getMetaData());
            return switch (format) {
                case JSON -> formatJson(rows, names, maxRows);
                case MARKDOWN -> formatMarkdown(rows, names, maxRows);
            };
        }
    }

    private List<String> columnNames(ResultSetMetaData metadata) throws SQLException {
        List<String> names = new ArrayList<>();
        int count = metadata.getColumnCount();
        for (int i = 1; i <= count; i++) {
            names.add(metadata.getColumnName(i));
        }
        return names;
    }

    private String cellValue(ResultSet rows, int column) throws SQLException {
        Object value = rows.getObject(column);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.length() > maxLongData ? text.substring(0, maxLongData) : text;
    }

    private String formatJson(ResultSet rows, List<String> names, int maxRows)
            throws SQLException, JsonProcessingException {
        List<Map<String, String>> result = new ArrayList<>();
        while (result.size() < maxRows && rows.next()) {
            Map<String, String> row = new HashMap<>();
            for (int i = 0; i < names.size(); i++) {
                row.put(names.get(i), cellValue(rows, i + 1));
            }
            result.add(row);
        }
        return mapper.writeValueAsString(result);
    }

    private String formatMarkdown(ResultSet rows, List<String> names, int maxRows) throws SQLException {
        StringBuilder result = new StringBuilder("| ").append(String.join(" | ", names)).append(" |\n");
        result.append("|").append(" --- |".repeat(names.size())).append("\n");
        for (int row = 0; row < maxRows && rows.next(); row++) {
            result.append("| ");
            for (int i = 1; i <= names.size(); i++) {
                String value = cellValue(rows, i);
                result.append(value == null ? "" : value).append(" | ");
            }
            result.append("\n");
        }
        return result.toString();
    }
}
