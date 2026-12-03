package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.datasource.provider.ExcelFileGuard;
import io.dataease.datasource.provider.ExcelUtils;
import io.dataease.datasource.server.DatasourceMetadataSource;
import io.dataease.enterprise.init.EnterpriseMenuBootstrap;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.file.*;
import java.util.*;

/** Only stored, authorized local Excel datasource files can be inspected. */
@Service
public class ExcelFormulaLineageService {
    private final JdbcTemplate jdbc;
    private final ResourceAuthorizationService authorization;
    private final DatasourceMetadataSource physical;
    private final ObjectMapper json;
    public ExcelFormulaLineageService(JdbcTemplate jdbc,ResourceAuthorizationService authorization,
                                      DatasourceMetadataSource physical,ObjectMapper json){
        this.jdbc=jdbc;this.authorization=authorization;this.physical=physical;this.json=json;
    }
    public record Mapping(String target,String upstreamSheet,String upstreamRange){}
    public record Result(String sheet,List<Mapping> dependencies,List<String> unresolved,List<String> warnings){}
    public Result inspect(long datasetId,long datasourceId,String table){
        authorization.require(new BusiPerCheckDTO(EnterpriseMenuBootstrap.LINEAGE,BusiResourceEnum.MENU,AuthEnum.READ));
        authorization.require(new BusiPerCheckDTO(datasetId,BusiResourceEnum.DATASET,AuthEnum.AUTH));
        authorization.require(new BusiPerCheckDTO(datasourceId,BusiResourceEnum.DATASOURCE,AuthEnum.AUTH));
        if(table==null||table.isBlank()||table.length()>512)throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        if(jdbc.query("""
                SELECT id FROM core_dataset_table WHERE dataset_group_id=? AND datasource_id=?
                AND type='db' AND BINARY table_name=BINARY ? LIMIT 1
                """,(r,i)->r.getLong(1),datasetId,datasourceId,table).isEmpty())
            throw DEException.of(ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
        var source=physical.datasource(datasourceId);
        if(!"Excel".equalsIgnoreCase(source.getType()))return warning("EXCEL_FORMULA_UNSUPPORTED");
        try{
            String config=source.getConfiguration();
            if(config==null||config.length()>4_000_000)return warning("EXCEL_FORMULA_UNAVAILABLE");
            var sheets=json.readTree(config);
            if(!sheets.isArray()||sheets.size()>1000)return warning("EXCEL_FORMULA_UNAVAILABLE");
            String file=null,sheet=null;
            for(var entry:sheets){
                if(!table.equals(entry.path("deTableName").asText()))continue;
                if(file!=null)return warning("EXCEL_FORMULA_UNAVAILABLE");
                file=entry.path("path").asText(null);sheet=entry.path("tableName").asText(null);
            }
            if(file==null||sheet==null||sheet.isBlank())return warning("EXCEL_FORMULA_UNAVAILABLE");
            if(!file.toLowerCase(Locale.ROOT).endsWith(".xlsx"))return warning("EXCEL_FORMULA_UNSUPPORTED");
            Set<String> allowed=new HashSet<>();
            for(var entry:sheets)if(file.equals(entry.path("path").asText())&&entry.path("tableName").isTextual())
                allowed.add(entry.path("tableName").asText());
            Path root=Path.of(ExcelUtils.getExcelPath());
            Path resolved=ExcelFileGuard.resolve(root,file);
            if(Files.size(resolved)>10*1024*1024)return warning("EXCEL_FORMULA_LIMIT");
            try(var stream=ExcelFileGuard.open(root,file)){
                var result=ExcelWorkbookLineage.inspect(stream,sheet,allowed);
                return new Result(sheet,result.dependencies().stream().map(d->new Mapping(d.target(),d.upstreamSheet(),d.upstreamRange())).toList(),
                        result.unresolved(),result.warnings());
            }
        }catch(Exception ex){
            // Do not return filesystem paths, formula text, cell values or parser exceptions.
            return warning("EXCEL_FORMULA_UNAVAILABLE");
        }
    }
    private static Result warning(String code){return new Result("",List.of(),List.of(),List.of(code));}
}
