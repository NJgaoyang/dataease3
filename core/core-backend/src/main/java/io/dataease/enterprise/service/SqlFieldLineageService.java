package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.datasource.server.DatasourceMetadataSource;
import io.dataease.enterprise.init.EnterpriseMenuBootstrap;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class SqlFieldLineageService {
    private final JdbcTemplate jdbc;
    private final ResourceAuthorizationService authorization;
    private final DatasourceMetadataSource physical;
    private final ObjectMapper json;
    private final SqlProjectionIndex projectionIndex;
    public SqlFieldLineageService(JdbcTemplate jdbc,ResourceAuthorizationService authorization,
                                  DatasourceMetadataSource physical,ObjectMapper json,SqlProjectionIndex projectionIndex){
        this.jdbc=jdbc;this.authorization=authorization;this.physical=physical;this.json=json;
        this.projectionIndex=projectionIndex;
    }
    private record Input(long datasource,String info){}
    private record Field(String id,String name,String origin){}
    public record Mapping(String output,String fieldId,String fieldName,String table,String column){}
    public record ControlMapping(String kind,String table,String column){}
    public record Result(List<Mapping> mappings,List<String> unresolved,List<String> warnings,List<ControlMapping> controls){}
    private SqlProjectionLineage.Analysis localProjections(long datasetId,Input input,long inputId,String sql)throws Exception{
        var catalog=physical.openCatalog(input.datasource());
        return projectionIndex.resolveAnalysis(datasetId,inputId,input.datasource(),sql,"",table->{
            if(!catalog.labels().containsKey(table))throw new IllegalArgumentException("Unavailable table");
            return catalog.fields(table).stream().map(f->f.getOriginName()).toList();
        });
    }
    public Result inspect(long datasetId,long inputId){
        authorization.require(new BusiPerCheckDTO(EnterpriseMenuBootstrap.LINEAGE,BusiResourceEnum.MENU,AuthEnum.READ));
        authorization.require(new BusiPerCheckDTO(datasetId,BusiResourceEnum.DATASET,AuthEnum.AUTH));
        var input=jdbc.query("""
                SELECT datasource_id,info FROM core_dataset_table
                WHERE id=? AND dataset_group_id=? AND type='sql' AND datasource_id IS NOT NULL
                """,(r,i)->new Input(r.getLong(1),r.getString(2)),inputId,datasetId).stream().findFirst()
                .orElseThrow(()->DEException.of(ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found"));
        authorization.require(new BusiPerCheckDTO(input.datasource(),BusiResourceEnum.DATASOURCE,AuthEnum.AUTH));
        var fields=jdbc.query("""
                SELECT id,name,origin_name FROM core_dataset_table_field
                WHERE dataset_group_id=? AND dataset_table_id=? AND chart_id IS NULL AND ext_field=0
                ORDER BY id LIMIT 1001
                """,(r,i)->new Field(r.getString(1),r.getString(2),r.getString(3)),datasetId,inputId);
        Set<String> warnings=new LinkedHashSet<>();
        if(fields.size()>1000)warnings.add("FIELD_LIMIT");
        SqlProjectionLineage.Analysis analysis;
        try{
            if(input.info()==null||input.info().length()>400000)throw new IllegalArgumentException("SQL metadata");
            String sql=new String(Base64.getDecoder().decode(json.readTree(input.info()).path("sql").asText()),StandardCharsets.UTF_8);
            if(LineageSqlTemplate.conditional(sql))warnings.add("SQL_CONTROL_CONDITIONAL");
            var source=physical.datasource(input.datasource());
            if("StarRocks".equalsIgnoreCase(source.getType())){
                var schema=new io.dataease.extensions.datasource.dto.DatasourceSchemaDTO();
                io.dataease.utils.BeanUtils.copyBean(schema,source);
                SqlProjectionLineage.Analysis qualified=null;
                try(var holder=io.dataease.extensions.datasource.factory.ProviderFactory.getProvider(source.getType()).getConnection(schema)){
                    var reader=StarRocksColumnCatalog.open(holder.getConnection());
                    if(reader!=null)qualified=projectionIndex.resolveAnalysis(datasetId,inputId,input.datasource(),sql,reader.contextKey(),reader::columns);
                }
                // Release the first connection before a legacy provider opens another.
                analysis=qualified==null?localProjections(datasetId,input,inputId,sql):qualified;
            }else analysis=localProjections(datasetId,input,inputId,sql);
        }catch(Exception e){
            warnings.add("SQL_PROJECTION_UNRESOLVED");
            return new Result(List.of(),fields.stream().limit(1000).map(Field::name).toList(),List.copyOf(warnings),List.of());
        }
        Map<String,List<SqlProjectionLineage.Projection>> outputs=new HashMap<>();
        for(var projection:analysis.projections())outputs.computeIfAbsent(projection.output(),key->new ArrayList<>()).add(projection);
        List<Mapping> result=new ArrayList<>();
        List<String> unresolved=new ArrayList<>();
        for(var field:fields.stream().limit(1000).toList()){
            var matches=outputs.getOrDefault(field.origin(),List.of());
            if(matches.size()!=1||!matches.getFirst().complete()){unresolved.add(field.name());continue;}
            var origins=matches.getFirst().origins();
            if(origins.isEmpty()){unresolved.add(field.name());continue;}
            if(result.size()+origins.size()>5000){warnings.add("FIELD_LIMIT");break;}
            for(var origin:origins)result.add(new Mapping(field.origin(),field.id(),field.name(),origin.table(),origin.column()));
        }
        if(!unresolved.isEmpty())warnings.add("SQL_PROJECTION_PARTIAL");
        List<ControlMapping> controls=new ArrayList<>();
        for(var control:analysis.controls()){
            if(!control.complete())warnings.add("SQL_CONTROL_PARTIAL");
            for(var origin:control.origins().stream().sorted(Comparator.comparing(SqlProjectionLineage.Origin::table)
                    .thenComparing(SqlProjectionLineage.Origin::column)).toList()){
                controls.add(new ControlMapping(control.kind(),origin.table(),origin.column()));
            }
        }
        return new Result(List.copyOf(result),List.copyOf(unresolved),List.copyOf(warnings),List.copyOf(controls));
    }
}
