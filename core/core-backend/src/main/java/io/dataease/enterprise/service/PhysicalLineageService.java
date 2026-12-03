package io.dataease.enterprise.service;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.datasource.server.DatasourceMetadataSource;
import io.dataease.enterprise.init.EnterpriseMenuBootstrap;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.extensions.datasource.dto.TableField;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** On-demand physical column inspection. No business rows are read or copied. */
@Service
public class PhysicalLineageService {
    private final JdbcTemplate jdbc;
    private final ResourceAuthorizationService authorization;
    private final DatasourceMetadataSource physical;
    public PhysicalLineageService(JdbcTemplate jdbc, ResourceAuthorizationService authorization,
                                  DatasourceMetadataSource physical) {
        this.jdbc=jdbc; this.authorization=authorization; this.physical=physical;
    }

    public record Column(String name, String label, String type) {}
    public record Mapping(String physicalColumn, String fieldId, String fieldName) {}
    public record Result(List<Column> columns, List<Mapping> mappings, List<String> warnings) {}
    record SavedField(String id, String name, String originName) {}

    public Result inspect(long datasetId, long datasourceId, String table) {
        authorization.require(new BusiPerCheckDTO(EnterpriseMenuBootstrap.LINEAGE,BusiResourceEnum.MENU,AuthEnum.READ));
        // Physical schema and field names can expose restricted information.
        authorization.require(new BusiPerCheckDTO(datasetId,BusiResourceEnum.DATASET,AuthEnum.AUTH));
        authorization.require(new BusiPerCheckDTO(datasourceId,BusiResourceEnum.DATASOURCE,AuthEnum.AUTH));
        if(datasetId<=0||datasourceId<=0||table==null||table.isBlank()||table.length()>512)
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");

        // Restrict to exact direct table inputs in the selected dataset. SQL outputs
        // cannot be treated as physical columns without expression-level resolution.
        var inputIds=jdbc.query("""
                SELECT id FROM core_dataset_table
                WHERE dataset_group_id=? AND datasource_id=? AND type='db'
                  AND BINARY table_name=BINARY ?
                ORDER BY id LIMIT 101
                """,(r,i)->r.getLong(1),datasetId,datasourceId,table);
        if(inputIds.isEmpty())throw DEException.of(ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
        Set<String> warnings=new LinkedHashSet<>();
        if(inputIds.size()>100)warnings.add("INPUT_LIMIT");
        List<SavedField> saved=jdbc.query("""
                SELECT f.id,f.name,f.origin_name
                FROM core_dataset_table_field f
                JOIN core_dataset_table t ON f.dataset_table_id=t.id
                WHERE f.dataset_group_id=? AND t.dataset_group_id=? AND t.datasource_id=?
                  AND t.type='db' AND BINARY t.table_name=BINARY ?
                  AND f.chart_id IS NULL AND f.ext_field=0
                ORDER BY f.id LIMIT 1001
                """,(r,i)->new SavedField(r.getString(1),r.getString(2),r.getString(3)),
                datasetId,datasetId,datasourceId,table);
        if(saved.size()>1000)warnings.add("FIELD_LIMIT");

        // Use the existing exact-name physical catalog and metadata provider.
        // No user-provided identifier is interpolated into SQL here.
        var catalog=physical.openCatalog(datasourceId);
        if(!catalog.labels().containsKey(table))
            return new Result(List.of(),List.of(),List.of("PHYSICAL_TABLE_MISSING"));
        List<TableField> fields=catalog.fields(table);
        if(fields.size()>1000)warnings.add("PHYSICAL_FIELD_LIMIT");
        Map<String,Column> columns=new LinkedHashMap<>();
        for(var field:fields.stream().limit(1000).toList()){
            if(field.getOriginName()==null||field.getOriginName().isBlank())continue;
            columns.putIfAbsent(field.getOriginName(),new Column(field.getOriginName(),field.getName(),field.getFieldType()));
        }
        List<Mapping> mappings=matchColumns(columns.keySet(),saved.stream().limit(1000).toList());
        if(mappings.size()<Math.min(1000,saved.size()))warnings.add("FIELD_UNRESOLVED");
        return new Result(List.copyOf(columns.values()),mappings,List.copyOf(warnings));
    }

    static List<Mapping> matchColumns(Set<String> physicalNames,List<SavedField> saved) {
        return saved.stream().filter(f->f.originName()!=null&&physicalNames.contains(f.originName()))
                .map(f->new Mapping(f.originName(),f.id(),f.name())).toList();
    }
}
