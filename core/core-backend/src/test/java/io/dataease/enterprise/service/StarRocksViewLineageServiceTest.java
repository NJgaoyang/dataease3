package io.dataease.enterprise.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StarRocksViewLineageServiceTest {
    @Test void tracesVisibleSameDatabaseDependencies(){
        var result=StarRocksViewLineageService.trace("ads","v_total",Set.of("v_total","v_sales","orders"),
                name->switch(name){
                    case "v_total"->new StarRocksViewLineageService.Definition(true,"SELECT * FROM ads.v_sales");
                    case "v_sales"->new StarRocksViewLineageService.Definition(true,"SELECT * FROM orders");
                    default->new StarRocksViewLineageService.Definition(true,null);
                });
        assertEquals(List.of(new StarRocksViewLineageService.Dependency("v_sales","v_total"),
                new StarRocksViewLineageService.Dependency("orders","v_sales")),result.dependencies());
        assertTrue(result.warnings().isEmpty());
    }
    @Test void doesNotInventCrossDatabaseOrHiddenReferences(){
        assertNull(StarRocksViewLineageService.localReference("ads","ods.orders"));
        assertNull(StarRocksViewLineageService.localReference("ads","external.ads.orders"));
        assertEquals("orders",StarRocksViewLineageService.localReference("ads","`ads`.`orders`"));
        var result=StarRocksViewLineageService.trace("ads","v",Set.of("v"),
                name->new StarRocksViewLineageService.Definition(true,"SELECT * FROM hidden"));
        assertTrue(result.dependencies().isEmpty());
        assertTrue(result.warnings().contains("VIEW_REFERENCE_NOT_VISIBLE"));
    }
    @Test void extractsOnlySelectFromMaterializedDefinition()throws Exception{
        String select=StarRocksViewLineageService.materializedSelect("SELECT amount FROM orders");
        assertEquals(List.of("orders"),LineageService.sqlTables(select));
        String ddl=StarRocksViewLineageService.materializedSelect("CREATE MATERIALIZED VIEW mv AS SELECT amount FROM orders");
        assertEquals(List.of("orders"),LineageService.sqlTables(ddl));
        assertEquals("",StarRocksViewLineageService.materializedSelect("DELETE FROM orders"));
        assertEquals("",StarRocksViewLineageService.materializedSelect(null));
    }
    @Test void stopsCycles(){
        var result=StarRocksViewLineageService.trace("ads","v",Set.of("v"),
                name->new StarRocksViewLineageService.Definition(true,"SELECT * FROM v"));
        assertTrue(result.dependencies().isEmpty());
        assertTrue(result.warnings().contains("VIEW_CYCLE"));
    }

    @Test void qualifiedTraversalKeepsDatabaseAndCatalogIdentity(){
        var root=new StarRocksViewLineageService.ObjectName("default_catalog","ads","v");
        var result=StarRocksViewLineageService.traceQualified(root,name->{
            if(name.equals(root))return new StarRocksViewLineageService.Definition(true,
                "SELECT * FROM ods.orders JOIN hive.raw.orders ON 1=1 JOIN private.hidden ON 1=1");
            if(name.database().equals("private"))return new StarRocksViewLineageService.Definition(false,null);
            return new StarRocksViewLineageService.Definition(true,null);
        });
        assertTrue(result.dependencies().contains(new StarRocksViewLineageService.Dependency("ods.orders","v")));
        assertTrue(result.dependencies().contains(new StarRocksViewLineageService.Dependency("hive.raw.orders","v")));
        assertEquals(2,result.dependencies().size());
        assertTrue(result.warnings().contains("VIEW_REFERENCE_NOT_VISIBLE"));
    }
    @Test void unqualifiedReferenceUsesDefiningViewContext(){
        var root=new StarRocksViewLineageService.ObjectName("hive","raw","v");
        assertEquals(new StarRocksViewLineageService.ObjectName("hive","raw","orders"),
            StarRocksViewLineageService.resolveReference(root,"orders"));
        assertNull(StarRocksViewLineageService.resolveReference(root,"a.b.c.d"));
        assertNull(StarRocksViewLineageService.resolveReference(root,"`a.b`.orders"));
    }
}
