package by.sadovnick;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class PostgresTools {
    private static final Logger log = LoggerFactory.getLogger(PostgresTools.class);
    private final AtomicLong callIds = new AtomicLong();
    private static final int DEFAULT_MAX_ROWS = 100;
    private final ConnectionFactory connections;
    private final MetadataService metadata;
    private final QueryService queries;

    public PostgresTools(ConnectionFactory connections, MetadataService metadata, QueryService queries) {
        this.connections = connections;
        this.metadata = metadata;
        this.queries = queries;
    }

    @McpTool(name = "jdbc_get_schemas",
            description = "Retrieve and return a list of all schema names from the connected database.")
    public CallToolResult getSchemas(
            @McpToolParam(description = "Username", required = false) String user,
            @McpToolParam(description = "Password", required = false) String password,
            @McpToolParam(description = "JDBC URL", required = false) String url) {
        return execute("get schemas", user, password, url, connection -> metadata.schemas(connection.getMetaData()));
    }

    @McpTool(name = "jdbc_get_tables",
            description = "List PostgreSQL tables in a schema or across all schemas if omitted.")
    public CallToolResult getTables(
            @McpToolParam(description = "Schema name", required = false) String schema,
            @McpToolParam(description = "Username", required = false) String user,
            @McpToolParam(description = "Password", required = false) String password,
            @McpToolParam(description = "JDBC URL", required = false) String url) {
        return execute("get tables", user, password, url, connection ->
                metadata.listTables(connection.getMetaData(), schema, ""));
    }

    @McpTool(name = "jdbc_filter_table_names",
            description = "List PostgreSQL tables whose names contain the specified substring.")
    public CallToolResult filterTableNames(
            @McpToolParam(description = "Substring to search for", required = true) String q,
            @McpToolParam(description = "Schema name", required = false) String schema,
            @McpToolParam(description = "Username", required = false) String user,
            @McpToolParam(description = "Password", required = false) String password,
            @McpToolParam(description = "JDBC URL", required = false) String url) {
        return execute("filter table names", user, password, url, connection ->
                metadata.listTables(connection.getMetaData(), schema, q));
    }

    @McpTool(name = "jdbc_describe_table",
            description = "Describe the columns, primary key and foreign keys of a PostgreSQL table.")
    public CallToolResult describeTable(
            @McpToolParam(description = "Schema name", required = false) String schema,
            @McpToolParam(description = "Table name", required = true) String table,
            @McpToolParam(description = "Username", required = false) String user,
            @McpToolParam(description = "Password", required = false) String password,
            @McpToolParam(description = "JDBC URL", required = false) String url) {
        return execute("describe table", user, password, url, connection ->
                metadata.tableDetails(connection.getMetaData(), schema, table));
    }

    @McpTool(name = "jdbc_query_database",
            description = "Execute a PostgreSQL query and return all rows as a JSON array.")
    public CallToolResult queryDatabase(
            @McpToolParam(description = "Query", required = true) String query,
            @McpToolParam(description = "Username", required = false) String user,
            @McpToolParam(description = "Password", required = false) String password,
            @McpToolParam(description = "JDBC URL", required = false) String url) {
        return execute("query database", user, password, url, connection ->
                queries.runQuery(connection, query, Integer.MAX_VALUE, QueryService.Format.JSON));
    }

    // McpToolParam binds by Java parameter name. Keep the wire name max_rows explicit.
    @Bean
    List<SyncToolSpecification> limitedQueries() {
        return List.of(
                limitedQuery("jdbc_execute_query",
                        "Execute a PostgreSQL query and return a JSON array of rows (default limit 100).",
                        QueryService.Format.JSON),
                limitedQuery("jdbc_execute_query_md",
                        "Execute a SQL query and return results in Markdown table format.",
                        QueryService.Format.MARKDOWN));
    }

    private SyncToolSpecification limitedQuery(String name, String description, QueryService.Format format) {
        var properties = Map.of(
                "query", Map.of("type", "string", "description", "Query"),
                "max_rows", Map.of("type", "integer", "description", "Max Rows"),
                "user", Map.of("type", "string", "description", "Username"),
                "password", Map.of("type", "string", "description", "Password"),
                "url", Map.of("type", "string", "description", "JDBC URL"));
        var tool = Tool.builder(name, Map.of(
                "type", "object", "properties", properties, "required", List.of("query")))
                .description(description).build();
        return SyncToolSpecification.builder().tool(tool).callHandler((exchange, request) -> {
            var args = request.arguments();
            if (args == null || !(args.get("query") instanceof String sql)) {
                return error("Missing query");
            }
            Object limit = args.get("max_rows");
            if (limit != null && !(limit instanceof Integer)) {
                return error("max_rows must be an integer");
            }
            int maxRows = limit == null ? DEFAULT_MAX_ROWS : (Integer) limit;
            return execute("execute query", (String) args.get("user"), (String) args.get("password"),
                    (String) args.get("url"), connection -> queries.runQuery(connection, sql, maxRows, format));
        }).build();
    }

    private CallToolResult execute(String action, String user, String password, String url,
                                   ConnectionFactory.Operation operation) {
        try (var ignored = MDC.putCloseable("mcpCall", Long.toString(callIds.incrementAndGet()))) {
            long start = System.nanoTime();
            log.info("Started {}", action);
            try {
                String text = connections.withConnection(user, password, url, operation);
                log.info("Completed {} in {} ms", action, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                return CallToolResult.builder().addTextContent(text).isError(false).build();
            } catch (SQLException e) {
                String state = e.getSQLState();
                log.warn("Failed to {} (SQLSTATE {})", action, state);
                return error("Failed to " + action + (state == null ? "" : " (SQLSTATE " + state + ")"));
            } catch (JacksonException e) {
                log.warn("Failed to serialize result for {}", action);
                return error("Failed to serialize result");
            }
        }
    }

    private static CallToolResult error(String message) {
        return CallToolResult.builder().addTextContent(message).isError(true).build();
    }
}
