package io.dataease.standalone;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Resolves writable runtime paths from DATAEASE_HOME instead of container paths. */
public final class StandalonePaths {
    private StandalonePaths() {}

    public static Path home() {
        String configured = System.getProperty("dataease.home");
        if (configured == null || configured.isBlank()) configured = System.getenv("DATAEASE_HOME");
        if (configured == null || configured.isBlank()) configured = System.getProperty("user.dir");
        return Paths.get(configured).toAbsolutePath().normalize();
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
