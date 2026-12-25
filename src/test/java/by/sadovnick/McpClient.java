package by.sadovnick;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

final class McpClient implements AutoCloseable {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int TIMEOUT = Integer.parseInt(System.getenv().getOrDefault("MCP_TIMEOUT", "15"));
    private final Process process;
    private final BufferedReader input;
    private final BufferedWriter output;
    private final long start;
    private int id;

    McpClient(Path directory, Path config, boolean legacy) throws IOException {
        if (!Files.isRegularFile(config)) {
            throw new IllegalArgumentException("Missing local configuration: set MCP_CONFIG");
        }
        Path script = Files.copy(Path.of("run.sh"), directory.resolve("run.sh"));
        var command = new ArrayList<>(List.of("bash", script.toString()));
        if (legacy) {
            command.add("-Dquarkus.profile=local");
            command.add("-Dquarkus.config.locations=" + config.toAbsolutePath());
        } else {
            command.add("-Dspring.profiles.active=local");
            command.add("-Dspring.config.additional-location=" + config.toUri());
        }
        command.add("-jar");
        Path jar = Path.of(System.getenv().getOrDefault("MCP_JAR", System.getProperty("server.jar")));
        Files.copy(jar, directory.resolve(jar.getFileName()));
        command.add(jar.getFileName().toString());
        var builder = new ProcessBuilder(command).directory(directory.getParent().toFile());
        builder.environment().put("PATH", System.getenv().getOrDefault("MCP_JAVA_HOME", System.getProperty("java.home"))
                + "/bin:" + System.getenv("PATH"));
        builder.redirectError(directory.resolve("stderr.log").toFile());
        start = System.nanoTime();
        process = builder.start();
        input = process.inputReader(UTF_8);
        output = process.outputWriter(UTF_8);
    }

    JsonNode initialize() throws Exception {
        var init = request("initialize", Map.of("protocolVersion", "2024-11-05", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "contract-test", "version", "1")));
        System.out.printf("initialize %d ms, protocol %s%n",
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), init.path("protocolVersion").asString());
        assertEquals("2024-11-05", init.path("protocolVersion").asString());
        assertTrue(init.path("capabilities").has("tools"));
        send(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
        return request("tools/list", Map.of()).get("tools");
    }

    private void send(Map<String, ?> message) throws IOException {
        output.write(JSON.writeValueAsString(message));
        output.newLine();
        output.flush();
    }

    private JsonNode request(String method, Map<String, ?> params) throws Exception {
        send(Map.of("jsonrpc", "2.0", "id", ++id, "method", method, "params", params));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var line = executor.submit(input::readLine);
            try {
                var response = JSON.readTree(line.get(TIMEOUT, TimeUnit.SECONDS));
                assertEquals("2.0", response.path("jsonrpc").asString());
                assertEquals(id, response.path("id").asInt());
                assertTrue(response.has("result"), method);
                return response.get("result");
            } catch (Exception e) {
                process.destroyForcibly();
                throw e;
            }
        }
    }

    JsonNode call(String name, Map<String, ?> args) throws Exception {
        return request("tools/call", Map.of("name", name, "arguments", args));
    }

    String text(String name, Map<String, ?> args) throws Exception {
        var result = call(name, args);
        assertFalse(result.path("isError").asBoolean(), name);
        assertEquals(1, result.path("content").size());
        return result.at("/content/0/text").asString();
    }

    @Override
    public void close() throws Exception {
        try {
            output.close();
            assertTrue(process.waitFor(TIMEOUT, TimeUnit.SECONDS), "Server did not exit on EOF");
            assertEquals(0, process.exitValue());
            assertNull(input.readLine(), "Unexpected output after last response");
        } finally {
            process.destroyForcibly();
            input.close();
        }
    }
}
