package by.sadovnick;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JdbcProperties.class)
class JdbcConfiguration {
    JdbcConfiguration(ConfigurableEnvironment environment) {
        String[] profiles = environment.getActiveProfiles();
        if (profiles.length != 1) {
            throw new IllegalStateException("Select exactly one stand with spring.profiles.active");
        }
        // A global URL must never silently route an unknown profile to another stand.
        var url = ConfigurationPropertyName.of("jdbc.url");
        var profile = ConfigurationPropertyName.of("spring.config.activate.on-profile");
        for (var source : ConfigurationPropertySources.get(environment)) {
            if (source.getConfigurationProperty(url) != null) {
                var activation = source.getConfigurationProperty(profile);
                if (activation != null && profiles[0].equals(activation.getValue())) {
                    return;
                }
                break;
            }
        }
        throw new IllegalStateException("Configure jdbc.url in the active stand's profile section");
    }
}
