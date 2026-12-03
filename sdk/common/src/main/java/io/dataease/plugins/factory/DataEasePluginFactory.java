package io.dataease.plugins.factory;

import io.dataease.plugins.template.DataEasePlugin;
import java.util.Map;

/** Legacy SDK signatures only. This distribution does not register plugins. */
public final class DataEasePluginFactory {
    private DataEasePluginFactory() {}
    public static void loadTemplate(String moduleName, DataEasePlugin plugin) {
        throw new UnsupportedOperationException("Plugin installation is not supported");
    }
    public static DataEasePlugin getTemplate(String moduleName) { return null; }
    public static void unloadTemplate(String moduleName) {
        throw new UnsupportedOperationException("Plugin installation is not supported");
    }
    public static Map<String,DataEasePlugin> templates() { return Map.of(); }
}
