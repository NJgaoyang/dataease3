package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.enterprise.init.EnterpriseMenuBootstrap;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.visualization.utils.VisualizationUtils;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Read-only lineage from saved BI metadata. Never connects to a business datasource. */
@Service
public class LineageService {
    private final JdbcTemplate jdbc;
    private final ResourceAuthorizationService authorization;
    private final ObjectMapper json;
    private final LineageInputIndex inputIndex;
    private final LineageGraphIndex graphIndex;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.SecretProtector cursorProtector;
    public LineageService(JdbcTemplate jdbc, ResourceAuthorizationService authorization, ObjectMapper json,
                          LineageInputIndex inputIndex,LineageGraphIndex graphIndex) {
        this.jdbc = jdbc; this.authorization = authorization; this.json = json; this.inputIndex=inputIndex;this.graphIndex=graphIndex;
    }
    public record Option(String id, String name) {}
    public record Options(List<Option> items, String nextCursor) {}
    public record Node(String id, String type, String label, int layer) {}
    public record Edge(String source, String target, String relation) {}
    public record Graph(List<Node> nodes, List<Edge> edges, List<String> warnings) {}
    public record Impact(List<Option> items, String nextCursor, List<String> warnings) {}
    private record ImpactInput(long id, long datasetId, String datasetName, String table, String type, String info) {}
    private record Input(long id, Long datasource, String name, String table, String type, String info) {}
    private record SavedField(long id,Long tableId,String name,Integer kind,String expression) {}
    private record Chart(long id, long scene, String title, String name, String type, String components,
                         List<String> fieldLists,String filter,boolean plugin) {}
    private record Source(String name,String type) {}
    private record Metadata(String name,List<Input> tables,Map<Long,Source> sources,List<SavedField> fields,List<Chart> charts,
                            List<ChartFieldLineage.ChartField> chartFields,List<Chart> drafts) {}

    private void requireMenu() {
        EnterpriseIdentityContext.require();
        authorization.require(new BusiPerCheckDTO(EnterpriseMenuBootstrap.LINEAGE, BusiResourceEnum.MENU, AuthEnum.READ));
    }
    private boolean allowed(long id, BusiResourceEnum type, AuthEnum permission) {
        return authorization.check(new BusiPerCheckDTO(id, type, permission));
    }
    private void require(long id, BusiResourceEnum type, AuthEnum permission) {
        authorization.require(new BusiPerCheckDTO(id, type, permission));
    }

    @Transactional(readOnly=true)
    public Options datasets(String keyword, String cursor) {
        requireMenu();
        String term=keyword==null?"":keyword.strip();
        if(term.length()>128)throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        String scope="datasets:"+term;
        long after=decodeCursor(cursor,scope);
        // Apply the active organization boundary before pagination; still check
        // individual ACLs because membership alone does not grant dataset access.
        var actor=EnterpriseIdentityContext.require();
        String query="SELECT g.id,g.name FROM core_dataset_group g WHERE g.node_type='dataset' AND g.id>? AND LOCATE(?,COALESCE(g.name,''))>0";
        var args=new ArrayList<Object>(List.of(after,term));
        if(!actor.systemAdmin()){
            query+=" AND EXISTS (SELECT 1 FROM core_resource r WHERE r.resource_type='dataset' AND r.resource_id=g.id AND r.org_id=?)";
            args.add(actor.organizationId());
        }
        var candidates=jdbc.query(query+" ORDER BY g.id LIMIT 301",
                (r,i)->new Option(r.getString(1),r.getString(2)),args.toArray());
        var visible=new ArrayList<Option>();
        int count=Math.min(300,candidates.size());
        for(int i=0;i<count;i++){
            var option=candidates.get(i);
            if(allowed(Long.parseLong(option.id()),BusiResourceEnum.DATASET,AuthEnum.READ))visible.add(option);
        }
        return new Options(visible,candidates.size()>300?encodeCursor(Long.parseLong(candidates.get(299).id()),scope):null);
    }

    /**
     * Reverse lookup against saved BI inputs, restricted to one authorized datasource.
     * Exact stored table identifiers are used: ambiguous schema/case aliases are not guessed.
     * Cursor is opaque and bound to the current identity and query scope.
     */
    @Transactional
    public Impact tableImpact(long datasourceId, String table, String cursor) {
        requireMenu();
        require(datasourceId, BusiResourceEnum.DATASOURCE, AuthEnum.READ);
        if (table == null || table.isBlank() || table.length() > 512 || datasourceId <= 0)
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        String scope="impact:"+datasourceId+":"+table;
        long after=decodeCursor(cursor,scope);
        var inputs = jdbc.query("""
                SELECT t.id,g.id,g.name,t.table_name,t.type,t.info
                FROM core_dataset_table t JOIN core_dataset_group g ON t.dataset_group_id=g.id
                WHERE t.datasource_id=? AND t.id>? AND g.node_type='dataset'
                  AND (t.type='db' OR t.type='sql')
                ORDER BY t.id LIMIT 101
                """, (r,i)->new ImpactInput(r.getLong(1),r.getLong(2),r.getString(3),
                r.getString(4),r.getString(5),r.getString(6)), datasourceId,after);
        Map<Long,Option> matches = new LinkedHashMap<>();
        Map<Long,Boolean> visibility = new HashMap<>();
        Set<String> warnings = new LinkedHashSet<>();
        for (var input : inputs.stream().limit(100).toList()) {
            if (!visibility.computeIfAbsent(input.datasetId(),
                    id->allowed(id,BusiResourceEnum.DATASET,AuthEnum.READ))) continue;
            if (matches.containsKey(input.datasetId())) continue;
            try {
                boolean matched = "db".equalsIgnoreCase(input.type())
                        ? table.equals(input.table())
                        : inputIndex.references(input.datasetId(),input.id(),decodeSql(input.info())).contains(table);
                if (matched) matches.put(input.datasetId(),new Option(Long.toString(input.datasetId()),input.datasetName()));
            } catch (Exception e) {
                warnings.add("SQL_UNRESOLVED");
            }
        }
        return new Impact(List.copyOf(matches.values()),
                inputs.size()>100 ? encodeCursor(inputs.get(99).id(),scope) : null,
                List.copyOf(warnings));
    }

    private String cursorScope(String scope){
        var identity=EnterpriseIdentityContext.require();
        return identity.userId()+":"+identity.organizationId()+":"+scope;
    }

    private String encodeCursor(long after,String scope){
        String payload=after+"\n"+(System.currentTimeMillis()+30*60_000L)+"\n"+cursorScope(scope);
        return cursorProtector.protect(payload);
    }

    private long decodeCursor(String cursor,String scope){
        if(cursor==null)return 0L;
        try{
            if(cursor.length()>4096)throw new IllegalArgumentException();
            String[] fields=cursorProtector.reveal(cursor).split("\n",3);
            if(fields.length!=3||!cursorScope(scope).equals(fields[2])
                    ||Long.parseLong(fields[1])<System.currentTimeMillis())throw new IllegalArgumentException();
            long after=Long.parseLong(fields[0]);
            if(after<=0)throw new IllegalArgumentException();
            return after;
        }catch(RuntimeException e){
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        }
    }

    private String decodeSql(String info) throws Exception {
        if(info==null||info.length()>400000)throw new IllegalArgumentException("SQL metadata unavailable");
        String encoded=json.readTree(info).path("sql").asText();
        return new String(Base64.getDecoder().decode(encoded),StandardCharsets.UTF_8);
    }

    @Transactional
    public Graph dataset(long id) {
        requireMenu();
        require(id,BusiResourceEnum.DATASET,AuthEnum.READ);
        String name=jdbc.query("SELECT name FROM core_dataset_group WHERE id=? AND node_type='dataset'",
                (r,i)->r.getString(1),id).stream().findFirst()
                .orElseThrow(()->DEException.of(ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found"));
        var tables=jdbc.query("SELECT id,datasource_id,name,table_name,type,info FROM core_dataset_table WHERE dataset_group_id=? ORDER BY id LIMIT 201",
                (r,i)->new Input(r.getLong(1),r.getObject(2,Long.class),r.getString(3),r.getString(4),r.getString(5),r.getString(6)),id);
        Map<Long,Source> sources=new LinkedHashMap<>();
        var sourceIds=tables.stream().limit(200).map(Input::datasource).filter(Objects::nonNull).distinct().sorted().toList();
        if(!sourceIds.isEmpty()){
            jdbc.query("SELECT id,name,type FROM core_datasource WHERE id IN ("+placeholders(sourceIds.size())+") ORDER BY id",
                    rs->{sources.put(rs.getLong(1),new Source(Objects.toString(rs.getString(2),""),rs.getString(3)));},
                    sourceIds.toArray());
        }
        var fields=jdbc.query("""
                SELECT id,dataset_table_id,name,ext_field,origin_name
                FROM core_dataset_table_field
                WHERE dataset_group_id=? AND chart_id IS NULL
                ORDER BY id LIMIT 301
                """,(r,i)->new SavedField(r.getLong(1),r.getObject(2,Long.class),
                r.getString(3),r.getObject(4,Integer.class),r.getString(5)),id);
        var charts=jdbc.query("""
                SELECT c.id,c.scene_id,c.title,v.name,v.type,SHA2(v.component_data,256),
                       c.x_axis,c.x_axis_ext,c.y_axis,c.y_axis_ext,c.ext_stack,c.ext_bubble,c.ext_label,c.ext_tooltip,
                       c.drill_fields,c.flow_map_start_name,c.flow_map_end_name,c.ext_color,c.sort_priority,c.custom_filter,c.is_plugin
                FROM core_chart_view c JOIN data_visualization_info v ON c.scene_id=v.id
                WHERE c.table_id=? AND (v.delete_flag=false OR v.delete_flag IS NULL) AND v.status<>0 AND v.node_type='leaf'
                ORDER BY c.id LIMIT 301
                """,(r,i)->new Chart(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),
                Arrays.asList(r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11),r.getString(12),
                        r.getString(13),r.getString(14),r.getString(15),r.getString(16),r.getString(17),r.getString(18),r.getString(19)),
                r.getString(20),r.getBoolean(21)),id);
        var chartFields=jdbc.query("""
                SELECT f.id,f.chart_id,f.ext_field,f.origin_name
                FROM core_dataset_table_field f JOIN core_chart_view c ON f.chart_id=c.id
                JOIN data_visualization_info v ON c.scene_id=v.id
                WHERE f.dataset_group_id=? AND c.table_id=f.dataset_group_id
                  AND (v.delete_flag=false OR v.delete_flag IS NULL) AND v.status<>0 AND v.node_type='leaf'
                ORDER BY f.id LIMIT 501
                """,(r,n)->new ChartFieldLineage.ChartField(r.getLong(1),r.getLong(2),r.getObject(3,Integer.class),r.getString(4)),id);
        // Saved drafts are a different version of the same resource. The graph
        // carries MANAGE scope for all draft nodes; READ alone never reveals them.
        var drafts=jdbc.query("""
                SELECT c.id,c.scene_id,c.title,s.name,v.type,SHA2(s.component_data,256),
                       c.x_axis,c.x_axis_ext,c.y_axis,c.y_axis_ext,c.ext_stack,c.ext_bubble,c.ext_label,c.ext_tooltip,
                       c.drill_fields,c.flow_map_start_name,c.flow_map_end_name,c.ext_color,c.sort_priority,c.custom_filter,c.is_plugin
                FROM snapshot_core_chart_view c JOIN snapshot_data_visualization_info s ON c.scene_id=s.id
                JOIN data_visualization_info v ON v.id=s.id
                WHERE c.table_id=? AND (v.delete_flag=false OR v.delete_flag IS NULL)
                  AND (s.delete_flag=false OR s.delete_flag IS NULL)
                  AND v.status IN (0,2) AND v.node_type='leaf'
                ORDER BY c.id LIMIT 301
                """,(r,i)->new Chart(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),
                Arrays.asList(r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11),r.getString(12),
                        r.getString(13),r.getString(14),r.getString(15),r.getString(16),r.getString(17),r.getString(18),r.getString(19)),
                r.getString(20),r.getBoolean(21)),id);
        var metadata=new Metadata(name,tables,sources,fields,charts,chartFields,drafts);
        var indexed=graphIndex.resolve(id,metadata,()->buildGraph(id,new Metadata(name,tables,sources,fields,
                loadCanvasComponents(charts,false),chartFields,loadCanvasComponents(drafts,true))));
        // Never treat a persisted graph as an ACL cache. All scopes are rechecked
        // for the current request; hidden upstream nodes also hide derived fields.
        Map<LineageGraphIndex.Scope,Boolean> visibility=new HashMap<>();
        return LineageGraphIndex.visible(indexed,scope->visibility.computeIfAbsent(scope,
                key->allowed(key.resource(),key.type(),key.permission())));
    }

    private static String placeholders(int size){
        return String.join(",",Collections.nCopies(size,"?"));
    }

    // Read full canvas JSON only on cache miss, once per distinct scene.
    private List<Chart> loadCanvasComponents(List<Chart> charts,boolean draft){
        var sceneIds=charts.stream().map(Chart::scene).distinct().sorted().toList();
        if(sceneIds.isEmpty())return charts;
        Map<Long,String> components=new HashMap<>();
        String table=draft?"snapshot_data_visualization_info":"data_visualization_info";
        jdbc.query("SELECT id,component_data FROM "+table+" WHERE id IN ("+placeholders(sceneIds.size())+")",
                rs->{components.put(rs.getLong(1),rs.getString(2));},sceneIds.toArray());
        return charts.stream().map(c->new Chart(c.id(),c.scene(),c.title(),c.name(),c.type(),
                components.get(c.scene()),c.fieldLists(),c.filter(),c.plugin())).toList();
    }

    private LineageGraphIndex.IndexedGraph buildGraph(long id,Metadata metadata){
        Map<String,Node> nodes=new LinkedHashMap<>();
        Set<Edge> edges=new LinkedHashSet<>();
        Map<String,LineageGraphIndex.Scope> scopes=new LinkedHashMap<>();
        List<LineageGraphIndex.Warning> warnings=new ArrayList<>();
        var datasetScope=new LineageGraphIndex.Scope(id,BusiResourceEnum.DATASET,AuthEnum.READ);
        var fieldScope=new LineageGraphIndex.Scope(id,BusiResourceEnum.DATASET,AuthEnum.AUTH);
        String dataset="dataset:"+id;
        add(nodes,dataset,"DATASET",metadata.name(),2);
        scopes.put(dataset,datasetScope);
        if(metadata.tables().size()>200)warnings.add(new LineageGraphIndex.Warning("INPUT_LIMIT",datasetScope));
        Map<Long,String> inputs=new HashMap<>();
        for(Input input:metadata.tables().stream().limit(200).toList()){
            if(input.datasource()==null||!metadata.sources().containsKey(input.datasource()))continue;
            var sourceScope=new LineageGraphIndex.Scope(input.datasource(),BusiResourceEnum.DATASOURCE,AuthEnum.READ);
            String source="source:"+input.datasource();
            var sourceInfo=metadata.sources().get(input.datasource());
            add(nodes,source,"DATASOURCE",sourceInfo.name(),0);
            scopes.put(source,sourceScope);
            if("db".equalsIgnoreCase(input.type())&&input.table()!=null&&!input.table().isBlank()){
                String table=physicalKey(input.datasource(),input.table());
                boolean sheet="Excel".equals(sourceInfo.type())||"ExcelRemote".equals(sourceInfo.type());
                add(nodes,table,sheet?"EXCEL_SHEET":"TABLE",sheet&&input.name()!=null&&!input.name().isBlank()?input.name():input.table(),1);
                scopes.put(table,sourceScope);
                edges.add(new Edge(source,table,"CONTAINS"));
                edges.add(new Edge(table,dataset,"INPUT"));
                inputs.put(input.id(),table);
            }else{
                String query="input:"+input.id();
                add(nodes,query,"sql".equalsIgnoreCase(input.type())?"SQL":"INPUT",input.name(),1);
                scopes.put(query,sourceScope);
                edges.add(new Edge(source,query,"INPUT"));
                edges.add(new Edge(query,dataset,"INPUT"));
                inputs.put(input.id(),query);
                if("sql".equalsIgnoreCase(input.type())){
                    try {
                        List<String> references=inputIndex.references(id,input.id(),decodeSql(input.info()));
                        if(references.size()>100)warnings.add(new LineageGraphIndex.Warning("SQL_TABLE_LIMIT",sourceScope));
                        for(String tableName:references.stream().limit(100).toList()){
                            String table=physicalKey(input.datasource(),tableName);
                            add(nodes,table,"SQL_TABLE",tableName,1);
                            scopes.put(table,sourceScope);
                            edges.add(new Edge(source,table,"CONTAINS"));
                            edges.add(new Edge(table,query,"SQL_REFERENCE"));
                        }
                    }catch(Exception e){warnings.add(new LineageGraphIndex.Warning("SQL_UNRESOLVED",sourceScope));}
                }
            }
        }
        var fieldRows=metadata.fields();
        if(fieldRows.size()>300)warnings.add(new LineageGraphIndex.Warning("FIELD_LIMIT",fieldScope));
        Map<Long,SavedField> pending=new LinkedHashMap<>();
        Set<Long> resolved=new HashSet<>();
        for(var row:fieldRows.stream().limit(300).toList()){
            if(row.kind()==null||row.kind()==0){
                String upstream=inputs.get(row.tableId());
                if(upstream==null)continue;
                String field="field:"+row.id();
                add(nodes,field,"FIELD",row.name(),2);
                scopes.put(field,fieldScope);
                edges.add(new Edge(upstream,field,"FIELD_SOURCE"));
                edges.add(new Edge(field,dataset,"FIELD_MEMBER"));
                resolved.add(row.id());
            }else pending.put(row.id(),row);
        }
        boolean progress;
        do{
            progress=false;
            var iterator=pending.values().iterator();
            while(iterator.hasNext()){
                var row=iterator.next();
                var references=explicitFieldReferences(row.kind(),row.expression());
                if(references.isEmpty()||!resolved.containsAll(references))continue;
                String field="field:"+row.id();
                boolean partial=row.kind()==2&&io.dataease.engine.utils.VerifiedFieldExpression.parse(row.expression()).isEmpty();
                add(nodes,field,row.kind()==3?"GROUP_FIELD":"CALCULATED_FIELD",row.name(),2);
                scopes.put(field,fieldScope);
                for(Long upstream:references)edges.add(new Edge("field:"+upstream,field,partial?"FIELD_REFERENCE_PARTIAL":"FIELD_REFERENCE"));
                edges.add(new Edge(field,dataset,"FIELD_MEMBER"));
                if(partial)warnings.add(new LineageGraphIndex.Warning("EXPRESSION_PARTIAL",fieldScope));
                resolved.add(row.id());
                iterator.remove();
                progress=true;
            }
        }while(progress&&!pending.isEmpty());
        if(!pending.isEmpty())warnings.add(new LineageGraphIndex.Warning("EXPRESSION_UNRESOLVED",fieldScope));
        if(metadata.charts().size()>300)warnings.add(new LineageGraphIndex.Warning("CHART_LIMIT",datasetScope));
        Map<Long,ChartFieldLineage.ChartField> chartFields=new HashMap<>();
        metadata.chartFields().stream().limit(500).forEach(f->chartFields.put(f.id(),f));
        for(Chart chart:metadata.charts().stream().limit(300).toList()){
            BusiResourceEnum type="dashboard".equals(chart.type())?BusiResourceEnum.PANEL:
                    "dataV".equals(chart.type())?BusiResourceEnum.SCREEN:null;
            if(type==null)continue;
            var canvasScope=new LineageGraphIndex.Scope(chart.scene(),type,AuthEnum.READ);
            try{if(!VisualizationUtils.canvasViewIds(chart.components()).contains(chart.id()))continue;}
            catch(RuntimeException e){warnings.add(new LineageGraphIndex.Warning("CANVAS_UNRESOLVED",canvasScope));continue;}
            String chartId="chart:"+chart.id(),canvas="canvas:"+chart.scene();
            add(nodes,chartId,"CHART",chart.title(),3);
            add(nodes,canvas,type==BusiResourceEnum.PANEL?"DASHBOARD":"SCREEN",chart.name(),4);
            scopes.put(chartId,canvasScope);
            scopes.put(canvas,canvasScope);
            edges.add(new Edge(dataset,chartId,"USES_DATASET"));
            edges.add(new Edge(chartId,canvas,"CONTAINS_CHART"));
            // The axis/filter configuration contains actual field IDs. Do not use
            // view_fields, which is the editor's catalog of available fields.
            var references=ChartFieldLineage.references(json,chart.fieldLists(),chart.filter());
            boolean partial=!references.complete()||chart.plugin()||metadata.chartFields().size()>500;
            for(long reference:references.ids()){
                var upstream=ChartFieldLineage.datasetDependencies(reference,chart.id(),resolved,chartFields);
                if(upstream.isEmpty()){partial=true;continue;}
                for(long field:upstream.get())
                    edges.add(new Edge("field:"+field,chartId,field==reference?"FIELD_USED_BY_CHART":"FIELD_USED_BY_CHART_DERIVED"));
            }
            if(partial)warnings.add(new LineageGraphIndex.Warning("CHART_FIELD_PARTIAL",fieldScope,chartId));
        }
        for(Chart draft:metadata.drafts().stream().limit(300).toList()){
            BusiResourceEnum type="dashboard".equals(draft.type())?BusiResourceEnum.PANEL:
                    "dataV".equals(draft.type())?BusiResourceEnum.SCREEN:null;
            if(type==null)continue;
            var scope=new LineageGraphIndex.Scope(draft.scene(),type,AuthEnum.MANAGE);
            try{if(!VisualizationUtils.canvasViewIds(draft.components()).contains(draft.id()))continue;}
            catch(RuntimeException e){warnings.add(new LineageGraphIndex.Warning("CANVAS_UNRESOLVED",scope));continue;}
            String chart="draft-chart:"+draft.scene()+":"+draft.id(),canvas="draft-canvas:"+draft.scene();
            add(nodes,chart,"DRAFT_CHART",draft.title(),3);
            add(nodes,canvas,type==BusiResourceEnum.PANEL?"DRAFT_DASHBOARD":"DRAFT_SCREEN",draft.name(),4);
            scopes.put(chart,scope);scopes.put(canvas,scope);
            edges.add(new Edge(dataset,chart,"USES_DATASET"));
            edges.add(new Edge(chart,canvas,"CONTAINS_CHART"));
            var refs=ChartFieldLineage.references(json,draft.fieldLists(),draft.filter());
            boolean partial=!refs.complete()||draft.plugin();
            for(long field:refs.ids()){
                // Draft chart-local expressions are not versioned in the dataset
                // field table; only confirmed direct dataset references are emitted.
                if(!resolved.contains(field)){partial=true;continue;}
                edges.add(new Edge("field:"+field,chart,"FIELD_USED_BY_CHART"));
            }
            if(partial)warnings.add(new LineageGraphIndex.Warning("DRAFT_FIELD_PARTIAL",fieldScope,chart));
            if(metadata.drafts().size()>300)warnings.add(new LineageGraphIndex.Warning("DRAFT_LIMIT",scope,chart));
        }
        return new LineageGraphIndex.IndexedGraph(List.copyOf(nodes.values()),List.copyOf(edges),Map.copyOf(scopes),List.copyOf(warnings));
    }

    private static final java.util.regex.Pattern FIELD_TOKEN=java.util.regex.Pattern.compile("\\[(-?[0-9]+)]");
    static boolean isSingleFieldReference(String expression){
        return expression!=null&&FIELD_TOKEN.matcher(expression).matches();
    }

    static Set<Long> explicitFieldReferences(Integer kind,String expression){
        if(kind==null||expression==null||expression.length()>100000)return Set.of();
        Set<Long> result=new LinkedHashSet<>();
        try{
            if(kind==3&&expression.matches("-?[0-9]+")){
                result.add(Long.parseLong(expression));
            }else if(kind==2){
                var verified=io.dataease.engine.utils.VerifiedFieldExpression.parse(expression);
                if(verified.isPresent())return verified.get().fieldIds();
                // Use the same bracket token syntax as Utils.buildCalcField.
                // Non-numeric tokens could be parameters or unknown references.
                var all=java.util.regex.Pattern.compile("\\[(.*?)]").matcher(expression);
                while(all.find()){
                    if(!all.group(1).matches("-?[0-9]+")||result.size()>=100)return Set.of();
                    result.add(Long.parseLong(all.group(1)));
                }
            }
        }catch(NumberFormatException e){return Set.of();}
        return result;
    }

    private static String physicalKey(long source,String table){
        return "table:"+source+":"+table;
    }
    private static void add(Map<String,Node> nodes,String id,String type,String label,int layer){
        nodes.putIfAbsent(id,new Node(id,type,label==null||label.isBlank()?"(未命名)":label,layer));
    }
    static List<String> sqlTables(String sql)throws Exception{
        if(sql==null||sql.length()>200000||sql.isBlank())throw new IllegalArgumentException("SQL unavailable");
        var statement=CCJSqlParserUtil.parse(LineageSqlTemplate.normalize(sql));
        if(!(statement instanceof Select))throw new IllegalArgumentException("Not a select");
        return new TablesNamesFinder().getTableList(statement).stream().distinct().sorted().toList();
    }
}
