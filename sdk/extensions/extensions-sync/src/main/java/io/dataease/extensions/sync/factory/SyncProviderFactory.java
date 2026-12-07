package io.dataease.extensions.sync.factory;

import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.utils.SpringContextUtil;
import io.dataease.extensions.sync.model.datasource.DatasourceRole;
import io.dataease.extensions.sync.plugin.DataEaseSyncDatasourcePlugin;
import io.dataease.extensions.sync.provider.SyncProvider;
import io.dataease.extensions.sync.vo.DatasourceConfiguration;
import io.dataease.extensions.sync.vo.XpackPluginsSyncDatasourceVO;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Retains SDK signatures without enabling external synchronization plugins. */
public class SyncProviderFactory {
    public static SyncProvider getProvider(String type, Integer datasourceRole) throws DEException {
        if (type == null || type.isBlank() || !DatasourceRole.isValid(datasourceRole)) {
            DEException.throwException("同步数据源类型或角色无效");
        }
        var matched = Arrays.stream(DatasourceConfiguration.DatasourceType.values())
                .filter(t -> Objects.equals(t.getDatasourceRole(), datasourceRole))
                .filter(t -> t.getType().equalsIgnoreCase(type.trim()))
                .findFirst().orElse(null);
        if (matched == null) {
            DEException.throwException("独立部署不支持外部同步数据源插件");
        }
        return SpringContextUtil.getApplicationContext().getBean(matched.getProviderClassName(), SyncProvider.class);
    }

    public static SyncProvider getInstance(String type, Integer datasourceRole) {
        return null;
    }

    public static void loadPlugin(String type, Integer datasourceRole, DataEaseSyncDatasourcePlugin plugin) {
        DEException.throwException("独立部署不支持外部同步数据源插件");
    }

    public static List<XpackPluginsSyncDatasourceVO> getDatasourceConfigList() {
        return List.of();
    }
}
