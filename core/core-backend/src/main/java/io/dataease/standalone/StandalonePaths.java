package io.dataease.standalone;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/** Resolves writable runtime paths from DATAEASE_HOME instead of container paths. */
public final class StandalonePaths {
    private StandalonePaths() {}

    public static Path home() {
        return io.dataease.utils.ConfigUtils.installationHome();
    }

    public static Path excelDirectory() {
        return resolveExcelDirectory(System.getProperty("dataease.standalone.excel-directory"));
    }

    static Path resolveExcelDirectory(String configured) {
        if(configured==null||configured.isBlank())return home().resolve("data/excel");
        Path path=Paths.get(configured);
        return (path.isAbsolute()?path:home().resolve(path)).toAbsolutePath().normalize();
    }

    public static void configureExcelDirectory(String configured) {
        Path directory=resolveExcelDirectory(configured);
        try{Files.createDirectories(directory);}
        catch(IOException e){throw new IllegalStateException("Unable to initialize Excel runtime directory",e);}
        System.setProperty("dataease.standalone.excel-directory",directory.toString());
    }

    static Path resolveRuntimePath(String configured, Path fallback) {
        if (configured == null || configured.isBlank()) return fallback.toAbsolutePath().normalize();
        Path path = Paths.get(configured);
        return (path.isAbsolute() ? path : home().resolve(path)).toAbsolutePath().normalize();
    }

    /** Resolve paths once so Spring beans and SDK resource constants agree. */
    public static void configureRuntimePaths(ConfigurableEnvironment environment) {
        Path data = resolveRuntimePath(environment.getProperty("dataease.path.data"), home().resolve("data"));
        Map<String, Object> resolved = new LinkedHashMap<>();
        resolved.put("dataease.path.data", data.toString());
        Map<String, Path> defaults = new LinkedHashMap<>();
        for (String name : new String[]{"upload", "excel", "export", "cache", "temp", "font", "static-resource", "report"}) {
            defaults.put(name, data.resolve(name));
        }
        defaults.put("exportData", resolveRuntimePath(environment.getProperty("dataease.path.export"), data.resolve("export")));
        defaults.put("ehcache", resolveRuntimePath(environment.getProperty("dataease.path.cache"), data.resolve("cache")).resolve("ehcache"));
        defaults.put("share-secret", home().resolve("conf/share-secret.json"));
        defaults.put("driver", home().resolve("lib"));
        for (var entry : defaults.entrySet()) {
            String key = "dataease.path." + entry.getKey();
            resolved.put(key, resolveRuntimePath(environment.getProperty(key), entry.getValue()).toString());
        }
        // Internationalization accepts Spring resource locations; normalize file locations only.
        String i18n = environment.getProperty("dataease.path.i18n", "file:" + data.resolve("i18n/custom"));
        if (i18n.startsWith("file:")) {
            i18n = "file:" + resolveRuntimePath(i18n.substring(5), data.resolve("i18n/custom"));
        }
        resolved.put("dataease.path.i18n", i18n);
        try {
            Files.createDirectories(data);
            for (String name : new String[]{"upload", "excel", "export", "exportData", "cache", "ehcache", "temp", "font", "static-resource", "report"}) {
                Files.createDirectories(Path.of((String) resolved.get("dataease.path." + name)));
            }
            for (String name : new String[]{"map", "geo", "map-origin", "appearance", "i18n/custom", "i18n/front"}) {
                Files.createDirectories(data.resolve(name));
            }
            Files.createDirectories(Path.of((String) resolved.get("dataease.path.share-secret")).getParent());
        } catch (IOException e) {
            throw new IllegalStateException("Unable to initialize configured DataEase runtime directories", e);
        }
        environment.getPropertySources().addFirst(new MapPropertySource("dataeaseRuntimePaths", resolved));
    }

    public static void prepare() {
        Path home = home();
        System.setProperty("dataease.home", home.toString());
        Path data = home.resolve("data");
        try {
            Files.createDirectories(data.resolve("upload"));
            Files.createDirectories(data.resolve("excel"));
            Files.createDirectories(data.resolve("export"));
            Files.createDirectories(data.resolve("cache"));
            Files.createDirectories(data.resolve("temp"));
            Files.createDirectories(home.resolve("logs"));
        } catch (IOException e) {
            throw new IllegalStateException("Unable to initialize DataEase runtime directories under " + home, e);
        }
        System.setProperty("java.io.tmpdir", data.resolve("temp").toString());
    }

    /**
     * Returns true only for an existing regular file physically contained by DATAEASE_HOME/web.
     * The URI is never decoded here; encoded traversal is rejected earlier by WhitelistUtils.
     */
    public static boolean isWebResource(String requestUri) {
        if (requestUri == null || requestUri.isBlank()) return false;
        String path = requestUri;
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        int semicolon = path.indexOf(';');
        if (semicolon >= 0) path = path.substring(0, semicolon);
        while (path.startsWith("/")) path = path.substring(1);
        if (path.isBlank() || path.contains("\\") || path.contains("..") || path.contains("%")
                || path.startsWith("de2api/") || path.startsWith("casbi/") || path.startsWith("oidcbi/")
                || !path.substring(path.lastIndexOf('/') + 1).contains(".")) return false;

        Path root = home().resolve("web").normalize();
        Path candidate = root.resolve(path).normalize();
        try {
            return candidate.startsWith(root) && Files.isRegularFile(candidate)
                    && candidate.toRealPath().startsWith(root.toRealPath());
        } catch (IOException | SecurityException e) {
            return false;
        }
    }
}
