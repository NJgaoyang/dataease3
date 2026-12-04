package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Canonical saved-metadata graph. Scope describes what must be checked, never who is allowed. */
@Service
public class LineageGraphIndex {
    private static final String VERSION="graph-v10-resource-only";
    private static final int MAX_JSON=8_000_000;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public LineageGraphIndex(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}

    record Scope(long resource,BusiResourceEnum type,AuthEnum permission){}
    record Warning(String code,Scope scope,String visibleNode){
        Warning(String code,Scope scope){this(code,scope,null);}
    }
    record IndexedGraph(List<LineageService.Node> nodes,List<LineageService.Edge> edges,
                        Map<String,Scope> scopes,List<Warning> warnings){}

    IndexedGraph resolve(long datasetId,Object metadata,Supplier<IndexedGraph> build){
        String digest=fingerprint(metadata);
        var rows=jdbc.query("""
                SELECT graph_json FROM core_lineage_graph_index WHERE dataset_id=? AND metadata_digest=?
                """,(r,i)->r.getString(1),datasetId,digest);
        if(!rows.isEmpty()){
            var saved=decode(datasetId,rows.getFirst());
            if(saved!=null)return saved;
        }
        var result=build.get();
        if(!valid(datasetId,result))throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        try{
            String payload=json.writeValueAsString(result);
            if(payload.length()<=MAX_JSON)jdbc.update("""
                    INSERT INTO core_lineage_graph_index(dataset_id,metadata_digest,graph_json,updated_at)
                    VALUES(?,?,?,?)
                    ON DUPLICATE KEY UPDATE metadata_digest=VALUES(metadata_digest),
                      graph_json=VALUES(graph_json),updated_at=VALUES(updated_at)
                    """,datasetId,digest,payload,System.currentTimeMillis());
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){
            // The current graph is still usable; derived cache is optional.
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Could not serialize lineage graph",e);
        }
        return result;
    }

    private IndexedGraph decode(long id,String value){
        if(value==null||value.length()>MAX_JSON)return null;
        try{var result=json.readValue(value,IndexedGraph.class);return valid(id,result)?result:null;}
        catch(Exception e){return null;}
    }

    String fingerprint(Object metadata){
        try{
            var digest=MessageDigest.getInstance("SHA-256");
            digest.update(VERSION.getBytes(StandardCharsets.UTF_8));
            digest.update((byte)0);
            // Do not duplicate potentially large SQL/canvas JSON in a temporary byte array.
            try(var stream=new DigestOutputStream(OutputStream.nullOutputStream(),digest)){json.writeValue(stream,metadata);}
            return HexFormat.of().formatHex(digest.digest());
        }catch(Exception e){throw new IllegalStateException("Cannot fingerprint lineage metadata",e);}
    }

    static boolean valid(long dataset,IndexedGraph graph){
        if(graph==null||graph.nodes()==null||graph.edges()==null||graph.scopes()==null||graph.warnings()==null
                ||graph.nodes().size()>22000||graph.edges().size()>150000||graph.warnings().size()>2000)return false;
        var ids=new HashSet<String>();
        for(var n:graph.nodes()){
            if(n==null||n.id()==null||!ids.add(n.id())||n.type()==null||n.label()==null||n.id().length()>2048)return false;
            var scope=graph.scopes().get(n.id());
            if(!validScope(scope,dataset))return false;
            boolean scoped=switch(n.type()){
                case "DATASET" -> n.id().equals("dataset:"+dataset)&&scope.type()==BusiResourceEnum.DATASET&&scope.permission()==AuthEnum.READ;
                case "FIELD","CALCULATED_FIELD","GROUP_FIELD" -> n.id().startsWith("field:")&&scope.type()==BusiResourceEnum.DATASET&&scope.permission()==AuthEnum.AUTH;
                case "DATASOURCE" -> n.id().equals("source:"+scope.resource())&&scope.type()==BusiResourceEnum.DATASOURCE;
                case "TABLE","SQL_TABLE","EXCEL_SHEET" -> n.id().startsWith("table:"+scope.resource()+":")&&scope.type()==BusiResourceEnum.DATASOURCE;
                case "SQL","INPUT" -> n.id().startsWith("input:")&&scope.type()==BusiResourceEnum.DATASOURCE;
                case "CHART" -> n.id().startsWith("chart:")&&(scope.type()==BusiResourceEnum.PANEL||scope.type()==BusiResourceEnum.SCREEN)&&scope.permission()==AuthEnum.READ;
                case "DASHBOARD" -> n.id().equals("canvas:"+scope.resource())&&scope.type()==BusiResourceEnum.PANEL&&scope.permission()==AuthEnum.READ;
                case "SCREEN" -> n.id().equals("canvas:"+scope.resource())&&scope.type()==BusiResourceEnum.SCREEN&&scope.permission()==AuthEnum.READ;
                case "DRAFT_CHART" -> n.id().startsWith("draft-chart:"+scope.resource()+":")&&(scope.type()==BusiResourceEnum.PANEL||scope.type()==BusiResourceEnum.SCREEN)&&scope.permission()==AuthEnum.MANAGE;
                case "DRAFT_DASHBOARD" -> n.id().equals("draft-canvas:"+scope.resource())&&scope.type()==BusiResourceEnum.PANEL&&scope.permission()==AuthEnum.MANAGE;
                case "DRAFT_SCREEN" -> n.id().equals("draft-canvas:"+scope.resource())&&scope.type()==BusiResourceEnum.SCREEN&&scope.permission()==AuthEnum.MANAGE;
                default -> false;
            };
            if(!scoped)return false;
        }
        if(!ids.contains("dataset:"+dataset)||graph.scopes().size()!=ids.size())return false;
        for(var edge:graph.edges())if(edge==null||!ids.contains(edge.source())||!ids.contains(edge.target())||edge.relation()==null)return false;
        for(var warning:graph.warnings())if(warning==null||warning.code()==null||!validScope(warning.scope(),dataset)
                ||warning.visibleNode()!=null&&!ids.contains(warning.visibleNode()))return false;
        return true;
    }

    private static boolean validScope(Scope scope,long dataset){
        if(scope==null||scope.resource()<=0||scope.type()==null||scope.permission()==null)return false;
        return switch(scope.type()){
            case DATASET -> scope.resource()==dataset&&(scope.permission()==AuthEnum.READ||scope.permission()==AuthEnum.AUTH);
            case DATASOURCE -> scope.permission()==AuthEnum.READ;
            case PANEL,SCREEN -> scope.permission()==AuthEnum.READ||scope.permission()==AuthEnum.MANAGE;
            default -> false;
        };
    }

    static LineageService.Graph visible(IndexedGraph graph,Predicate<Scope> allowed){
        Set<String> visible=new LinkedHashSet<>();
        for(var node:graph.nodes())if(allowed.test(graph.scopes().get(node.id())))visible.add(node.id());
        // Field definitions may be visible only when *every* upstream input and
        // derived field is visible; a missing origin must never disclose a label.
        Map<String,List<String>> dependents=new HashMap<>();
        for(var edge:graph.edges()){
            if("FIELD_SOURCE".equals(edge.relation())||"FIELD_REFERENCE".equals(edge.relation())
                    ||"FIELD_REFERENCE_PARTIAL".equals(edge.relation()))
                dependents.computeIfAbsent(edge.source(),key->new ArrayList<>()).add(edge.target());
        }
        ArrayDeque<String> hidden=new ArrayDeque<>();
        for(var node:graph.nodes())if(!visible.contains(node.id()))hidden.add(node.id());
        // Each hidden node is queued at most once, independent of edge order.
        while(!hidden.isEmpty()){
            for(String target:dependents.getOrDefault(hidden.removeFirst(),List.of()))
                if(visible.remove(target))hidden.addLast(target);
        }
        return new LineageService.Graph(graph.nodes().stream().filter(n->visible.contains(n.id())).toList(),
                graph.edges().stream().filter(e->visible.contains(e.source())&&visible.contains(e.target())).toList(),
                graph.warnings().stream().filter(w->allowed.test(w.scope())&&(w.visibleNode()==null||visible.contains(w.visibleNode())))
                        .map(Warning::code).distinct().toList());
    }
}
