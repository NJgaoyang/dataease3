package io.dataease.enterprise.service;

import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LineageGraphIndexTest {
    @Test void resourceGraphDoesNotExposeHiddenSources(){
        var d=new LineageGraphIndex.Scope(1L,BusiResourceEnum.DATASET,AuthEnum.READ);
        var s=new LineageGraphIndex.Scope(2L,BusiResourceEnum.DATASOURCE,AuthEnum.READ);
        var nodes=List.of(new LineageService.Node("dataset:1","DATASET","dataset",2),
                new LineageService.Node("source:2","DATASOURCE","hidden source",0),
                new LineageService.Node("table:2:t","TABLE","hidden table",1));
        var edges=List.of(new LineageService.Edge("source:2","table:2:t","CONTAINS"),
                new LineageService.Edge("table:2:t","dataset:1","INPUT"));
        var graph=new LineageGraphIndex.IndexedGraph(nodes,edges,Map.of("dataset:1",d,"source:2",s,"table:2:t",s),
                List.of(new LineageGraphIndex.Warning("SQL_UNRESOLVED",s)));
        assertTrue(LineageGraphIndex.valid(1L,graph));
        var filtered=LineageGraphIndex.visible(graph,scope->scope.type()!=BusiResourceEnum.DATASOURCE);
        assertEquals(List.of("dataset:1"),filtered.nodes().stream().map(LineageService.Node::id).toList());
        assertTrue(filtered.edges().isEmpty());
        assertTrue(filtered.warnings().isEmpty());
        assertEquals(3,LineageGraphIndex.visible(graph,scope->true).nodes().size());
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

    @Test void retiredFieldNodesAndEdgesAreRejected(){
        var d=new LineageGraphIndex.Scope(1L,BusiResourceEnum.DATASET,AuthEnum.READ);
        var dataset=new LineageService.Node("dataset:1","DATASET","dataset",2);
        var field=new LineageService.Node("field:3","FIELD","old field",2);
        assertFalse(LineageGraphIndex.valid(1L,new LineageGraphIndex.IndexedGraph(
                List.of(dataset,field),List.of(),Map.of("dataset:1",d,"field:3",d),List.of())));
        assertFalse(LineageGraphIndex.valid(1L,new LineageGraphIndex.IndexedGraph(
                List.of(dataset),List.of(new LineageService.Edge("dataset:1","dataset:1","FIELD_MEMBER")),
                Map.of("dataset:1",d),List.of())));
    }
}
