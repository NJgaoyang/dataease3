package io.dataease.extensions.sync.plugin;

import io.dataease.exception.DEException;
import io.dataease.utils.ConfigUtils;
import io.dataease.extensions.sync.factory.SyncProviderFactory;
import io.dataease.extensions.sync.model.datasource.DatasourceRequest;
import io.dataease.extensions.sync.provider.SyncProvider;
import io.dataease.extensions.sync.vo.XpackPluginsSyncDatasourceVO;
import io.dataease.license.utils.JsonUtil;
import io.dataease.plugins.template.DataEasePlugin;
import io.dataease.plugins.vo.DataEasePluginVO;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * DataEase同步数据源插件抽象类
 *
 * @author jianneng
 **/
public abstract class DataEaseSyncDatasourcePlugin extends SyncProvider implements DataEasePlugin {
    @Override
    public List<String> getSchema(DatasourceRequest datasourceRequest) {
        return new ArrayList<>();
    }

    @Override
    public void loadPlugin() {
        XpackPluginsSyncDatasourceVO datasourceConfig = getConfig();
        SyncProviderFactory.loadPlugin(datasourceConfig.getType(), datasourceConfig.getDatasourceRole(), this);
    }

    protected Path getDriverDirectory() {
        return resolveDriverDirectory(null);
    }

    @Override
    public DataEasePluginVO getPluginInfo() throws Exception {
        return SyncPluginInfoLoader.load(getClass());
    }

    public XpackPluginsSyncDatasourceVO getConfig() {
        DataEasePluginVO pluginInfo = null;
        try {
            pluginInfo = getPluginInfo();
        } catch (Exception e) {
            DEException.throwException(e);
        }
        String config = pluginInfo.getConfig();
        XpackPluginsSyncDatasourceVO vo = JsonUtil.parseObject(config, XpackPluginsSyncDatasourceVO.class);
        vo.setIcon(pluginInfo.getIcon());
        return vo;
    }

    /** Compatibility signature only: standalone does not load external sync drivers. */
    public static Path resolveDriverDirectory(String configuredPath) {
        return ConfigUtils.installationHome().resolve("lib");
    }

    @Override
    public void unloadPlugin() {
        // 同数据库另一端仍可能使用驱动，卸载不删除共享依赖
    }
}
