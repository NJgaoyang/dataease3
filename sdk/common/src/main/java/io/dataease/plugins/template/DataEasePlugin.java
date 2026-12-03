package io.dataease.plugins.template;

import io.dataease.plugins.vo.DataEasePluginVO;

/** Retained only for source compatibility with the original community SDK. */
public interface DataEasePlugin {
    void loadPlugin();
    default void unloadPlugin() {
        throw new UnsupportedOperationException("Plugin installation is not supported");
    }
    default DataEasePluginVO getPluginInfo() throws Exception {
        throw new UnsupportedOperationException("Plugin installation is not supported");
    }
}
