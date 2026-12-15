package io.dataease.dataset.manage;

import io.dataease.ai.support.AiErrors;
import io.dataease.api.dataset.union.UnionDTO;
import io.dataease.api.ai.conversation.AiReportPlan.Filter;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.datasource.utils.DatasourceUtils;
import io.dataease.engine.sql.SQLProvider;
import io.dataease.engine.trans.Table2SQLObj;
import io.dataease.engine.trans.WhereTree2Str;
import io.dataease.engine.utils.Utils;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.JdbcQueryCancellation;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.datasource.dto.*;
import io.dataease.extensions.datasource.factory.ProviderFactory;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.ColumnPermissionItem;
import org.springframework.stereotype.Component;

import java.util.*;

/** Read-only, same-source StarRocks detail join. Each stored input has its own
 * row policy inside its subquery, before INNER/LEFT JOIN. No client SQL,
 * persisted policy SQL, arbitrary provider calls or per-user query caching. */
@Component
public class DatasetAuthorizedJoinQuery {
    public static final int LIMIT=200;
    public record Side(Long dataset,List<Long> fields,List<Filter> filters){}
    public record Column(String id,String name){}
    public record Result(List<Column> leftColumns,List<Column> rightColumns,List<List<String>> rows,boolean limited){}
    record Compiled(Long source,Map<Long,DatasourceSchemaDTO> sources,String sql,List<Column> columns,Integer keyType){}
    private final DatasetQueryManage datasets;
    private final DatasetSqlCompiler compiler;
    private final PermissionManage permissions;
    private final VisualizationResourceGuard guard;
    private final ResourceAuthorizationService authorization;
    public DatasetAuthorizedJoinQuery(DatasetQueryManage datasets,DatasetSqlCompiler compiler,PermissionManage permissions,
                                      VisualizationResourceGuard guard,ResourceAuthorizationService authorization){
        this.datasets=datasets;this.compiler=compiler;this.permissions=permissions;this.guard=guard;this.authorization=authorization;
    }
    private void authorize(Long id){
        guard.dataset(id,AuthEnum.READ);
        guard.dataset(id,AuthEnum.USER);
        authorization.requireReferenceOrganization(BusiResourceEnum.DATASET,id,EnterpriseIdentityContext.requireVerifiedActor().organizationId());
    }
    /** Only persisted physical-table unions or stable variable-free SQL on a single native source.
     * Refuse nested WITH because the current provider has a legacy CTE lifting transformation. */
    static boolean supported(List<UnionDTO> union){
        if(!DatasetSqlCompiler.stableStarRocksTables(union))return false;
        var queue=new ArrayDeque<>(union);
        while(!queue.isEmpty()){
            var node=queue.remove();
            var table=node.getCurrentDs();
            if(!"db".equalsIgnoreCase(table.getType())){
                var info=io.dataease.utils.JsonUtil.parseObject(table.getInfo(),io.dataease.api.dataset.union.DatasetTableInfoDTO.class);
                var sql=new String(Base64.getDecoder().decode(info.getSql()),java.nio.charset.StandardCharsets.UTF_8);
                if(!sql.stripLeading().toUpperCase(Locale.ROOT).startsWith("SELECT")||
                        java.util.regex.Pattern.compile("(?i)\\bWITH\\b").matcher(sql).find())return false;
            }
            if(node.getChildrenDs()!=null)queue.addAll(node.getChildrenDs());
        }
        return true;
    }
    Compiled compile(Side side) throws Exception{
        if(side==null||side.dataset()==null||side.dataset()<=0||side.fields()==null||side.fields().isEmpty()||
                side.fields().size()>8||new HashSet<>(side.fields()).size()!=side.fields().size()||
                side.fields().stream().anyMatch(id->id==null||id<=0)||
                side.filters()!=null&&side.filters().size()>6)throw AiErrors.error("invalid");
        authorize(side.dataset());
        var stored=datasets.getForCount(side.dataset());
        if(stored==null||!Objects.equals(stored.getId(),side.dataset())||!"dataset".equals(stored.getNodeType())||
                Boolean.TRUE.equals(stored.getIsCross())||!supported(stored.getUnion())||
                stored.getAllFields()==null||stored.getAllFields().isEmpty())throw AiErrors.error("unsupported");
        var all=stored.getAllFields();
        Map<String,ColumnPermissionItem> masks=new HashMap<>();
        var allowed=new HashMap<Long,DatasetTableFieldDTO>();
        for(var field:permissions.filterColumnPermissions(all,masks,side.dataset(),null))
            if(Objects.equals(field.getDatasetGroupId(),side.dataset())&&field.getChartId()==null&&
                    Boolean.TRUE.equals(field.getChecked())&&Objects.equals(field.getExtField(),0)&&
                    field.getDeType()!=null&&Objects.equals(field.getDeType(),field.getDeExtractType())&&
                    Set.of(0,2,3).contains(field.getDeType())&&!Boolean.TRUE.equals(field.getDesensitized())&&
                    !masks.containsKey(field.getDataeaseName()))allowed.put(field.getId(),field);
        for(Long id:side.fields())if(!allowed.containsKey(id))throw AiErrors.error("forbidden");
        // Validate filter fields and literals before compiling a SQL fragment.
        for(var filter:Objects.requireNonNullElse(side.filters(),List.<Filter>of())){
            if(filter==null||filter.fieldId()==null||!filter.fieldId().matches("[1-9][0-9]{0,18}"))throw AiErrors.error("invalid");
            var field=allowed.get(Long.valueOf(filter.fieldId()));
            if(field==null)throw AiErrors.error("forbidden");
            literal(field.getDeType(),filter);
        }
        var map=compiler.getUnionSQLForStoredDataset(side.dataset(),null);
        if(map==null||!(map.get("dsMap") instanceof Map<?,?>)||!(map.get("sql") instanceof String unionSql)||
                !(map.get("field") instanceof List<?> compiledFields)||
                !(map.get("tableFieldWithValues") instanceof List<?> params)||!params.isEmpty())throw AiErrors.error("unsupported");
        @SuppressWarnings("unchecked") var sources=(Map<Long,DatasourceSchemaDTO>)map.get("dsMap");
        if(sources.size()!=1||!"StarRocks".equals(sources.values().iterator().next().getType()))throw AiErrors.error("unsupported");
        DatasourceUtils.checkDsStatus(sources);
        var aliases=new HashMap<Long,String>();var seenAliases=new HashSet<String>();
        for(var value:compiledFields){
            if(!(value instanceof DatasetTableFieldDTO field)||field.getId()==null||field.getDataeaseName()==null)continue;
            if(aliases.putIfAbsent(field.getId(),field.getDataeaseName())!=null||
                    !seenAliases.add(field.getDataeaseName().toLowerCase(Locale.ROOT)))throw AiErrors.error("unsupported");
        }
        // Project the exact native physical value, not a formatted chart axis or floating-point cast.
        SQLMeta meta=new SQLMeta();
        Table2SQLObj.table2sqlobj(meta,null,"("+Utils.replaceSchemaAlias(unionSql,sources)+")",false);
        var projection=new ArrayList<SQLObj>();var columns=new ArrayList<Column>();
        for(int i=0;i<side.fields().size();i++){
            var id=side.fields().get(i);var field=allowed.get(id);
            projection.add(SQLObj.builder().fieldName(meta.getTable().getTableAlias()+"."+quote(alias(field,aliases)))
                    .fieldAlias("f"+i).build());
            columns.add(new Column(id.toString(),Objects.toString(field.getName(),"")));
        }
        meta.setXFields(projection);
        var clauses=new ArrayList<String>();
        for(var filter:Objects.requireNonNullElse(side.filters(),List.<Filter>of())){
            var field=allowed.get(Long.valueOf(filter.fieldId()));
            clauses.add(meta.getTable().getTableAlias()+"."+quote(alias(field,aliases))+" "+literal(field.getDeType(),filter));
        }
        if(!clauses.isEmpty())meta.setCustomWheres("("+String.join(" AND ",clauses)+")");
        // Security predicates use the original trusted dataset fields, including fields not projected.
        WhereTree2Str.transFilterTrees(meta,permissions.getRowPermissionsTree(side.dataset(),null),all,false,sources,
                Utils.getParams(all),null,null);
        String sql=ProviderFactory.getProvider("StarRocks").rebuildSQL(SQLProvider.createQuerySQL(meta,false,false,false),meta,false,sources);
        if(sql==null||sql.isBlank()||sql.length()>262144)throw AiErrors.error("unsupported");
        return new Compiled(sources.keySet().iterator().next(),sources,sql,List.copyOf(columns),allowed.get(side.fields().getFirst()).getDeType());
    }
    private static String alias(DatasetTableFieldDTO field,Map<Long,String> aliases){
        String name=aliases.get(field.getId());
        if(!Objects.equals(name,field.getDataeaseName())||name==null)throw AiErrors.error("scope_changed");
        return name;
    }
    static String quote(String name){
        if(name==null||!name.matches("[A-Za-z0-9_]{1,128}"))throw AiErrors.error("unsupported");
        return "`"+name+"`";
    }
    static String literal(Integer type,Filter filter){
        if(filter.value()==null||filter.value().isBlank()||filter.value().length()>100||filter.operator()==null)
            throw AiErrors.error("invalid");
        String op=switch(filter.operator()){
            case "eq" -> "=";case "not_eq" -> "<>";case "lt" -> "<";case "le" -> "<=";
            case "gt" -> ">";case "ge" -> ">=";default -> throw AiErrors.error("invalid");
        };
        String value=filter.value();
        if(type==0){
            if(!Set.of("=","<>").contains(op)||!value.matches("[\\p{L}\\p{N} _.,+()/\\-]+"))throw AiErrors.error("invalid");
            return op+" '"+value+"'";
        }
        if(!Set.of(2,3).contains(type)||!value.matches("-?[0-9]{1,18}(\\.[0-9]{1,8})?"))throw AiErrors.error("invalid");
        return op+" "+value;
    }
    static String joinSql(Compiled left,Compiled right,String mode){
        if(!Objects.equals(left.source(),right.source())||!Objects.equals(left.keyType(),right.keyType())||
                mode==null||!Set.of("inner","left").contains(mode))throw AiErrors.error("unsupported");
        var selected=new ArrayList<String>();
        for(int i=0;i<left.columns().size();i++)selected.add("l.f"+i+" AS l"+i);
        for(int i=0;i<right.columns().size();i++)selected.add("r.f"+i+" AS r"+i);
        // NULL keys never match. Native StarRocks equality (including collation) applies.
        return "SELECT "+String.join(", ",selected)+" FROM ("+left.sql()+") l "+
                ("left".equals(mode)?"LEFT JOIN":"INNER JOIN")+" ("+right.sql()+") r ON l.f0 = r.f0 LIMIT "+(LIMIT+1);
    }
    public Result query(Side left,Side right,String mode,Runnable current) throws Exception{
        if(left==null||right==null||Objects.equals(left.dataset(),right.dataset()))throw AiErrors.error("invalid");
        // Both grants checked before compiler/provider execution.
        authorize(left.dataset());authorize(right.dataset());
        var l=compile(left);var r=compile(right);
        String sql=joinSql(l,r,mode);
        authorize(left.dataset());authorize(right.dataset());
        current.run();JdbcQueryCancellation.requireNotCancelled();
        var request=new DatasourceRequest();
        request.setQuery(sql);request.setDsList(l.sources());request.setIsCross(false);
        request.setExecutionDeadline(System.currentTimeMillis()+30000);
        Map<String,Object> data;
        try{data=ProviderFactory.getProvider("StarRocks").fetchResultField(request);}
        catch(RuntimeException failure){throw AiErrors.error("upstream_failed");}
        current.run();JdbcQueryCancellation.requireNotCancelled();
        if(data==null||!(data.get("fields") instanceof List<?> fields)||!(data.get("data") instanceof List<?> rows)||
                fields.size()!=l.columns().size()+r.columns().size()||rows.size()>LIMIT+1)throw AiErrors.error("response_invalid");
        for(int i=0;i<fields.size();i++){
            String expected=i<l.columns().size()?"l"+i:"r"+(i-l.columns().size());
            if(!(fields.get(i) instanceof TableField field)||!expected.equalsIgnoreCase(field.getName()))throw AiErrors.error("response_invalid");
        }
        var output=new ArrayList<List<String>>();
        for(int i=0;i<Math.min(rows.size(),LIMIT);i++){
            if(!(rows.get(i) instanceof String[] row)||row.length!=fields.size())throw AiErrors.error("response_invalid");
            for(String cell:row)if(cell!=null&&cell.length()>4096)throw AiErrors.error("input_limit");
            output.add(Collections.unmodifiableList(Arrays.asList(row.clone())));
        }
        authorize(left.dataset());authorize(right.dataset());
        current.run();JdbcQueryCancellation.requireNotCancelled();
        return new Result(l.columns(),r.columns(),List.copyOf(output),rows.size()>LIMIT);
    }
}
