package by.sadovnick;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("jdbc")
public record JdbcProperties(String url, String user, String password, @DefaultValue("100") int maxLongData) {
    public JdbcProperties {
        if (url == null || url.isBlank() || url.contains("${")) {
            throw new IllegalArgumentException("Select a stand with spring.profiles.active and configure its jdbc.url");
        }
        if (maxLongData < 0) {
            throw new IllegalArgumentException("jdbc.max_long_data must be non-negative");
        }
        if (password != null && password.startsWith("${") && password.endsWith("}")) {
            throw new IllegalArgumentException("Missing password environment variable for active stand");
        }
    }

    @Override
    public String toString() {
        return "JdbcProperties[maxLongData=" + maxLongData + "]";
    }
}
