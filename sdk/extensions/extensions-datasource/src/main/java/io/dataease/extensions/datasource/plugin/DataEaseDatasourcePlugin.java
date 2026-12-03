package io.dataease.extensions.datasource.plugin;

import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.datasource.vo.XpackPluginsDatasourceVO;
import io.dataease.plugins.template.DataEasePlugin;
import io.dataease.plugins.vo.DataEasePluginVO;
import java.util.List;

/** Legacy type for SDK compatibility. No driver extraction or extension loading. */
public abstract class DataEaseDatasourcePlugin extends Provider implements DataEasePlugin {
    @Override
    public List<String> getSchema(DatasourceRequest datasourceRequest) { return List.of(); }
    @Override
    public void loadPlugin() { DEException.throwException("不支持插件安装"); }
    @Override
    public void unloadPlugin() { DEException.throwException("不支持插件卸载"); }
    public DataEasePluginVO getPluginMetadata() {
        DEException.throwException("不支持插件元数据");
        return null;
    }
    public XpackPluginsDatasourceVO getConfig() {
        DEException.throwException("不支持插件配置");
        return null;
    }
}
