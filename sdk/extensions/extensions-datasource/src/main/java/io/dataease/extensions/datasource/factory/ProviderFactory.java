package io.dataease.extensions.datasource.factory;

import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.plugin.DataEaseDatasourcePlugin;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.datasource.utils.SpringContextUtil;
import io.dataease.extensions.datasource.vo.DatasourceConfiguration;
import io.dataease.extensions.datasource.vo.XpackPluginsDatasourceVO;
import java.util.Arrays;
import java.util.List;

/** Built-in providers only; legacy extension signatures are deliberately inert. */
public class ProviderFactory {
    public static Provider getProvider(String type) throws DEException {
        if ("es".equalsIgnoreCase(type))
            return SpringContextUtil.getApplicationContext().getBean("esProvider", Provider.class);
        if (isCalciteDatasource(type))
            return SpringContextUtil.getApplicationContext().getBean("calciteProvider", Provider.class);
        DEException.throwException("不支持该数据源类型");
        return null;
    }
    public static boolean isCalciteDatasource(String type) {
        return type!=null&&!"es".equalsIgnoreCase(type)&&Arrays.stream(DatasourceConfiguration.DatasourceType.values())
                .anyMatch(datasourceType -> datasourceType.getType().equals(type));
    }
    public static Provider getDefaultProvider() {
        return SpringContextUtil.getApplicationContext().getBean("calciteProvider", Provider.class);
    }
    public static Provider getInstance(String type) {
        DEException.throwException("不支持插件数据源");
        return null;
    }
    public static void loadPlugin(String type, DataEaseDatasourcePlugin plugin) {
        DEException.throwException("不支持插件安装");
    }
    public static List<XpackPluginsDatasourceVO> getDsConfigList() { return List.of(); }
}
