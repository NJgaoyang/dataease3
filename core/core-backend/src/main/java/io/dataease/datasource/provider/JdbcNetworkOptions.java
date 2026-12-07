package io.dataease.datasource.provider;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** MariaDB Connector/J settings used by MySQL-protocol data sources. */
public final class JdbcNetworkOptions {
    private JdbcNetworkOptions() {}

    public static String apply(String url, int queryTimeoutSeconds, boolean ssh) {
        if (url == null) throw new IllegalArgumentException("JDBC URL is required");
        String lower = url.toLowerCase(Locale.ROOT);
        // Explicit sequential URLs can establish a new connection on another FE.
        // The existing SSH tunnel represents only one remote endpoint.
        boolean sequential = lower.startsWith("jdbc:mariadb:sequential://") || lower.startsWith("jdbc:mysql:sequential://");
        if (!sequential && !lower.startsWith("jdbc:mariadb://") && !lower.startsWith("jdbc:mysql://"))
            throw new IllegalArgumentException("Unsupported MySQL-protocol JDBC URL mode; use direct or sequential");
        if (ssh && sequential)
            throw new IllegalArgumentException("Multi-host JDBC failover is not supported over a single SSH tunnel");
        rejectReplay(url, "transactionReplay");
        rejectReplay(url, "autoReconnect");
        String result = appendDefault(url, "connectTimeout", "5000");
        long readTimeout = queryTimeoutSeconds > 0
                ? Math.min(Integer.MAX_VALUE, Math.max(60000L, queryTimeoutSeconds * 1000L + 15000L)) : 0L;
        result = appendDefault(result, "socketTimeout", Long.toString(readTimeout));
        result = appendDefault(result, "tcpKeepAlive", "true");
        return appendDefault(result, "transactionReplay", "false");
    }

    static String databaseName(String urlType, String configuredDatabase, String url) {
        if (urlType == null || urlType.isBlank() || "hostName".equalsIgnoreCase(urlType)) {
            if (configuredDatabase == null || configuredDatabase.isBlank())
                throw new IllegalArgumentException("Database name is required");
            return configuredDatabase;
        }
        if (url == null) throw new IllegalArgumentException("JDBC URL is required");
        String lower = url.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("jdbc:mysql://") || lower.startsWith("jdbc:mariadb://")
                || lower.startsWith("jdbc:mysql:sequential://") || lower.startsWith("jdbc:mariadb:sequential://")))
            throw new IllegalArgumentException("Unsupported MySQL-protocol JDBC URL mode");
        int authority = url.indexOf("://") + 3;
        int end = url.indexOf('?', authority);
        if (end < 0) end = url.length();
        int slash = url.indexOf('/', authority);
        if (slash <= authority || slash >= end - 1)
            throw new IllegalArgumentException("Database name is required in JDBC URL");
        String database = url.substring(slash + 1, end);
        if (database.isBlank() || database.contains("/"))
            throw new IllegalArgumentException("Invalid database name in JDBC URL");
        return database;
    }

    private static void rejectReplay(String url, String key) {
        for (String pair : parameters(url)) {
            String[] parts = pair.split("=", 2);
            if (parts[0].equalsIgnoreCase(key) && (parts.length != 2 || !"false".equalsIgnoreCase(parts[1])))
                throw new IllegalArgumentException("Unsafe JDBC replay option: " + key);
        }
    }

    private static String appendDefault(String url, String key, String value) {
        for (String pair : parameters(url)) {
            if (pair.split("=", 2)[0].equalsIgnoreCase(key)) return url;
        }
        return url + (url.contains("?") ? (url.endsWith("?") || url.endsWith("&") ? "" : "&") : "?") + key + "=" + value;
    }

    private static String[] parameters(String url) {
        int start = url.indexOf('?');
        if (start < 0) return new String[0];
        // Decode names/values for matching, without rewriting the submitted URL.
        String[] parts = url.substring(start + 1).split("&");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = URLDecoder.decode(parts[i], StandardCharsets.UTF_8);
        }
        return parts;
    }
}
