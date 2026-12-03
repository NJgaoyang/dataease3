package io.dataease.utils;

import org.springframework.core.env.Environment;

import java.nio.file.Path;

/** Read the actual Spring configuration rather than a separate legacy YAML file. */
public class ConfigUtils {
    private static volatile Environment environment;

    public static void configure(Environment configured) {
        environment = configured;
    }

    public static String getConfig(String key, String defaultValue) {
        Environment current = environment;
        String value = current == null ? System.getProperty(key) : current.getProperty(key);
        return value == null || value.isBlank() ? defaultValue : value;
    }

    public static Path installationHome() {
        String value = System.getProperty("dataease.home");
        if (value == null || value.isBlank()) value = System.getenv("DATAEASE_HOME");
        if (value == null || value.isBlank()) value = System.getProperty("user.dir");
        return Path.of(value).toAbsolutePath().normalize();
    }

    public static Path runtimePath(String key, Path fallback) {
        Path value = Path.of(getConfig(key, fallback.toString()));
        return (value.isAbsolute() ? value : installationHome().resolve(value)).normalize();
    }
}
