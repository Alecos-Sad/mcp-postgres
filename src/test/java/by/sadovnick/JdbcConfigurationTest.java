package by.sadovnick;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcConfigurationTest {
    @TempDir
    Path directory;

    private ApplicationContextRunner stand(String content) throws IOException {
        Path file = Files.writeString(directory.resolve("stands.properties"), content);
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.config.additional-location=" + file.toUri())
                .withUserConfiguration(JdbcConfiguration.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "dev", "ift"})
    void onlyActiveSection(String profile) throws IOException {
        String template = Files.readString(Path.of("stands-example.properties"));
        stand(template).withPropertyValues("spring.profiles.active=" + profile,
                "MCP_DB_PASSWORD=test-local", "MCP_DEV_DB_PASSWORD=test-dev", "MCP_IFT_DB_PASSWORD=test-ift")
                .run(context -> {
                    var properties = context.getBean(JdbcProperties.class);
                    assertThat(properties.password()).isEqualTo("test-" + profile);
                    assertThat(properties.url()).contains(profile);
                    assertThat(properties.maxLongData()).isEqualTo(100);
                    assertThat(properties.toString()).doesNotContain("test-");
                });
    }

    @Test
    void optionalCredentialsAndInactiveSecret() throws IOException {
        stand("""
                spring.config.activate.on-profile=local
                jdbc.url=jdbc:postgresql://localhost/demo
                jdbc.max_long_data=3
                #---
                spring.config.activate.on-profile=dev
                jdbc.password=${UNSET_INACTIVE_PASSWORD}
                """).withPropertyValues("spring.profiles.active=local").run(context -> {
            var properties = context.getBean(JdbcProperties.class);
            assertThat(properties.maxLongData()).isEqualTo(3);
            assertThat(properties.user()).isNull();
            assertThat(properties.password()).isNull();
        });
    }

    @Test
    void invalidStand() throws IOException {
        var runner = stand("spring.config.activate.on-profile=local\njdbc.url=jdbc:postgresql://localhost/demo");
        runner.run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("spring.profiles.active=unknown").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("spring.profiles.active=local,dev").run(context -> assertThat(context).hasFailed());
        stand("jdbc.url=unscoped").withPropertyValues("spring.profiles.active=local")
                .run(context -> assertThat(context).hasFailed());
        stand("spring.config.activate.on-profile=local\njdbc.user=test").withPropertyValues("spring.profiles.active=local")
                .run(context -> assertThat(context).hasFailed());
        stand("%local.jdbc.url=old").withPropertyValues("quarkus.profile=local")
                .run(context -> assertThat(context).hasFailed());
    }
}
