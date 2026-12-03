package io.dataease.extensions.sync.utils;

import io.dataease.extensions.datasource.provider.ExtendedJdbcClassLoader;
import io.dataease.utils.ConfigUtils;

import java.net.URL;

/** Compatibility adapter. Standalone JDBC drivers are provided by the application classpath. */
public final class JdbcDriverLoader {
    private JdbcDriverLoader() {
    }

    public static ExtendedJdbcClassLoader getOrCreate(String dirPath) {
        return getOrCreate(dirPath, null);
    }

    public static ExtendedJdbcClassLoader getOrCreate(String dirPath, String driverClassName) {
        return new ExtendedJdbcClassLoader(new URL[0], Thread.currentThread().getContextClassLoader());
    }

    public static void clear(String dirPath) {
        // No child JAR cache or dynamically loaded dependencies.
    }

    public static void clear(String dirPath, String driverClassName) {
        // Compatibility method.
    }

    static String resolveSelectedDirectory(String path, String driverClass) {
        return resolveDriverDirectory(path);
    }

    static String resolveDriverDirectory(String dirPath) {
        return ConfigUtils.installationHome().resolve("lib").toString();
    }
}
