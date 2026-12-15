package io.dataease.dataset.manage;

import io.dataease.constant.CacheConstant;
import io.dataease.datasource.manage.DatasetTableQueryManage;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasetTableDTO;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.i18n.Translator;
import io.dataease.utils.CacheUtils;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * 数据集表和字段缓存管理
 * 表缓存：key = identity + revision + datasourceId，value = List（该数据源下所有表）
 * 字段缓存：key = identity + revision + datasourceId + tableName，value = List（该表下所有字段）
 */
@Component
public class DatasetCacheManage {
    @Resource
    private DatasetTableQueryManage datasetTableQueryManage;
    @Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;

    private String scopedKey(Long datasourceId, String tableName) {
        var actor = io.dataease.enterprise.security.EnterpriseIdentityContext.verifiedActor();
        // Share, anonymous and background operations must not reuse authenticated metadata.
        if (actor == null || actor.sessionId() == null) return null;
        return actor.userId() + ":" + actor.organizationId() + ":" + actor.sessionId() + ":"
                + dataPolicyRevision.securityCurrent() + ":" + dataPolicyRevision.deletionCurrent()
                + ":" + datasourceId + ":" + (tableName == null ? "" : tableName);
    }

    /**
     * 缓存某个数据源下的所有表
     */
    public void cacheTablesByDatasource(Long datasourceId, List<DatasetTableDTO> tables) {
        if (datasourceId == null || tables == null) return;
        String cacheKey = scopedKey(datasourceId, null);
        if (cacheKey == null) return;
        List<String> tableNames = tables.stream().map(DatasetTableDTO::getTableName).toList();
        CacheUtils.put(CacheConstant.DatasetCacheConstant.DATASET_TABLE_CACHE, cacheKey, tableNames);
    }

    /**
     * 缓存某个表下的所有字段
     */
    public void cacheFieldsByTable(Long datasourceId, String tableName, List<DatasetTableFieldDTO> fields) {
        if (datasourceId == null || StringUtils.isBlank(tableName) || fields == null) return;
        String cacheKey = scopedKey(datasourceId, tableName);
        if (cacheKey == null) return;
        List<String> fieldNames = fields.stream().map(DatasetTableFieldDTO::getOriginName).toList();
        CacheUtils.put(CacheConstant.DatasetCacheConstant.DATASET_FIELD_CACHE, cacheKey, fieldNames);
    }

    /**
     * 获取某个数据源下的所有表，缓存未命中则查询数据源并缓存
     */
    public List<String> getCachedTablesByDatasource(Long datasourceId) {
        if (datasourceId == null) return Collections.emptyList();
        String cacheKey = scopedKey(datasourceId, null);
        Object cached = cacheKey == null ? null : CacheUtils.get(CacheConstant.DatasetCacheConstant.DATASET_TABLE_CACHE, cacheKey);
        if (cached != null) {
            return (List<String>) cached;
        } else {
            DatasetTableDTO dto = new DatasetTableDTO();
            dto.setDatasourceId(datasourceId);
            List<DatasetTableDTO> tables = datasetTableQueryManage.getTables(dto);
            List<String> names = tables.stream().map(DatasetTableDTO::getTableName).toList();
            // Never publish an earlier revision under a newly observed generation.
            if (cacheKey != null && cacheKey.equals(scopedKey(datasourceId, null)))
                CacheUtils.put(CacheConstant.DatasetCacheConstant.DATASET_TABLE_CACHE, cacheKey, names);
            return names;
        }
    }

    /**
     * 获取某个表下的所有字段，缓存未命中则查询并缓存
     */
    public List<String> getCachedFieldsByTable(Long datasourceId, String tableName) {
        if (datasourceId == null || StringUtils.isBlank(tableName)) return Collections.emptyList();
        String cacheKey = scopedKey(datasourceId, tableName);
        Object cached = cacheKey == null ? null : CacheUtils.get(CacheConstant.DatasetCacheConstant.DATASET_FIELD_CACHE, cacheKey);
        if (cached != null) {
            return (List<String>) cached;
        }
        return null;
    }

    /**
     * 校验表是否存在：必须在该数据源的已加载表清单中精确匹配。
     * 表名缺失或表目录为空时 fail-closed 拒绝，不再放行。
     */
    public void validateTable(Long datasourceId, String tableName) {
        if (datasourceId == null || StringUtils.isBlank(tableName)) {
            DEException.throwException(Translator.get("i18n_dataset_table_not_exist"));
        }
        List<String> cachedTables = getCachedTablesByDatasource(datasourceId);
        boolean exists = cachedTables.stream()
                .anyMatch(t -> StringUtils.equalsIgnoreCase(t, tableName));
        if (!exists) {
            DEException.throwException(Translator.get("i18n_dataset_table_not_exist"));
        }
    }
}
