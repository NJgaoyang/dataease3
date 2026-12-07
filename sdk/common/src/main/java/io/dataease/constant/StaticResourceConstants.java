package io.dataease.constant;

import io.dataease.utils.ConfigUtils;

import java.io.File;
import java.nio.file.Path;

import static io.dataease.utils.StaticResourceUtils.ensureSuffix;


public class StaticResourceConstants {

    public static final String FILE_PROTOCOL = "file:";

    public static final String FILE_SEPARATOR = File.separator;

    public static String USER_HOME = getHomeData();

    public static String WORK_DIR = staticResourceDirectory();

    // 宿主机持久化目录仅保存用户修改后的内置地图覆盖文件
    public static String MAP_DIR = ensureSuffix(USER_HOME, FILE_SEPARATOR) + "map";
    // 镜像内置地图只作为只读原始文件和静态资源回退来源
    public static String MAP_ORIGIN_DIR = ensureSuffix(USER_HOME, FILE_SEPARATOR) + "map-origin";
    public static String CUSTOM_MAP_DIR = ensureSuffix(USER_HOME, FILE_SEPARATOR) + "geo";
    public static String APPEARANCE_DIR = ensureSuffix(USER_HOME, FILE_SEPARATOR) + "appearance";
    public static String REPORT_DIR = ConfigUtils.runtimePath("dataease.path.report", Path.of(USER_HOME, "report")).toString();
    public static String PLUGIN_DIR = ensureSuffix(USER_HOME, FILE_SEPARATOR) + "plugin";
    public static String I18N_DIR = ensureSuffix(USER_HOME, FILE_SEPARATOR) + "i18n/front";

    public static String MAP_URL = "/map";
    public static String GEO_URL = "/geo";
    public static String I18N_URL = "/i18n";

    /**
     * Upload prefix.
     */
    public final static String UPLOAD_URL_PREFIX = "static-resource";

    /**
     * url separator.
     */
    public static final String URL_SEPARATOR = "/";

    public static String getHomeData() {
        return ConfigUtils.runtimePath("dataease.path.data",
                ConfigUtils.installationHome().resolve("data")).toString();
    }

    private static String staticResourceDirectory() {
        return ensureSuffix(ConfigUtils.runtimePath("dataease.path.static-resource",
                Path.of(USER_HOME).resolve("static-resource")).toString(), FILE_SEPARATOR);
    }

    /** Refresh paths once configuration has been loaded, before resource beans are created. */
    public static void configurePaths() {
        USER_HOME = getHomeData();
        WORK_DIR = staticResourceDirectory();
        MAP_DIR = Path.of(USER_HOME, "map").toString();
        MAP_ORIGIN_DIR = Path.of(USER_HOME, "map-origin").toString();
        CUSTOM_MAP_DIR = Path.of(USER_HOME, "geo").toString();
        APPEARANCE_DIR = Path.of(USER_HOME, "appearance").toString();
        REPORT_DIR = ConfigUtils.runtimePath("dataease.path.report", Path.of(USER_HOME, "report")).toString();
        PLUGIN_DIR = Path.of(USER_HOME, "plugin").toString();
        I18N_DIR = Path.of(USER_HOME, "i18n", "front").toString();
    }
}
