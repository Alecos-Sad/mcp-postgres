package by.sadovnick;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StdioTest {
    @Test
    void startAndExit(@TempDir Path directory) throws Exception {
        Path log = Files.writeString(directory.resolve("jdbc-server.log"), "old log sentinel");
        Path config = Files.writeString(directory.resolve("stands.properties"), """
                spring.config.activate.on-profile=local
                jdbc.url=jdbc:postgresql://localhost:1/demo
                logging.level.by.sadovnick=DEBUG
                """);
        try (var client = new McpClient(directory, config, false)) {
            McpContractTest.checkCatalog(client.initialize());
            var error = client.call("jdbc_execute_query", Map.of(
                    "query", "SELECT 'sentinel-sql'", "url", "jdbc:invalid:unavailable", "password", "sentinel-secret"));
            assertTrue(error.path("isError").asBoolean());
            assertFalse(error.toString().contains("sentinel-secret"));
        }
        String events = Files.readString(log);
        assertTrue(events.contains("[call=1] - Started execute query"));
        assertTrue(events.contains("[call=1] - Failed to execute query (SQLSTATE"));
        assertFalse(events.contains("old log sentinel"));
        assertFalse(events.contains("sentinel-secret"));
        assertFalse(events.contains("sentinel-sql"));
        assertFalse(events.contains("jdbc:invalid:unavailable"));
        assertFalse(Files.readString(directory.resolve("stderr.log")).contains("sentinel-secret"));
    }
}
