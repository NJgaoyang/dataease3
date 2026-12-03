package io.dataease.enterprise.service;

import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LineageGraphIndexTest {
    @Test void canonicalGraphDoesNotExposeHiddenSourcesOrTheirDerivedFields(){
        var d=new LineageGraphIndex.Scope(1L,BusiResourceEnum.DATASET,AuthEnum.READ);
        var f=new LineageGraphIndex.Scope(1L,BusiResourceEnum.DATASET,AuthEnum.AUTH);
        var s=new LineageGraphIndex.Scope(2L,BusiResourceEnum.DATASOURCE,AuthEnum.READ);
        var nodes=List.of(new LineageService.Node("dataset:1","DATASET","dataset",2),
                new LineageService.Node("source:2","DATASOURCE","hidden source",0),
                new LineageService.Node("table:2:t","TABLE","hidden table",1),
                new LineageService.Node("field:3","FIELD","hidden field",2),
                new LineageService.Node("field:4","CALCULATED_FIELD","derived",2));
        var edges=List.of(new LineageService.Edge("source:2","table:2:t","CONTAINS"),
                new LineageService.Edge("table:2:t","field:3","FIELD_SOURCE"),
                new LineageService.Edge("field:3","field:4","FIELD_REFERENCE"),
                new LineageService.Edge("field:4","dataset:1","FIELD_MEMBER"));
        var graph=new LineageGraphIndex.IndexedGraph(nodes,edges,Map.of("dataset:1",d,"source:2",s,"table:2:t",s,"field:3",f,"field:4",f),
                List.of(new LineageGraphIndex.Warning("SQL_UNRESOLVED",s)));
        assertTrue(LineageGraphIndex.valid(1L,graph));
        var filtered=LineageGraphIndex.visible(graph,scope->scope.type()!=BusiResourceEnum.DATASOURCE);
        assertEquals(List.of("dataset:1"),filtered.nodes().stream().map(LineageService.Node::id).toList());
        assertTrue(filtered.edges().isEmpty());
        assertTrue(filtered.warnings().isEmpty());
        assertEquals(5,LineageGraphIndex.visible(graph,scope->true).nodes().size());
        assertFalse(LineageGraphIndex.valid(8L,graph));
    }

    @Test void metadataChangesInvalidateFingerprint(){
        var index=new LineageGraphIndex(null,new com.fasterxml.jackson.databind.ObjectMapper());
        assertEquals(index.fingerprint(List.of("dataset","old")),index.fingerprint(List.of("dataset","old")));
        assertNotEquals(index.fingerprint(List.of("dataset","old")),index.fingerprint(List.of("dataset","new")));
    }

    @Test void savedDraftsRequireManageAndCannotBeCachedAsRead(){
        var d=new LineageGraphIndex.Scope(1L,BusiResourceEnum.DATASET,AuthEnum.READ);
        var m=new LineageGraphIndex.Scope(8L,BusiResourceEnum.PANEL,AuthEnum.MANAGE);
        var r=new LineageGraphIndex.Scope(8L,BusiResourceEnum.PANEL,AuthEnum.READ);
        var nodes=List.of(new LineageService.Node("dataset:1","DATASET","dataset",2),
                new LineageService.Node("draft-chart:8:9","DRAFT_CHART","draft chart",3),
                new LineageService.Node("draft-canvas:8","DRAFT_DASHBOARD","draft",4));
        var edges=List.of(new LineageService.Edge("dataset:1","draft-chart:8:9","USES_DATASET"),
                new LineageService.Edge("draft-chart:8:9","draft-canvas:8","CONTAINS_CHART"));
        var graph=new LineageGraphIndex.IndexedGraph(nodes,edges,Map.of("dataset:1",d,"draft-chart:8:9",m,"draft-canvas:8",m),List.of());
        assertTrue(LineageGraphIndex.valid(1L,graph));
        assertEquals(1,LineageGraphIndex.visible(graph,scope->scope.permission()==AuthEnum.READ).nodes().size());
        assertEquals(3,LineageGraphIndex.visible(graph,scope->true).nodes().size());
        assertFalse(LineageGraphIndex.valid(1L,new LineageGraphIndex.IndexedGraph(nodes,edges,
                Map.of("dataset:1",d,"draft-chart:8:9",r,"draft-canvas:8",r),List.of())));
    }

    @Test void hiddenDependencyPropagatesThroughReverseOrderedLongChain(){
        var dataset=new LineageGraphIndex.Scope(1L,BusiResourceEnum.DATASET,AuthEnum.READ);
        var field=new LineageGraphIndex.Scope(1L,BusiResourceEnum.DATASET,AuthEnum.AUTH);
        var source=new LineageGraphIndex.Scope(2L,BusiResourceEnum.DATASOURCE,AuthEnum.READ);
        List<LineageService.Node> nodes=new ArrayList<>();
        List<LineageService.Edge> edges=new ArrayList<>();
        Map<String,LineageGraphIndex.Scope> scopes=new HashMap<>();
        nodes.add(new LineageService.Node("dataset:1","DATASET","dataset",2));scopes.put("dataset:1",dataset);
        nodes.add(new LineageService.Node("table:2:t","TABLE","hidden",1));scopes.put("table:2:t",source);
        for(int i=1;i<=300;i++){
            String id="field:"+i;
            nodes.add(new LineageService.Node(id,"FIELD",id,2));scopes.put(id,field);
            edges.add(new LineageService.Edge(i==1?"table:2:t":"field:"+(i-1),id,i==1?"FIELD_SOURCE":"FIELD_REFERENCE"));
        }
        Collections.reverse(edges);
        var graph=new LineageGraphIndex.IndexedGraph(nodes,edges,scopes,List.of());
        assertTrue(LineageGraphIndex.valid(1L,graph));
        var filtered=LineageGraphIndex.visible(graph,scope->scope.type()!=BusiResourceEnum.DATASOURCE);
        assertEquals(List.of("dataset:1"),filtered.nodes().stream().map(LineageService.Node::id).toList());
        assertTrue(filtered.edges().isEmpty());
    }
}
